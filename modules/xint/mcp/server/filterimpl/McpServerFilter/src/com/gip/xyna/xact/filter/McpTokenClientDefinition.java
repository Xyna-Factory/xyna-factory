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

import java.util.LinkedHashSet;
import java.util.Set;

import xint.mcp.schema.Tool;
import xfmg.tokenmanagement.TokenClientDefinition;


public final class McpTokenClientDefinition {

  private McpTokenClientDefinition() {
  }


  public static TokenClientDefinition build(String clientId, McpPrimitivesData primitivesData) {
    Set<String> toolNames = new LinkedHashSet<>();
    if (primitivesData != null) {
      for (Tool tool : primitivesData.getTools()) {
        if (tool != null && tool.getName() != null && !tool.getName().trim().isEmpty()) {
          toolNames.add(tool.getName());
        }
      }
    }

    String detailsSchema = """
        {
          "$schema": "https://json-schema.org/draft/2020-12/schema",
          "type": "object",
          "required": ["policyType", "version", "default", "rules"],
          "properties": {
            "policyType": { "const": "mcp-json-request-policy" },
            "version": { "const": 1 },
            "default": { "const": "deny" },
            "rules": {
              "type": "array",
              "maxItems": 100,
              "items": { "$ref": "#/$defs/rule" }
            }
          },
          "$defs": {
            "rule": {
              "type": "object",
              "required": ["when"],
              "properties": { "when": { "$ref": "#/$defs/condition" } },
              "additionalProperties": false
            },
            "condition": {
              "oneOf": [
                { "$ref": "#/$defs/always" },
                { "$ref": "#/$defs/exists" },
                { "$ref": "#/$defs/eq" },
                { "$ref": "#/$defs/in" },
                { "$ref": "#/$defs/group" }
              ]
            },
            "always": {
              "type": "object",
              "required": ["op"],
              "properties": { "op": { "const": "always" } },
              "additionalProperties": false
            },
            "exists": {
              "type": "object",
              "required": ["path", "op"],
              "properties": {
                "path": { "type": "string" },
                "op": { "const": "exists" }
              },
              "additionalProperties": false
            },
            "eq": {
              "type": "object",
              "required": ["path", "op", "value"],
              "properties": {
                "path": { "type": "string" },
                "op": { "const": "eq" },
                "value": {}
              },
              "additionalProperties": false
            },
            "in": {
              "type": "object",
              "required": ["path", "op", "value"],
              "properties": {
                "path": { "type": "string" },
                "op": { "const": "in" },
                "value": { "type": "array", "minItems": 1 }
              },
              "additionalProperties": false
            },
            "group": {
              "oneOf": [
                { "$ref": "#/$defs/all" },
                { "$ref": "#/$defs/any" }
              ]
            },
            "all": {
              "type": "object",
              "required": ["all"],
              "properties": {
                "all": {
                  "type": "array",
                  "minItems": 1,
                  "items": { "$ref": "#/$defs/condition" }
                }
              },
              "additionalProperties": false
            },
            "any": {
              "type": "object",
              "required": ["any"],
              "properties": {
                "any": {
                  "type": "array",
                  "minItems": 1,
                  "items": { "$ref": "#/$defs/condition" }
                }
              },
              "additionalProperties": false
            }
          },
          "additionalProperties": false
        }
        """;

    return new TokenClientDefinition.Builder()
        .clientId(clientId)
        .displayName("MCP server filter")
        .description("Authorization rules for requests to this MCP server")
        .detailsSchema(detailsSchema)
        .editorHints(buildEditorHints(toolNames))
        .instance();
  }

  static String buildEditorHints(Set<String> toolNames) {
    StringBuilder grants = new StringBuilder("\"grants\":{\"protocol\":{\"path\":\"/method\",\"op\":\"in\","
        + "\"value\":[\"server/discover\",\"initialize\",\"notifications/initialized\",\"ping\","
        + "\"tools/list\",\"resources/list\",\"prompts/list\"]}");
    for (String toolName : toolNames) {
      String escapedName = escapeJson(toolName);
      grants.append(",\"tool:").append(escapedName).append("\":{\"all\":[")
          .append("{\"path\":\"/method\",\"op\":\"eq\",\"value\":\"tools/call\"},")
          .append("{\"path\":\"/params/name\",\"op\":\"eq\",\"value\":\"").append(escapedName)
          .append("\"}]}");
    }
    grants.append('}');
    return "{\"format\":\"json-request-rules/v1\",\"allAccessCondition\":{\"op\":\"always\"},"
        + grants + ",\"advancedRules\":true}";
  }


  private static String escapeJson(String value) {
    StringBuilder result = new StringBuilder();
    for (int i = 0; i < value.length(); i++) {
      char c = value.charAt(i);
      switch (c) {
        case '"': result.append("\\\""); break;
        case '\\': result.append("\\\\"); break;
        case '\b': result.append("\\b"); break;
        case '\f': result.append("\\f"); break;
        case '\n': result.append("\\n"); break;
        case '\r': result.append("\\r"); break;
        case '\t': result.append("\\t"); break;
        default:
          if (c < 0x20) {
            result.append(String.format("\\u%04x", (int) c));
          } else {
            result.append(c);
          }
      }
    }
    return result.toString();
  }
}
