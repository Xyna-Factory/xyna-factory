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

import java.io.OutputStream;
import java.util.List;

import com.gip.xyna.utils.exceptions.XynaException;
import com.gip.xyna.xmcp.xfcli.XynaCommandImplementation;

import xfmg.tokenmanagement.TokenManagementServiceRuntime;
import xfmg.tokenmanagement.cli.generated.Listtokenclients;
import xfmg.tokenmanagement.service.TokenClientDefinition;

public final class ListtokenclientsImpl extends XynaCommandImplementation<Listtokenclients> {

  private final TokenPermissionPolicyBuilder policyBuilder = new TokenPermissionPolicyBuilder();

  @Override
  public void execute(OutputStream statusOutputStream, Listtokenclients payload) throws XynaException {
    List<TokenClientDefinition> clients = TokenManagementServiceRuntime.getService().listRegisteredClients();
    if (clients.isEmpty()) {
      TokenManagementCliSupport.write(statusOutputStream, "No token clients are currently registered.\n");
      return;
    }

    StringBuilder output = new StringBuilder();
    for (TokenClientDefinition client : clients) {
      output.append("Client ID: \"").append(TokenManagementCliSupport.oneLine(client.getClientId())).append("\"").append('\n')
          .append("Name: ").append(TokenManagementCliSupport.oneLine(client.getDisplayName())).append('\n')
          .append("Description: ").append(TokenManagementCliSupport.oneLine(client.getDescription())).append('\n')
          .append("Permission entries:\n");
      try {
        for (String entry : policyBuilder.describeAvailableEntries(client)) {
          output.append("  ").append(entry).append('\n');
        }
      } catch (IllegalArgumentException e) {
        output.append("  Permission entries unavailable: ").append(e.getMessage()).append('\n');
      }
      output.append("Details schema: ").append(TokenManagementCliSupport.oneLine(client.getDetailsSchema())).append('\n')
          .append("Editor hints: ").append(TokenManagementCliSupport.oneLine(client.getEditorHints())).append("\n\n");
    }
    TokenManagementCliSupport.write(statusOutputStream, output.toString());
  }
}
