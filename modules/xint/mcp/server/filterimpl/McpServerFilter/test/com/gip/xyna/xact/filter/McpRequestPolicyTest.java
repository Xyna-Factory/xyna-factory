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

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.util.Collections;
import java.util.Set;

import org.junit.Test;

public class McpRequestPolicyTest {

  private static final String ALWAYS = "{\"op\":\"always\"}";

  @Test
  public void publishedProtocolGrantAllowsDiscoveryAndListingButNotPrimitiveUse() throws IOException {
    String hints = McpTokenClientDefinition.build("mcpserver:", null).getEditorHints();
    String condition = McpRequestPolicy.parseRequest(hints).at("/grants/protocol").toString();
    McpRequestPolicy policy = McpRequestPolicy.parse(withRules(rule(condition)));
    for (String method : new String[] {"server/discover", "initialize", "notifications/initialized", "ping",
        "tools/list", "resources/list", "prompts/list"}) {
      assertTrue(method, policy.allows(McpRequestPolicy.parseRequest("{\"method\":\"" + method + "\"}")));
    }
    for (String method : new String[] {"tools/call", "resources/read", "prompts/get", "unknown"}) {
      assertFalse(method, policy.allows(McpRequestPolicy.parseRequest("{\"method\":\"" + method + "\"}")));
    }
  }

  @Test
  public void publishedToolGrantsMatchOnlyTheNamedToolCalls() throws IOException {
    String hints = McpTokenClientDefinition.buildEditorHints(Set.of("protocol", "a\"b"));
    var grants = McpRequestPolicy.parseRequest(hints).path("grants");
    assertTrue(grants.has("protocol"));
    assertTrue(grants.has("tool:protocol"));
    String condition = grants.path("tool:a\"b").toString();
    McpRequestPolicy policy = McpRequestPolicy.parse(withRules(rule(condition)));
    assertTrue(policy.allows(McpRequestPolicy.parseRequest(
        "{\"method\":\"tools/call\",\"params\":{\"name\":\"a\\\"b\"}}")));
    assertFalse(policy.allows(McpRequestPolicy.parseRequest(
        "{\"method\":\"tools/call\",\"params\":{\"name\":\"protocol\"}}")));
    assertFalse(policy.allows(McpRequestPolicy.parseRequest(
        "{\"method\":\"tools/list\",\"params\":{\"name\":\"a\\\"b\"}}")));
  }

  @Test
  public void evaluatesNestedRulesWithTypedValuesAndEscapedPointers() throws IOException {
    McpRequestPolicy policy = McpRequestPolicy.parse(withRules("""
        {"when":{"all":[
          {"path":"/params/a~1b~0/0","op":"exists"},
          {"any":[
            {"path":"/params/a~1b~0/0","op":"in","value":[null,{"n":1}]},
            {"path":"/method","op":"eq","value":"ping"}
          ]}
        ]}},{"when":{"path":"/method","op":"eq","value":"initialize"}}
        """));
    assertTrue(policy.allows(McpRequestPolicy.parseRequest("{\"params\":{\"a/b~\":[{\"n\":1.0}]}}")));
    assertTrue(policy.allows(McpRequestPolicy.parseRequest("{\"params\":{\"a/b~\":[null]}}")));
    assertTrue(policy.allows(McpRequestPolicy.parseRequest("{\"method\":\"initialize\"}")));
    assertFalse(policy.allows(McpRequestPolicy.parseRequest("{\"params\":{\"a/b~\":[{\"n\":\"1\"}]}}")));
    assertFalse(policy.allows(McpRequestPolicy.parseRequest("{\"method\":\"ping\"}")));
    assertFalse(McpRequestPolicy.parse(withRules("")).allows(McpRequestPolicy.parseRequest("{}")));
  }

  @Test
  public void rejectsMalformedPoliciesEvenAfterAnAlwaysRule() {
    for (String invalid : new String[] {
        "{\"op\":\"unknown\"}", "{\"all\":[]}", "{\"any\":{}}", "{\"op\":\"always\",\"extra\":0}",
        "{\"op\":\"always\",\"op\":\"always\"}", "{\"op\":\"eq\",\"path\":\"/bad~2\",\"value\":0}",
        "{\"op\":\"in\",\"path\":\"/x\",\"value\":0}", "{\"op\":\"eq\",\"path\":\"/x\"}"
    }) {
      assertThrows(invalid, IOException.class, () -> McpRequestPolicy.parse(withRules(rule(ALWAYS) + "," + rule(invalid))));
    }
    assertThrows(IOException.class, () -> McpRequestPolicy.parse(withRules("").replace("\"version\":1", "\"version\":2")));
    assertThrows(IOException.class, () -> McpRequestPolicy.parse(withRules("") + "{}"));
    assertThrows(IOException.class, () -> McpRequestPolicy.parseRequest("{\"params\":{\"x\":0,\"x\":1}}"));
    assertThrows(IOException.class, () -> McpRequestPolicy.parseRequest("[]"));
  }

  @Test
  public void enforcesPolicyBoundaries() throws IOException {
    McpRequestPolicy.parse(withRules(repeat(rule(ALWAYS), 100)));
    assertThrows(IOException.class, () -> McpRequestPolicy.parse(withRules(repeat(rule(ALWAYS), 101))));
    McpRequestPolicy.parse(withRules(rule("{\"all\":[" + repeat(ALWAYS, 255) + "]}")));
    assertThrows(IOException.class, () -> McpRequestPolicy.parse(withRules(rule("{\"all\":[" + repeat(ALWAYS, 256) + "]}"))));
    String depthEight = "{\"all\":[".repeat(8) + ALWAYS + "]}".repeat(8);
    McpRequestPolicy.parse(withRules(rule(depthEight)));
    assertThrows(IOException.class, () -> McpRequestPolicy.parse(withRules(rule("{\"any\":[" + depthEight + "]}"))));
    String policy = withRules(rule(ALWAYS));
    McpRequestPolicy.parse(policy + " ".repeat(64 * 1024 - policy.length()));
    assertThrows(IOException.class, () -> McpRequestPolicy.parse(policy + " ".repeat(64 * 1024 + 1 - policy.length())));
    assertThrows(IOException.class, () -> McpRequestPolicy.parse(withRules(rule(
        "{\"path\":\"/x\",\"op\":\"eq\",\"value\":\"" + "\u00e9".repeat(33_000) + "\"}"))));
  }

  @Test
  public void tokenOwnedAndAnonymousSessionsCannotBeInterchanged() {
    McpLegacySession authenticated = new McpLegacySession("session", true, "client", "1", "version", "owner");
    McpLegacySession anonymous = new McpLegacySession("legacy", true, "client", "1", "version", null);
    assertTrue(authenticated.isOwnedBy("owner"));
    assertFalse(authenticated.isOwnedBy("other"));
    assertFalse(authenticated.isOwnedBy(null));
    assertTrue(anonymous.isOwnedBy(null));
    assertFalse(anonymous.isOwnedBy("owner"));
  }

  private static String withRules(String rules) {
    return "{\"policyType\":\"mcp-json-request-policy\",\"version\":1,\"default\":\"deny\",\"rules\":[" + rules + "]}";
  }

  private static String rule(String condition) {
    return "{\"when\":" + condition + "}";
  }

  private static String repeat(String value, int count) {
    return String.join(",", Collections.nCopies(count, value));
  }
}
