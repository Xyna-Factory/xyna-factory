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
package xmcp.cli.mcp.impl;

import java.util.List;

import xint.mcp.schema.Prompt;
import xint.mcp.schema.Resource;
import xint.mcp.schema.Tool;
import xmcp.cli.mcp.XfcliMcpPrimitives;
import xmcp.cli.mcp.XfcliMcpPrimitivesInstanceOperation;
import xmcp.cli.mcp.XfcliMcpPrimitivesSuperProxy;
import xmcp.cli.mcp.impl.tools.ExecuteCliCommandTool;
import xmcp.cli.mcp.impl.tools.HelpCliCommandTool;
import xmcp.cli.mcp.impl.tools.ListCliCommandsTool;

public class XfcliMcpPrimitivesInstanceOperationImpl extends XfcliMcpPrimitivesSuperProxy
    implements XfcliMcpPrimitivesInstanceOperation {

  private static final long serialVersionUID = 1L;

  public XfcliMcpPrimitivesInstanceOperationImpl(XfcliMcpPrimitives instanceVar) {
    super(instanceVar);
  }

  public List<? extends Prompt> getPrompts() {
    return List.of();
  }

  public List<? extends Resource> getResources() {
    return List.of();
  }

  public List<? extends Tool> getTools() {
    return List.of(new ListCliCommandsTool(), new HelpCliCommandTool(), new ExecuteCliCommandTool());
  }
}
