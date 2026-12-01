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
package xfmg.tokenmanagement.cli.impl;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import xfmg.tokenmanagement.service.TokenClientDefinition;

public final class TokenPermissionPolicyBuilder {

  private static final String FORMAT = "json-request-rules/v1";
  private static final int MAX_POLICY_BYTES = 64 * 1024;
  private static final int MAX_RULES = 100;
  private static final int MAX_CONDITIONS = 256;
  private static final int MAX_GROUP_DEPTH = 8;

  private final ObjectMapper objectMapper = new ObjectMapper()
      .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

  public String build(TokenClientDefinition definition, String[] permissionEntries) {
    JsonNode hints = readObject(definition.getEditorHints(), "editorHints");
    if (!FORMAT.equals(hints.path("format").asText())) {
      throw invalid("This client does not use the " + FORMAT + " permission editor; use -detailsJson.");
    }
    JsonNode schema = readObject(definition.getDetailsSchema(), "detailsSchema");
    validateRulesSchema(schema);
    JsonNode policyType = requiredConstant(schema, "policyType");
    JsonNode version = requiredConstant(schema, "version");
    JsonNode defaultValue = requiredConstant(schema, "default");

    if (permissionEntries == null || permissionEntries.length == 0) {
      throw invalid("At least one -permissions entry is required.");
    }
    if (permissionEntries.length > MAX_RULES) {
      throw invalid("At most " + MAX_RULES + " permission entries are allowed.");
    }

    ArrayNode rules = objectMapper.createArrayNode();
    Set<String> seenEntries = new HashSet<>();
    for (String entry : permissionEntries) {
      if (entry == null || entry.trim().isEmpty()) {
        throw invalid("Permission entries must not be empty.");
      }
      if (!seenEntries.add(entry)) {
        throw invalid("Duplicate permission entry: " + entry);
      }
      if ("all".equals(entry)) {
        if (permissionEntries.length != 1) {
          throw invalid("The all entry cannot be combined with other permission entries.");
        }
        JsonNode allAccessCondition = hints.get("allAccessCondition");
        if (allAccessCondition == null) {
          throw invalid("This client does not publish an all-access permission entry.");
        }
        validateCondition(allAccessCondition, new ConditionCount(), 0);
        addRule(rules, allAccessCondition);
      } else if (entry.startsWith("operation:")) {
        addRule(rules, operationCondition(hints, entry.substring("operation:".length())));
      } else if (entry.startsWith("preset:")) {
        String name = entry.substring("preset:".length());
        JsonNode condition = getPresets(hints).get(name);
        if (name.isBlank() || condition == null) {
          throw invalid("Unknown permission preset '" + name + "'. Use listtokenclients to see available presets.");
        }
        addRule(rules, condition);
      } else if (entry.startsWith("rule:")) {
        if (!hints.path("advancedRules").asBoolean(false)) {
          throw invalid("This client does not enable detailed rule entries.");
        }
        JsonNode condition = new ConditionParser(entry.substring("rule:".length())).parse();
        addRule(rules, condition);
      } else {
        throw invalid("Unknown permission entry '" + entry
            + "'. Use all, operation:<value>, preset:<name>, or rule:<condition>.");
      }
    }

    if (rules.size() == 0) {
      throw invalid("At least one permission rule is required.");
    }

    ConditionCount count = new ConditionCount();
    for (JsonNode rule : rules) {
      validateCondition(rule.path("when"), count, 0);
    }
    if (count.nodes > MAX_CONDITIONS) {
      throw invalid("A policy may contain at most " + MAX_CONDITIONS + " condition nodes.");
    }

    ObjectNode details = objectMapper.createObjectNode();
    details.set("policyType", policyType.deepCopy());
    details.set("version", version.deepCopy());
    details.set("default", defaultValue.deepCopy());
    details.set("rules", rules);
    String result = details.toString();
    if (result.getBytes(StandardCharsets.UTF_8).length > MAX_POLICY_BYTES) {
      throw invalid("The generated policy exceeds " + MAX_POLICY_BYTES + " bytes.");
    }
    return result;
  }

  public String validateRawDetailsJson(String detailsJson) {
    JsonNode details = readJson(detailsJson, "detailsJson");
    if (!details.isObject()) {
      throw invalid("detailsJson must be a JSON object.");
    }
    return details.toString();
  }

  public List<String> describeAvailableEntries(TokenClientDefinition definition) {
    JsonNode hints = definition.getEditorHints() == null ? null
        : readObject(definition.getEditorHints(), "editorHints");
    if (hints == null || !FORMAT.equals(hints.path("format").asText())) {
      String format = hints == null ? "not provided" : hints.path("format").asText("not provided");
      return List.of("No built-in permission-entry editor for format '" + format
          + "'; use -detailsJson for this client.");
    }
    validateRulesSchema(readObject(definition.getDetailsSchema(), "detailsSchema"));

    List<String> descriptions = new ArrayList<>();
    if (hints.has("allAccessCondition")) {
      descriptions.add("all");
    }
    JsonNode presets = getPresets(hints);
    var entries = presets.fields();
    while (entries.hasNext()) {
      var preset = entries.next();
      if (preset.getKey().isBlank()) {
        throw invalid("Permission preset names must not be blank.");
      }
      validateCondition(preset.getValue(), new ConditionCount(), 0);
      descriptions.add("preset:" + preset.getKey());
    }
    JsonNode operationLevel = hints.path("operationLevel");
    if (operationLevel.isObject()) {
      validateOperationHints(operationLevel);
      JsonNode input = operationLevel.path("input");
      JsonNode choices = input.path("enum");
      for (JsonNode choice : choices) {
        descriptions.add("operation:" + choice.asText());
      }
    }
    if (hints.path("advancedRules").asBoolean(false)) {
      descriptions.add("rule:<condition> (see createtoken help for condition syntax)");
    }
    if (descriptions.isEmpty()) {
      descriptions.add("No permission entries are published; use -detailsJson if appropriate.");
    }
    return descriptions;
  }

  private JsonNode getPresets(JsonNode hints) {
    JsonNode presets = hints.path("presets");
    if (!presets.isMissingNode() && !presets.isObject()) {
      throw invalid("The client's presets must be a JSON object.");
    }
    return presets;
  }

  private JsonNode operationCondition(JsonNode hints, String rawValue) {
    JsonNode operationLevel = hints.path("operationLevel");
    validateOperationHints(operationLevel);
    JsonNode input = operationLevel.path("input");
    String path = input.path("path").asText(null);
    String valueType = input.path("valueType").asText(null);
    JsonNode value = parseOperationValue(rawValue, valueType);
    JsonNode choices = input.path("enum");
    boolean found = false;
    for (JsonNode choice : choices) {
      if (choice.equals(value)) {
        found = true;
        break;
      }
    }
    if (!found) {
      throw invalid("Unknown operation permission '" + rawValue + "'. See listtokenclients for valid values.");
    }

    ObjectNode inputCondition = objectMapper.createObjectNode();
    inputCondition.put("path", path);
    inputCondition.put("op", "eq");
    inputCondition.set("value", value);

    ArrayNode conditions = objectMapper.createArrayNode();
    JsonNode fixedConditions = operationLevel.get("fixedConditions");
    if (fixedConditions != null) {
      for (JsonNode condition : fixedConditions) {
        conditions.add(condition.deepCopy());
      }
    }
    conditions.add(inputCondition);
    if (conditions.size() == 1) {
      return conditions.get(0);
    }
    ObjectNode result = objectMapper.createObjectNode();
    result.set("all", conditions);
    return result;
  }

  private void validateOperationHints(JsonNode operationLevel) {
    JsonNode input = operationLevel.path("input");
    if (!operationLevel.isObject() || !input.isObject()) {
      throw invalid("This client does not publish operation-level permission entries.");
    }
    String path = input.path("path").asText(null);
    String valueType = input.path("valueType").asText(null);
    JsonNode choices = input.path("enum");
    if (!"eq".equals(input.path("op").asText()) || path == null || !choices.isArray()) {
      throw invalid("This client's operation-level permission hint is not supported by the CLI editor.");
    }
    validatePath(path);
    for (JsonNode choice : choices) {
      if (choice.isContainerNode() || choice.isNull()
          || !parseOperationValue(choice.asText(), valueType).equals(choice)) {
        throw invalid("Operation choices must be scalar values matching the published valueType.");
      }
    }

    JsonNode fixedConditions = operationLevel.get("fixedConditions");
    if (fixedConditions != null) {
      if (!fixedConditions.isArray()) {
        throw invalid("The client's operationLevel.fixedConditions must be an array.");
      }
      for (JsonNode condition : fixedConditions) {
        validateCondition(condition, new ConditionCount(), 0);
      }
    }
  }

  private JsonNode parseOperationValue(String value, String valueType) {
    try {
      if ("string".equals(valueType)) {
        return objectMapper.getNodeFactory().textNode(value);
      }
      if ("integer".equals(valueType)) {
        return objectMapper.getNodeFactory().numberNode(new BigInteger(value));
      }
      if ("number".equals(valueType)) {
        return objectMapper.getNodeFactory().numberNode(new BigDecimal(value));
      }
      if ("boolean".equals(valueType) && ("true".equals(value) || "false".equals(value))) {
        return objectMapper.getNodeFactory().booleanNode(Boolean.parseBoolean(value));
      }
    } catch (NumberFormatException e) {
      throw invalid("Operation permission value does not match the published valueType '" + valueType + "'.");
    }
    throw invalid("Unsupported operation permission valueType '" + valueType + "'.");
  }

  private JsonNode requiredConstant(JsonNode schema, String field) {
    JsonNode required = schema.path("required");
    if (!required.isArray() || !contains(required, field)) {
      throw invalid("The client detailsSchema must require '" + field + "'.");
    }
    JsonNode constant = schema.path("properties").path(field).get("const");
    if (constant == null || constant.isNull() || constant.isContainerNode()) {
      throw invalid("The client detailsSchema must define a scalar const for '" + field + "'.");
    }
    return constant;
  }

  private void validateRulesSchema(JsonNode schema) {
    JsonNode policyType = requiredConstant(schema, "policyType");
    JsonNode version = requiredConstant(schema, "version");
    JsonNode defaultValue = requiredConstant(schema, "default");
    if (!"object".equals(schema.path("type").asText())
        || !policyType.isTextual() || !version.isIntegralNumber() || version.intValue() < 1
        || !defaultValue.isTextual() || !"deny".equals(defaultValue.textValue())
        || !"array".equals(schema.path("properties").path("rules").path("type").asText())) {
      throw invalid("The client detailsSchema is incompatible with " + FORMAT + ".");
    }
  }

  private boolean contains(JsonNode values, String expected) {
    for (JsonNode value : values) {
      if (expected.equals(value.asText())) {
        return true;
      }
    }
    return false;
  }

  private void addRule(ArrayNode rules, JsonNode condition) {
    ObjectNode rule = objectMapper.createObjectNode();
    rule.set("when", condition.deepCopy());
    rules.add(rule);
  }

  private void validateCondition(JsonNode condition, ConditionCount count, int groupDepth) {
    if (condition == null || !condition.isObject()) {
      throw invalid("Permission conditions must be JSON objects.");
    }
    count.nodes++;
    if (count.nodes > MAX_CONDITIONS) {
      throw invalid("A policy may contain at most " + MAX_CONDITIONS + " condition nodes.");
    }
    if (condition.has("all") || condition.has("any")) {
      if (condition.size() != 1) {
        throw invalid("Condition groups must not contain additional fields.");
      }
      if (++groupDepth > MAX_GROUP_DEPTH) {
        throw invalid("Permission conditions may be nested at most " + MAX_GROUP_DEPTH + " groups deep.");
      }
      JsonNode children = condition.has("all") ? condition.get("all") : condition.get("any");
      if (!children.isArray() || children.size() == 0) {
        throw invalid("Condition groups must contain at least one condition.");
      }
      for (JsonNode child : children) {
        validateCondition(child, count, groupDepth);
      }
      return;
    }

    JsonNode operation = condition.get("op");
    if (operation == null || !operation.isTextual()) {
      throw invalid("A permission condition must have an operator.");
    }
    switch (operation.textValue()) {
      case "always":
        if (condition.size() != 1) {
          throw invalid("The always condition must not contain additional fields.");
        }
        return;
      case "exists":
        if (condition.size() != 2) {
          throw invalid("The exists condition requires only path and op.");
        }
        validateConditionPath(condition.get("path"));
        return;
      case "eq":
        if (condition.size() != 3 || !condition.has("value")) {
          throw invalid("The eq condition requires path, op, and value.");
        }
        validateConditionPath(condition.get("path"));
        return;
      case "in":
        if (condition.size() != 3 || !condition.has("value") || !condition.get("value").isArray()
            || condition.get("value").size() == 0) {
          throw invalid("The in condition requires path, op, and a non-empty JSON array value.");
        }
        validateConditionPath(condition.get("path"));
        return;
      default:
        throw invalid("Unsupported permission condition operator '" + operation.textValue() + "'.");
    }
  }

  private void validateConditionPath(JsonNode path) {
    if (path == null || !path.isTextual()) {
      throw invalid("A permission condition path must be a JSON Pointer string.");
    }
    validatePath(path.textValue());
  }

  private void validatePath(String path) {
    if (path.isEmpty()) {
      return;
    }
    if (!path.startsWith("/")) {
      throw invalid("A permission path must be a JSON Pointer starting with '/'.");
    }
    for (int i = 0; i < path.length(); i++) {
      if (path.charAt(i) == '~') {
        if (i + 1 >= path.length() || (path.charAt(i + 1) != '0' && path.charAt(i + 1) != '1')) {
          throw invalid("JSON Pointer '~' characters must be escaped as '~0' or '~1'.");
        }
        i++;
      }
    }
  }

  private JsonNode readObject(String json, String name) {
    JsonNode node = readJson(json, name);
    if (!node.isObject()) {
      throw invalid(name + " must contain a JSON object.");
    }
    return node;
  }

  private JsonNode readJson(String json, String name) {
    if (json == null || json.trim().isEmpty()) {
      throw invalid(name + " must contain JSON.");
    }
    try {
      JsonNode node = objectMapper.readTree(json);
      if (node == null) {
        throw invalid(name + " must contain JSON.");
      }
      return node;
    } catch (JsonProcessingException e) {
      throw invalid(name + " is not valid JSON.");
    }
  }

  private IllegalArgumentException invalid(String message) {
    return new IllegalArgumentException(message);
  }

  private final class ConditionParser {

    private final String expression;
    private int index;

    private ConditionParser(String expression) {
      this.expression = expression;
    }

    private JsonNode parse() {
      skipWhitespace();
      JsonNode condition = parseCondition(0);
      skipWhitespace();
      if (index != expression.length()) {
        throw invalid("Unexpected text at the end of the rule condition.");
      }
      validateCondition(condition, new ConditionCount(), 0);
      return condition;
    }

    private JsonNode parseCondition(int depth) {
      if (depth > MAX_GROUP_DEPTH) {
        throw invalid("Permission conditions may be nested at most " + MAX_GROUP_DEPTH + " groups deep.");
      }
      String operator = readIdentifier();
      expect('(');
      if ("always".equals(operator)) {
        expect(')');
        ObjectNode result = objectMapper.createObjectNode();
        result.put("op", "always");
        return result;
      }
      if ("exists".equals(operator)) {
        JsonNode path = readValue();
        expect(')');
        validateConditionPath(path);
        ObjectNode result = objectMapper.createObjectNode();
        result.set("path", path);
        result.put("op", "exists");
        return result;
      }
      if ("eq".equals(operator) || "in".equals(operator)) {
        JsonNode path = readValue();
        expect(',');
        JsonNode value = readValue();
        expect(')');
        validateConditionPath(path);
        ObjectNode result = objectMapper.createObjectNode();
        result.set("path", path);
        result.put("op", operator);
        if ("in".equals(operator) && (!value.isArray() || value.size() == 0)) {
          throw invalid("The in condition requires a non-empty JSON array value.");
        }
        result.set("value", value);
        return result;
      }
      if ("all".equals(operator) || "any".equals(operator)) {
        ArrayNode children = objectMapper.createArrayNode();
        skipWhitespace();
        if (peek(')')) {
          throw invalid("Condition groups must contain at least one condition.");
        }
        while (true) {
          children.add(parseCondition(depth + 1));
          skipWhitespace();
          if (peek(')')) {
            index++;
            break;
          }
          expect(',');
        }
        ObjectNode result = objectMapper.createObjectNode();
        result.set(operator, children);
        return result;
      }
      throw invalid("Unknown condition operator '" + operator + "'.");
    }

    private JsonNode readValue() {
      skipWhitespace();
      int start = index;
      int containerDepth = 0;
      boolean inString = false;
      boolean escaped = false;
      while (index < expression.length()) {
        char current = expression.charAt(index);
        if (inString) {
          if (escaped) {
            escaped = false;
          } else if (current == '\\') {
            escaped = true;
          } else if (current == '"') {
            inString = false;
          }
        } else if (current == '"') {
          inString = true;
        } else if (current == '{' || current == '[') {
          containerDepth++;
        } else if (current == '}' || current == ']') {
          containerDepth--;
        } else if (containerDepth == 0 && (current == ',' || current == ')')) {
          break;
        }
        index++;
      }
      String json = expression.substring(start, index).trim();
      if (json.isEmpty()) {
        throw invalid("A condition argument is missing.");
      }
      try {
        JsonNode value = objectMapper.readTree(json);
        if (value == null) {
          throw invalid("A condition argument must be a JSON value.");
        }
        return value;
      } catch (JsonProcessingException e) {
        throw invalid("Condition values must use valid JSON syntax.");
      }
    }

    private String readIdentifier() {
      skipWhitespace();
      int start = index;
      while (index < expression.length() && Character.isLetter(expression.charAt(index))) {
        index++;
      }
      if (start == index) {
        throw invalid("A condition operator is required.");
      }
      return expression.substring(start, index);
    }

    private void expect(char expected) {
      skipWhitespace();
      if (index >= expression.length() || expression.charAt(index) != expected) {
        throw invalid("Expected '" + expected + "' in the rule condition.");
      }
      index++;
    }

    private boolean peek(char expected) {
      skipWhitespace();
      return index < expression.length() && expression.charAt(index) == expected;
    }

    private void skipWhitespace() {
      while (index < expression.length() && Character.isWhitespace(expression.charAt(index))) {
        index++;
      }
    }
  }

  private static final class ConditionCount {

    private int nodes;
  }
}
