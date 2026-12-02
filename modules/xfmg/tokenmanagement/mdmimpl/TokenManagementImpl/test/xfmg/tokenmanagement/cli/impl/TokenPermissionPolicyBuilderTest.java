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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import xfmg.tokenmanagement.service.TokenClientDefinition;

public class TokenPermissionPolicyBuilderTest {

  private static final String SCHEMA = "{\"type\":\"object\",\"required\":[\"policyType\",\"version\","
      + "\"default\",\"rules\"],\"properties\":{\"policyType\":{\"const\":\"example-policy\"},"
      + "\"version\":{\"const\":1},\"default\":{\"const\":\"deny\"},\"rules\":{\"type\":\"array\"}}}";
  private static final String HINTS = "{\"format\":\"json-request-rules/v1\","
      + "\"allAccessCondition\":{\"op\":\"always\"},"
      + "\"grants\":{\"status\":{\"path\":\"/action\",\"op\":\"eq\",\"value\":\"status\"},"
      + "\"execute\":{\"all\":[{\"path\":\"/method\",\"op\":\"eq\",\"value\":\"tools/call\"},"
      + "{\"path\":\"/params/name\",\"op\":\"eq\",\"value\":\"execute\"}]}},\"advancedRules\":true}";

  private final ObjectMapper objectMapper = new ObjectMapper();
  private final TokenPermissionPolicyBuilder builder = new TokenPermissionPolicyBuilder();

  @Test
  public void buildsAllAccessAndGrantEntriesFromDefinitionHints() throws Exception {
    JsonNode allPolicy = objectMapper.readTree(builder.build(definition(), new String[] {"all"}));
    assertEquals("example-policy", allPolicy.path("policyType").asText());
    assertEquals("always", allPolicy.path("rules").get(0).path("when").path("op").asText());

    JsonNode grantPolicy = objectMapper.readTree(builder.build(definition(), new String[] {"grant:execute"}));
    JsonNode conditions = grantPolicy.path("rules").get(0).path("when").path("all");
    assertEquals("tools/call", conditions.get(0).path("value").asText());
    assertEquals("execute", conditions.get(1).path("value").asText());
  }

  @Test
  public void listsAndCombinesClientDefinedGrants() throws Exception {
    TokenClientDefinition client = definition();
    JsonNode policy = objectMapper.readTree(builder.build(client, new String[] {"grant:status", "grant:execute"}));
    assertEquals(2, policy.path("rules").size());
    assertEquals(objectMapper.readTree("""
        {"path":"/action","op":"eq","value":"status"}
        """), policy.at("/rules/0/when"));
    assertTrue(builder.describeAvailableEntries(client).contains("grant:status"));
    assertTrue(builder.describeAvailableEntries(client).contains("grant:execute"));
    assertThrows(IllegalArgumentException.class, () -> builder.build(client, new String[] {"grant:unknown"}));
    assertThrows(IllegalArgumentException.class, () -> builder.build(client, new String[] {"grant:"}));
    assertThrows(IllegalArgumentException.class, () -> builder.build(client, new String[] {"preset:status"}));
    assertThrows(IllegalArgumentException.class, () -> builder.build(client, new String[] {"operation:execute"}));
    TokenClientDefinition malformed = new TokenClientDefinition("client-a", "Client A", "Test client", SCHEMA,
        HINTS.replace("\"op\":\"eq\",\"value\":\"status\"", "\"op\":\"unknown\",\"value\":\"status\""));
    assertThrows(IllegalArgumentException.class, () -> builder.build(malformed, new String[] {"grant:status"}));
    assertThrows(IllegalArgumentException.class, () -> builder.describeAvailableEntries(malformed));
    TokenClientDefinition invalidGrants = new TokenClientDefinition("client-a", "Client A", "Test client", SCHEMA,
        "{\"format\":\"json-request-rules/v1\",\"grants\":[]}");
    assertThrows(IllegalArgumentException.class, () -> builder.build(invalidGrants, new String[] {"grant:status"}));
  }

  @Test
  public void compilesNestedTypedDetailedConditions() throws Exception {
    String entry = "rule:all(eq(\"/method\",\"tools/call\"),"
        + "any(exists(\"/params/name\"),in(\"/params/arguments/limit\",[1,2])))";

    JsonNode policy = objectMapper.readTree(builder.build(definition(), new String[] {entry}));
    JsonNode condition = policy.path("rules").get(0).path("when");
    assertEquals("all", condition.fieldNames().next());
    assertEquals("in", condition.path("all").get(1).path("any").get(1).path("op").asText());
    assertEquals(2, condition.path("all").get(1).path("any").get(1).path("value").size());
  }

  @Test
  public void rejectsInvalidJsonPointers() {
    assertThrows(IllegalArgumentException.class,
        () -> builder.build(definition(), new String[] {"rule:exists(\"/bad~2path\")"}));
  }

  private TokenClientDefinition definition() {
    return new TokenClientDefinition("client-a", "Client A", "Test client", SCHEMA, HINTS);
  }
}
