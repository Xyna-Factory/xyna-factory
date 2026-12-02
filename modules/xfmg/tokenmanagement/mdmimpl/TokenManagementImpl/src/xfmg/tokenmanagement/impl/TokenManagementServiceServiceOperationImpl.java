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
package xfmg.tokenmanagement.impl;

import java.util.ArrayList;
import java.util.List;

import base.Text;
import com.gip.xyna.XynaFactory;
import com.gip.xyna.utils.exceptions.XynaException;
import com.gip.xyna.xprc.XynaOrderServerExtension;
import com.gip.xyna.xdev.xfractmod.xmdm.XynaObject.BehaviorAfterOnUnDeploymentTimeout;
import com.gip.xyna.xdev.xfractmod.xmdm.XynaObject.ExtendedDeploymentTask;


import xfmg.tokenmanagement.exceptions.TokenManagementError;
import xfmg.tokenmanagement.IssuedToken;
import xfmg.tokenmanagement.TokenClientDefinition;
import xfmg.tokenmanagement.TokenClientRegistrationResult;
import xfmg.tokenmanagement.TokenInfo;
import xfmg.tokenmanagement.TokenManagementServiceRuntime;
import xfmg.tokenmanagement.TokenManagementServiceServiceOperation;
import xfmg.tokenmanagement.TokenResolution;
import xfmg.tokenmanagement.TokenRevocationResult;
import xfmg.tokenmanagement.cli.generated.OverallInformationProvider;
import xfmg.tokenmanagement.service.TokenIssuerContext;
import xfmg.tokenmanagement.service.TokenManagementException;
import xfmg.tokenmanagement.service.TokenManagementException.Code;

public class TokenManagementServiceServiceOperationImpl
    implements ExtendedDeploymentTask, TokenManagementServiceServiceOperation {

  @Override
  public void onDeployment() throws XynaException {
    TokenManagementServiceRuntime.start();
    OverallInformationProvider.onDeployment();
  }

  @Override
  public void onUndeployment() throws XynaException {
    OverallInformationProvider.onUndeployment();
    TokenManagementServiceRuntime.stop();
  }

  @Override
  public Long getOnUnDeploymentTimeout() {
    return null;
  }

  @Override
  public BehaviorAfterOnUnDeploymentTimeout getBehaviorAfterOnUnDeploymentTimeout() {
    return null;
  }

  @Override
  public TokenResolution resolveToken(Text clientId, Text rawToken) throws TokenManagementError {
    return translate(() -> {
      xfmg.tokenmanagement.service.TokenResolution resolution =
          TokenManagementServiceRuntime.getService().resolveToken(textValue(clientId), textValue(rawToken));
      return new TokenResolution(resolution.status().name(), resolution.tokenId(),
          resolution.expiresAtUtc(), resolution.detailsJson());
    });
  }

  @Override
  public IssuedToken createToken(XynaOrderServerExtension correlatedXynaOrder, Text clientId, Text detailsJson,
      Text expiresAtUtc, Text ownerName, Text purpose) throws TokenManagementError {
    return translate(() -> {
      xfmg.tokenmanagement.service.IssuedToken token = TokenManagementServiceRuntime.getService()
          .createToken(textValue(clientId), textValue(detailsJson), textValue(expiresAtUtc),
              textValue(ownerName), textValue(purpose), getIssuerContext(correlatedXynaOrder));
      return new IssuedToken(token.tokenId(), token.rawToken(), token.expiresAtUtc());
    });
  }

  @Override
  public TokenInfo getTokenInfo(Text tokenId) throws TokenManagementError {
    return translate(() -> {
      xfmg.tokenmanagement.service.TokenInfo info =
          TokenManagementServiceRuntime.getService().getTokenInfo(textValue(tokenId));
      return new TokenInfo(info.tokenId(), info.clientId(), info.expiresAtUtc(), info.issuedAtUtc(),
          info.ownerName(), info.purpose(), info.issuerType(), info.active());
    });
  }

  @Override
  public TokenRevocationResult revokeToken(Text tokenId) throws TokenManagementError {
    return translate(() -> {
      xfmg.tokenmanagement.service.TokenRevocationResult result =
          TokenManagementServiceRuntime.getService().revokeToken(textValue(tokenId));
      return new TokenRevocationResult(result.getTokenId(), result.getStatus().name());
    });
  }

  @Override
  public TokenClientRegistrationResult registerOrUpdateTokenClient(TokenClientDefinition definition)
      throws TokenManagementError {
    return translate(() -> {
      xfmg.tokenmanagement.service.TokenClientDefinition internal = definition == null ? null
          : new xfmg.tokenmanagement.service.TokenClientDefinition(definition.getClientId(),
              definition.getDisplayName(), definition.getDescription(), definition.getDetailsSchema(),
              definition.getEditorHints());
      xfmg.tokenmanagement.service.TokenClientRegistrationResult result =
          TokenManagementServiceRuntime.getService().registerOrUpdateClient(internal);
      return new TokenClientRegistrationResult(result.getClientId(), result.getStatus().name());
    });
  }

  @Override
  public TokenClientRegistrationResult unregisterTokenClient(Text clientId) throws TokenManagementError {
    return translate(() -> {
      xfmg.tokenmanagement.service.TokenClientRegistrationResult result =
          TokenManagementServiceRuntime.getService().unregisterClient(textValue(clientId));
      return new TokenClientRegistrationResult(result.getClientId(), result.getStatus().name());
    });
  }

  @Override
  public List<? extends TokenClientDefinition> listTokenClients() throws TokenManagementError {
    return translate(() -> {
      List<TokenClientDefinition> result = new ArrayList<>();
      for (xfmg.tokenmanagement.service.TokenClientDefinition definition :
          TokenManagementServiceRuntime.getService().listRegisteredClients()) {
        result.add(toXmomDefinition(definition));
      }
      return result;
    });
  }

  @Override
  public TokenClientDefinition getTokenClientDefinition(Text clientId) throws TokenManagementError {
    return translate(() ->
        toXmomDefinition(TokenManagementServiceRuntime.getService().getRegisteredClient(textValue(clientId))));
  }

  private String textValue(Text text) {
    return text == null ? null : text.getText();
  }

  private TokenClientDefinition toXmomDefinition(xfmg.tokenmanagement.service.TokenClientDefinition definition) {
    return new TokenClientDefinition(definition.getClientId(), definition.getDisplayName(),
        definition.getDescription(), definition.getDetailsSchema(), definition.getEditorHints());
  }

  private TokenIssuerContext getIssuerContext(XynaOrderServerExtension correlatedXynaOrder) {
    if (correlatedXynaOrder == null) {
      throw new TokenManagementException(Code.UNAUTHORIZED_CALLER, "Trusted caller context is unavailable.");
    }
    String sessionId = correlatedXynaOrder.getSessionId();
    if (sessionId != null) {
      String userName = XynaFactory.getInstance().getFactoryManagement().getXynaOperatorControl()
          .getSessionManagement().resolveSessionToUser(sessionId);
      if (userName == null || userName.trim().isEmpty()) {
        throw new TokenManagementException(Code.UNAUTHORIZED_CALLER, "Trusted caller identity could not be resolved.");
      }
      return TokenIssuerContext.USER;
    }
    return TokenIssuerContext.CLI;
  }

  private <T> T translate(Operation<T> operation) throws TokenManagementError {
    try {
      return operation.execute();
    } catch (TokenManagementException e) {
      throw new TokenManagementError(e.getCode().name(), e.getMessage(), e);
    }
  }

  @FunctionalInterface
  private interface Operation<T> {

    T execute();
  }
}
