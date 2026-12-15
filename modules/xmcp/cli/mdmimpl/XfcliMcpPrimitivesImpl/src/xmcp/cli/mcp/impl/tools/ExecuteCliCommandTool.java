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

import java.io.ByteArrayOutputStream;
import java.io.UnsupportedEncodingException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import org.apache.commons.cli.ParseException;

import com.gip.xyna.utils.exceptions.XynaException;
import com.gip.xyna.xfmg.Constants;
import com.gip.xyna.xmcp.exceptions.XMCP_INVALID_PARAMETERNUMBER;
import com.gip.xyna.xmcp.xfcli.AXynaCommand;
import com.gip.xyna.xmcp.xfcli.AllArgs;
import com.gip.xyna.xmcp.xfcli.CLIRegistry;
import com.gip.xyna.xmcp.xfcli.CLIRegistry.CommandIdentification;
import com.gip.xyna.xmcp.xfcli.CLIRegistry.ResolveResult;
import com.gip.xyna.xmcp.xfcli.CommandLineWriter;
import com.gip.xyna.xmcp.xfcli.NullOutputStream;
import com.gip.xyna.xmcp.xfcli.XynaFactoryCLIConnection;
import xfmg.xfctrl.datamodel.json.JSONObject;
import xfmg.xfctrl.datamodel.json.JSONKeyValue;
import xfmg.xfctrl.datamodel.json.JSONValue;
import xint.mcp.schema.ToolCallResult;

public class ExecuteCliCommandTool extends XfcliMcpTool {

  private static final long serialVersionUID = 1L;

  public ExecuteCliCommandTool() {
    configure("execute", "ExecuteCliCommandTool", "Execute CLI Command",
        "Execute a Xyna Factory CLI command with argument tokens. Before executing a command, "
            + "check its help if you have not already checked its options; use documented options "
            + "needed to return the requested information.");
  }

  @Override
  public ToolCallResult call(JSONObject input) {
    JSONValue commandValue = input == null ? null : input.getMember("command");
    if (commandValue == null || !"STRING".equals(commandValue.getType())
        || commandValue.getStringOrNumberValue() == null || commandValue.getStringOrNumberValue().trim().isEmpty()) {
      return errorResult("A non-empty command name is required.");
    }

    JSONValue argsValue = input.getMember("args");
    if (argsValue == null || !"ARRAY".equals(argsValue.getType()) || argsValue.getArrayValue() == null) {
      return errorResult("CLI arguments must be provided as an array of strings.");
    }

    String requestedCommand = commandValue.getStringOrNumberValue().trim();
    List<String> args = new ArrayList<>();
    for (JSONValue argument : argsValue.getArrayValue()) {
      if (argument == null || !"STRING".equals(argument.getType()) || argument.getStringOrNumberValue() == null) {
        return errorResult("Every CLI argument must be a string.");
      }
      args.add(argument.getStringOrNumberValue());
    }
    for (int i = 0; i < args.size(); i++) {
      if (isCommandIdentificationOption(args.get(i)) && i + 1 >= args.size()) {
        return errorResult("CLI argument " + args.get(i) + " requires a value.");
      }
    }

    AllArgs allArgs = new AllArgs();
    allArgs.setCommand(requestedCommand);
    allArgs.setArgs(args);

    ByteArrayOutputStream output = new ByteArrayOutputStream();
    CommandLineWriter commandLineWriter = new CommandLineWriter(output);
    try {
      Collection<CommandIdentification> identifications =
          XynaFactoryCLIConnection.buildCommandIdentification(allArgs);
      ResolveResult resolution = CLIRegistry.getInstance()
          .resolveCommand(allArgs.getLowerCaseCommand(), identifications, commandLineWriter);
      if (!resolution.hasResolved()) {
        if (resolution.isAmbiguous()) {
          String message = output.toString(Constants.DEFAULT_ENCODING);
          return errorResult(message.isEmpty() ? "Could not resolve CLI command: " + requestedCommand : message);
        }
        return errorResult("Unknown CLI command: " + requestedCommand);
      }

      AXynaCommand command = resolution.getCommand().getConstructor().newInstance();
      command.parse(allArgs);
      command.execute(command.isQuietSet() ? new NullOutputStream() : commandLineWriter);

      String commandOutput = output.toString(Constants.DEFAULT_ENCODING);
      JSONObject result = new JSONObject.Builder()
          .members(List.of(
              new JSONKeyValue.Builder().key("command").value(stringValue(command.getCommandName())).instance(),
              new JSONKeyValue.Builder().key("output").value(stringValue(commandOutput)).instance()))
          .instance();
      return successResult(result, commandOutput);
    } catch (XMCP_INVALID_PARAMETERNUMBER e) {
      return errorResult("Invalid arguments for CLI command " + requestedCommand + ": " + errorMessage(e));
    } catch (ParseException e) {
      return errorResult("Invalid arguments for CLI command " + requestedCommand + ": " + errorMessage(e));
    } catch (XynaException e) {
      return errorResult("Could not execute CLI command " + requestedCommand + ": " + errorMessage(e));
    } catch (ReflectiveOperationException e) {
      return errorResult("Could not resolve CLI command " + requestedCommand + ": " + errorMessage(e));
    } catch (UnsupportedEncodingException e) {
      return errorResult("Could not decode output for CLI command " + requestedCommand + ": " + errorMessage(e));
    } catch (RuntimeException e) {
      return errorResult("Could not execute CLI command " + requestedCommand + ": " + errorMessage(e));
    }
  }

  private boolean isCommandIdentificationOption(String argument) {
    return ("-" + AXynaCommand.CLI_APPLICATION_OPTION_STRING).equals(argument)
        || ("-" + AXynaCommand.CLI_VERSION_OPTION_STRING).equals(argument)
        || ("-" + AXynaCommand.CLI_CLASSLOADER_ID_OPTION_STRING).equals(argument)
        || ("-" + AXynaCommand.CLI_CLASSLOADER_NAME_OPTION_STRING).equals(argument)
        || ("-" + AXynaCommand.CLI_WORKSPACE_OPTION_STRING).equals(argument);
  }

  private String errorMessage(Exception exception) {
    return exception.getMessage() == null ? exception.getClass().getSimpleName() : exception.getMessage();
  }
}
