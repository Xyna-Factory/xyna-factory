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

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

import com.gip.xyna.xmcp.xfcli.AXynaCommand;
import com.gip.xyna.xmcp.xfcli.CLIRegistry;
import xfmg.xfctrl.datamodel.json.JSONObject;
import xfmg.xfctrl.datamodel.json.JSONKeyValue;
import xfmg.xfctrl.datamodel.json.JSONValue;
import xint.mcp.schema.ToolCallResult;

public class ListCliCommandsTool extends XfcliMcpTool {

  private static final long serialVersionUID = 1L;

  public ListCliCommandsTool() {
    configure("list", "ListCliCommandsTool", "List CLI Commands",
        "List available Xyna Factory CLI commands and their descriptions. Optionally filter by a "
            + "case-insensitive substring in the command name or description.");
  }

  @Override
  public ToolCallResult call(JSONObject input) {
    JSONValue searchValue = input == null ? null : input.getMember("search");
    if (searchValue != null && !"STRING".equals(searchValue.getType())) {
      return errorResult("The CLI command search filter must be a string.");
    }
    String search = searchValue == null || searchValue.getStringOrNumberValue() == null
        ? "" : searchValue.getStringOrNumberValue().trim().toLowerCase(Locale.ROOT);

    try {
      Map<String, Class<? extends AXynaCommand>> commandClasses =
          CLIRegistry.getInstance().getAllDistinctCommandClasses();
      Map<String, AXynaCommand> commands = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
      for (Class<? extends AXynaCommand> commandClass : commandClasses.values()) {
        AXynaCommand command = commandClass.getConstructor().newInstance();
        commands.put(command.getCommandName(), command);
      }

      List<JSONValue> commandValues = new ArrayList<>();
      List<String> descriptions = new ArrayList<>();
      for (AXynaCommand command : commands.values()) {
        String commandName = command.getCommandName();
        String description = command.getDescription();
        if (!search.isEmpty()
            && !commandName.toLowerCase(Locale.ROOT).contains(search)
            && !description.toLowerCase(Locale.ROOT).contains(search)) {
          continue;
        }
        List<JSONKeyValue> commandMembers = List.of(
            new JSONKeyValue.Builder().key("name").value(stringValue(commandName)).instance(),
            new JSONKeyValue.Builder().key("description").value(stringValue(description)).instance());
        JSONObject commandObject = new JSONObject.Builder().members(commandMembers).instance();
        commandValues.add(new JSONValue.Builder().type("OBJECT").objectValue(commandObject).instance());
        descriptions.add(description);
      }

      JSONValue commandsValue = new JSONValue.Builder().type("ARRAY").arrayValue(commandValues).instance();
      JSONObject result = new JSONObject.Builder()
          .members(List.of(new JSONKeyValue.Builder().key("commands").value(commandsValue).instance()))
          .instance();
      return successResult(result, String.join("\n", descriptions));
    } catch (ReflectiveOperationException e) {
      return errorResult("Could not list CLI commands: " + e.getMessage());
    }
  }
}
