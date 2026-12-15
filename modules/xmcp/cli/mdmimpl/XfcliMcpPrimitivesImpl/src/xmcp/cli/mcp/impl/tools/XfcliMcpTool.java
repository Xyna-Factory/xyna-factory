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
package xmcp.cli.mcp.impl.tools;

import java.util.List;

import xfmg.xfctrl.datamodel.json.JSONKeyValue;
import xfmg.xfctrl.datamodel.json.JSONObject;
import xfmg.xfctrl.datamodel.json.JSONValue;
import xint.mcp.schema.Content;
import xint.mcp.schema.TextContent;
import xint.mcp.schema.Tool;
import xint.mcp.schema.ToolCallResult;
import xmcp.cli.mcp.impl.ResourceManagement;

abstract class XfcliMcpTool extends Tool {

  private static final long serialVersionUID = 1L;

  protected void configure(String name, String resourceName, String title, String description) {
    unversionedSetName("cli-" + name);
    unversionedSetTitel(title);
    unversionedSetDescription(description);
    unversionedSetInputSchema(JSONObject.fromJson(ResourceManagement.loadResource(resourceName + "/inputschema.json")));
    unversionedSetOutputSchema(JSONObject.fromJson(ResourceManagement.loadResource(resourceName + "/outputschema.json")));
  }

  protected ToolCallResult errorResult(String message) {
    Content content = new TextContent.Builder().type("text").text(message).instance();
    JSONValue value = new JSONValue.Builder().type("STRING").stringOrNumberValue(message).instance();
    JSONObject structuredContent = new JSONObject.Builder()
        .members(List.of(new JSONKeyValue.Builder().key("error").value(value).instance()))
        .instance();
    return new ToolCallResult.Builder().isError(true).content(List.of(content)).structuredContent(structuredContent).instance();
  }

  protected JSONValue stringValue(String value) {
    return new JSONValue.Builder().type("STRING").stringOrNumberValue(value).instance();
  }

  protected ToolCallResult successResult(JSONObject structuredContent, String text) {
    Content content = new TextContent.Builder().type("text").text(text).instance();
    return new ToolCallResult.Builder().isError(false).content(List.of(content)).structuredContent(structuredContent).instance();
  }
}
