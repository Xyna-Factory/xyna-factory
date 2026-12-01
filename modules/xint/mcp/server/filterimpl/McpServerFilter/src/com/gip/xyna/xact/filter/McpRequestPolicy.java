/*
 * - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - -
 * Copyright 2026 Xyna GmbH, Germany
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *  http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 * - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - -
 */
package com.gip.xyna.xact.filter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonPointer;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

final class McpRequestPolicy {

  private static final int MAX_BYTES = 64 * 1024;
  private static final int MAX_RULES = 100;
  private static final int MAX_CONDITIONS = 256;
  private static final int MAX_GROUP_DEPTH = 8;
  private static final ObjectMapper JSON = new ObjectMapper(JsonFactory.builder()
      .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(128).build()).build())
      .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
      .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);

  private final List<Predicate<JsonNode>> rules = new ArrayList<>();
  private int conditions;

  static JsonNode parseRequest(String json) throws IOException {
    if (json == null) {
      throw new IOException("Missing MCP request body");
    }
    JsonNode request = JSON.readTree(json);
    if (request == null || !request.isObject()) {
      throw new IOException("Expected an MCP request object");
    }
    return request;
  }

  static McpRequestPolicy parse(String json) throws IOException {
    require(json != null && json.length() <= MAX_BYTES && json.getBytes(StandardCharsets.UTF_8).length <= MAX_BYTES);
    JsonNode policy = JSON.readTree(json);
    require(fields(policy, "policyType", "version", "default", "rules"));
    JsonNode version = policy.get("version");
    require("mcp-json-request-policy".equals(policy.get("policyType").textValue())
        && version.isIntegralNumber() && version.canConvertToInt() && version.intValue() == 1
        && "deny".equals(policy.get("default").textValue()));
    JsonNode rules = policy.get("rules");
    require(rules.isArray() && rules.size() <= MAX_RULES);
    McpRequestPolicy result = new McpRequestPolicy();
    for (JsonNode rule : rules) {
      require(fields(rule, "when"));
      result.rules.add(result.condition(rule.get("when"), 0));
    }
    return result;
  }

  boolean allows(JsonNode request) {
    return rules.stream().anyMatch(rule -> rule.test(request));
  }

  private Predicate<JsonNode> condition(JsonNode node, int groupDepth) throws IOException {
    require(++conditions <= MAX_CONDITIONS && node.isObject());
    if (fields(node, "all") || fields(node, "any")) {
      boolean all = node.has("all");
      JsonNode children = node.get(all ? "all" : "any");
      require(groupDepth < MAX_GROUP_DEPTH && children.isArray() && !children.isEmpty());
      List<Predicate<JsonNode>> group = new ArrayList<>();
      for (JsonNode child : children) {
        group.add(condition(child, groupDepth + 1));
      }
      return all ? request -> group.stream().allMatch(test -> test.test(request))
          : request -> group.stream().anyMatch(test -> test.test(request));
    }

    String op = node.path("op").asText();
    if ("always".equals(op)) {
      require(fields(node, "op"));
      return request -> true;
    }
    require(node.path("path").isTextual() && node.path("op").isTextual());
    String path = node.get("path").textValue();
    require(validPointer(path));
    JsonPointer pointer = JsonPointer.compile(path);
    switch (op) {
      case "exists":
        require(fields(node, "path", "op"));
        return request -> !request.at(pointer).isMissingNode();
      case "eq":
        require(fields(node, "path", "op", "value"));
        return request -> equalJson(request.at(pointer), node.get("value"));
      case "in":
        require(fields(node, "path", "op", "value") && node.get("value").isArray());
        return request -> {
          JsonNode actual = request.at(pointer);
          for (JsonNode candidate : node.get("value")) {
            if (equalJson(actual, candidate)) {
              return true;
            }
          }
          return false;
        };
      default:
        throw new IOException("Unsupported MCP policy operation");
    }
  }

  private static boolean validPointer(String path) {
    if (!path.isEmpty() && path.charAt(0) != '/') {
      return false;
    }
    for (int i = 0; i < path.length(); i++) {
      if (path.charAt(i) == '~' && (++i == path.length() || (path.charAt(i) != '0' && path.charAt(i) != '1'))) {
        return false;
      }
    }
    return true;
  }

  private static boolean equalJson(JsonNode actual, JsonNode expected) {
    return !actual.isMissingNode() && actual.equals((left, right) -> {
      if (left.isNumber() && right.isNumber()) {
        return left.decimalValue().compareTo(right.decimalValue());
      }
      return left.equals(right) ? 0 : 1;
    }, expected);
  }

  private static boolean fields(JsonNode node, String... names) {
    if (node == null || !node.isObject() || node.size() != names.length) {
      return false;
    }
    for (String name : names) {
      if (!node.has(name)) {
        return false;
      }
    }
    return true;
  }

  private static void require(boolean valid) throws IOException {
    if (!valid) {
      throw new IOException("Invalid MCP request policy");
    }
  }
}
