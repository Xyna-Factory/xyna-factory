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
import java.util.Map;

import com.gip.xyna.xmcp.xfcli.AXynaCommand;
import com.gip.xyna.xmcp.xfcli.CLIRegistry;
import xfmg.xfctrl.datamodel.json.JSONObject;
import xfmg.xfctrl.datamodel.json.JSONKeyValue;
import xfmg.xfctrl.datamodel.json.JSONValue;
import xint.mcp.schema.ToolCallResult;

public class HelpCliCommandTool extends XfcliMcpTool {

  private static final long serialVersionUID = 1L;

  public HelpCliCommandTool() {
    configure("help", "HelpCliCommandTool", "Help CLI Command",
        "Show parameter help for a Xyna Factory CLI command");
  }

  @Override
  public ToolCallResult call(JSONObject input) {
    JSONValue commandValue = input.getMember("command");
    if (commandValue == null || !"STRING".equals(commandValue.getType())
        || commandValue.getStringOrNumberValue() == null || commandValue.getStringOrNumberValue().trim().isEmpty()) {
      return errorResult("A non-empty command name is required.");
    }

    String requestedCommand = commandValue.getStringOrNumberValue().trim();
    try {
      Map<String, Class<? extends AXynaCommand>> commands =
          CLIRegistry.getInstance().getAllDistinctCommandClasses();
      Class<? extends AXynaCommand> commandClass = null;
      for (Map.Entry<String, Class<? extends AXynaCommand>> entry : commands.entrySet()) {
        if (entry.getKey().equalsIgnoreCase(requestedCommand)) {
          commandClass = entry.getValue();
          break;
        }
      }
      if (commandClass == null) {
        return errorResult("Unknown CLI command: " + requestedCommand);
      }
      AXynaCommand command = commandClass.getConstructor().newInstance();
      String help = command.getExtendedDescription();
      JSONObject result = new JSONObject.Builder()
          .members(List.of(
              new JSONKeyValue.Builder().key("command").value(stringValue(command.getCommandName())).instance(),
              new JSONKeyValue.Builder().key("help").value(stringValue(help)).instance()))
          .instance();
      return successResult(result, help);
    } catch (ReflectiveOperationException e) {
      return errorResult("Could not get help for CLI command " + requestedCommand + ": " + e.getMessage());
    }
  }
}
