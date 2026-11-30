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

import com.gip.xyna.utils.exceptions.XynaException;
import com.gip.xyna.xmcp.xfcli.XynaCommandImplementation;

import xfmg.tokenmanagement.TokenManagementServiceRuntime;
import xfmg.tokenmanagement.cli.generated.Createtoken;
import xfmg.tokenmanagement.impl.TokenManagementServiceServiceOperationImpl;
import xfmg.tokenmanagement.service.IssuedToken;
import xfmg.tokenmanagement.service.TokenClientDefinition;

public final class CreatetokenImpl extends XynaCommandImplementation<Createtoken> {

  private final TokenPermissionPolicyBuilder policyBuilder = new TokenPermissionPolicyBuilder();

  @Override
  public void execute(OutputStream statusOutputStream, Createtoken payload) throws XynaException {
    boolean hasPermissions = payload.getPermissions() != null && payload.getPermissions().length > 0;
    boolean hasDetailsJson = payload.getDetailsJson() != null && !payload.getDetailsJson().trim().isEmpty();
    if (hasPermissions == hasDetailsJson) {
      throw new IllegalArgumentException("Specify exactly one of -permissions or -detailsJson.");
    }

    String detailsJson;
    if (hasPermissions) {
      TokenClientDefinition definition =
          TokenManagementServiceRuntime.getService().getRegisteredClient(payload.getClientid());
      detailsJson = policyBuilder.build(definition, payload.getPermissions());
    } else {
      detailsJson = policyBuilder.validateRawDetailsJson(payload.getDetailsJson());
    }

    IssuedToken token = TokenManagementServiceRuntime.getService().createToken(payload.getClientid(), detailsJson,
        payload.getExpiresAtUtc(), TokenManagementServiceServiceOperationImpl.createCliIssuerContext());
    TokenManagementCliSupport.write(statusOutputStream,
        "Token created.\nToken ID: " + token.tokenId() + "\nExpires at UTC: " + token.expiresAtUtc()
            + "\nRaw token (shown once): " + token.rawToken() + "\n");
  }
}
