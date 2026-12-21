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

import com.fasterxml.jackson.databind.JsonNode;


import com.gip.xyna.xact.filter.methods.McpInitialize;
import com.gip.xyna.xact.filter.methods.McpPromptsList;
import com.gip.xyna.xact.filter.methods.McpMethodHandler;
import com.gip.xyna.xact.filter.methods.McpMethodHandler.Era;
import com.gip.xyna.xact.filter.methods.McpMethodHandler.McpRequestData;
import com.gip.xyna.xact.filter.methods.McpNotificationsInitialized;
import com.gip.xyna.xact.filter.methods.McpPing;
import com.gip.xyna.xact.filter.methods.McpPromptsGet;
import com.gip.xyna.xact.filter.methods.McpResourcesList;
import com.gip.xyna.xact.filter.methods.McpResourcesRead;
import com.gip.xyna.xact.filter.methods.McpServerDiscover;
import com.gip.xyna.xact.filter.methods.McpToolsCall;
import com.gip.xyna.xact.filter.methods.McpToolsList;
import com.gip.xyna.xact.trigger.HTTPTriggerConnection;
import com.gip.xyna.xact.trigger.HTTPTriggerConnection.Method;
import com.gip.xyna.xact.trigger.FilterInformation.FilterInstanceInformation;
import com.gip.xyna.xact.trigger.SocketNotAvailableException;
import com.gip.xyna.xdev.xfractmod.xmdm.ConnectionFilter;
import com.gip.xyna.xdev.xfractmod.xmdm.ConnectionFilterInstance;
import com.gip.xyna.xdev.xfractmod.xmdm.FilterConfigurationParameter;
import com.gip.xyna.xdev.xfractmod.xmdm.GeneralXynaObject;
import com.gip.xyna.xfmg.xfctrl.classloading.ClassLoaderBase;
import com.gip.xyna.xfmg.xfctrl.revisionmgmt.Application;
import com.gip.xyna.xfmg.xfctrl.revisionmgmt.RevisionManagement;
import com.gip.xyna.xfmg.xfctrl.revisionmgmt.RuntimeContext;
import com.gip.xyna.xfmg.xfctrl.revisionmgmt.Workspace;
import com.gip.xyna.xprc.xfractwfe.base.DeploymentHandling;
import com.gip.xyna.xprc.xfractwfe.base.RevisionChangeUnDeploymentHandler;
import base.Text;
import xact.templates.Document;
import xfmg.tokenmanagement.TokenClientDefinition;
import xfmg.tokenmanagement.TokenClientRegistrationResult;
import xfmg.tokenmanagement.TokenManagementService;
import xfmg.tokenmanagement.TokenResolution;
import xfmg.xfctrl.datamodel.json.JSONObject;
import xfmg.xfctrl.datamodel.json.JSONValue;

import com.gip.xyna.CentralFactoryLogging;
import com.gip.xyna.XynaFactory;
import com.gip.xyna.utils.exceptions.XynaException;
import com.gip.xyna.utils.misc.JsonBuilder;
import com.gip.xyna.utils.misc.StringParameter;
import com.gip.xyna.utils.misc.StringParameter.StringParameterParsingException;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.Charset;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;

import org.apache.log4j.Logger;
import com.gip.xyna.xdev.xfractmod.xmdm.EventListener;



public class McpServerFilter extends ConnectionFilter<HTTPTriggerConnection> {

  private static final long serialVersionUID = 1L;

  private static Logger logger = CentralFactoryLogging.getLogger(McpServerFilter.class);

  public static final List<String> SUPPORTED_VERSIONS = List.of("2026-07-28", "2025-11-25");


  private static final McpServerDiscover MRTHOD_SERVER_DISCOVER = new McpServerDiscover();
  private static final McpInitialize METHOD_INITIALIZE = new McpInitialize();
  private static final McpNotificationsInitialized METHOD_NOTIFICATIONS_INITIALIZED = new McpNotificationsInitialized();
  private static final McpPing METHOD_PING = new McpPing();
  private static final McpToolsList METHOD_TOOLS_LIST = new McpToolsList();
  private static final McpToolsCall METHOD_TOOLS_CALL = new McpToolsCall();
  private static final McpResourcesList METHOD_RESOURCES_LIST = new McpResourcesList();
  private static final McpResourcesRead METHOD_RESOURCES_READ = new McpResourcesRead();
  private static final McpPromptsList METHOD_PROMPTS_LIST = new McpPromptsList();
  private static final McpPromptsGet METHOD_PROMPTS_GET = new McpPromptsGet();


  private static final RequestValidation REQUEST_VALIDATION = new RequestValidation();

  private static final Map<String, McpLegacySession> legacySessions = new ConcurrentHashMap<>();
  private static final Map<Integer, McpPrimitivesData> infoPerTrigger = new ConcurrentHashMap<>();
  private static final Map<String, String> registeredDefinitionsByClientId = new ConcurrentHashMap<>();
  private boolean instanceRevisionSet;
  private EventListener<?, ?> pendingDeployment;
  private McpServerConfigurationParameter deployedConfiguration;


  /**
   * Called to create a configuration template to parse configuration and show configuration options.
   * @return McpServerConfigurationParameter template
   */
  @Override
  public FilterConfigurationParameter createFilterConfigurationTemplate() {
    return pendingDeployment == null ? new McpServerConfigurationParameter()
        : new McpServerConfigurationParameter(this::completeDeployment);
  }


  @Override
  public void setRevision(long revision) {
    super.setRevision(revision);
    instanceRevisionSet = true;
  }


  /**
   * Analyzes TriggerConnection and creates XynaOrder if it accepts the connection.
   * This method returns a FilterResponse object, which includes the XynaOrder if the filter is responsible for the request.
   * # If this filter is not responsible the returned object must be: FilterResponse.notResponsible()
   * # If this filter is responsible the returned object must be: FilterResponse.responsible(XynaOrder order)
   * # If this filter is responsible but the request is handled without creating a XynaOrder the 
   *   returned object must be: FilterResponse.responsibleWithoutXynaorder()
   * # If this filter is responsible but the request should be handled by an older version of the filter in another application version, the returned
   *    object must be: FilterResponse.responsibleButTooNew().
   * @param tc
   * @return FilterResponse object
   * @throws XynaException caused by errors reading data from triggerconnection or having an internal error.
   *         Results in onError() being called by Xyna Processing.
   */
  @Override
  public FilterResponse createXynaOrder(HTTPTriggerConnection tc, FilterConfigurationParameter baseConfig) throws XynaException {
    McpServerConfigurationParameter config = (McpServerConfigurationParameter) baseConfig;
    try {
      tc.readHeader();
    } catch (Exception e) {
      return FilterResponse.notResponsible();
    }

    String url = tc.getUri();

    if (!url.endsWith(config.getEndpoint())) {
      if (logger.isDebugEnabled()) {
        logger.debug(String.format("This MCP Filter is not responsible for %s. Endpoint: %s", url, config.getEndpoint()));
      }
      return FilterResponse.notResponsible();
    }

    try {
      tc.readPayload();
    } catch (Exception e) {
      ErrorMessages.sendInternalError(tc, null, "reading request payload");
      FilterResponse.responsibleWithoutXynaorder();
    }

    String authorization = tc.getHeader().getProperty(HTTPTriggerConnection.PROP_KEY_AUTHORIZATION);
    McpTokenAuthentication.Result auth = McpTokenAuthentication.authenticate(config.isTokenRequired(), authorization, bearer -> {
      ensureTokenClientRegistration(config, tc.getTrigger().hashCode(), getRevision(), false);
      return TokenManagementService.resolveToken(new Text(config.getTokenClientId()), new Text(bearer));
    });
    if (auth.status() == McpTokenAuthentication.Status.UNAUTHORIZED) {
      return rejectCredentials(tc);
    }
    if (auth.status() == McpTokenAuthentication.Status.UNAVAILABLE) {
      return rejectUnavailable(tc);
    }
    if (auth.status() == McpTokenAuthentication.Status.ANONYMOUS) {
      try {
        ensureTokenClientRegistration(config, tc.getTrigger().hashCode(), getRevision(), false);
      } catch (XynaException e) {
        logger.warn("MCP token client registration unavailable; continuing in legacy tokenless mode", e);
      }
    }

    TokenResolution token = auth.token();
    String payload = tc.getPayload();
    String tokenId = token == null ? null : token.getTokenId();
    String sessionId = tc.getHeader().getProperty(McpMethodHandler.SESSIONID_HEADER.toLowerCase(Locale.ROOT));
    McpLegacySession session = sessionId == null ? null : legacySessions.get(sessionId);
    if (session != null && !session.isOwnedBy(tokenId)) {
      return rejectPolicy(tc, "session ownership mismatch");
    }

    boolean transportAction = tc.getMethodEnum() == Method.DELETE || tc.getMethodEnum() == Method.GET;
    JsonNode request = null;
    if (!transportAction || (token != null && payload != null && !payload.isBlank())) {
      try {
        request = McpRequestPolicy.parseRequest(payload);
      } catch (IOException e) {
        ErrorMessages.sendBadRequestResponse(tc, null, ErrorMessages.ErrorCodes.JSON_RPC_PARSE_ERROR, "Invalid Json");
        return FilterResponse.responsibleWithoutXynaorder();
      }
    }
    if (!transportAction && (!request.path("method").isTextual() || request.get("method").textValue().isBlank())) {
      ErrorMessages.sendBadRequestResponse(tc, null, ErrorMessages.ErrorCodes.JSON_RPC_INVALID_REQUEST, "Invalid method");
      return FilterResponse.responsibleWithoutXynaorder();
    }
    if (token != null) {
      try {
        McpRequestPolicy policy = McpRequestPolicy.parse(token.getDetailsJson());
        if (request != null && !policy.allows(request)) {
          return rejectPolicy(tc, "no matching rule");
        }
      } catch (IOException e) {
        return rejectPolicy(tc, "invalid or unsupported policy");
      }
    }
    if (transportAction) {
      if (tc.getMethodEnum() == Method.DELETE) {
        deleteSession(tc, sessionId, session);
      } else {
        sendNoAsync(tc);
      }
      return FilterResponse.responsibleWithoutXynaorder();
    }

    JSONObject obj;
    try {
      obj = JSONObject.fromJson(new Document.Builder().text(token == null ? payload : request.toString()).instance());
    } catch (Exception e) {
      ErrorMessages.sendBadRequestResponse(tc, null, ErrorMessages.ErrorCodes.JSON_RPC_PARSE_ERROR, "Invalid Json");
      return FilterResponse.responsibleWithoutXynaorder();
    }

    try {
      processRequest(tc, obj, sessionId == null ? null : Optional.ofNullable(session), tokenId);
    } catch (Exception e) {
      ErrorMessages.sendInternalError(tc, obj.getMember("id"), "processing request");
      logger.warn("Uncaught exception processing MCP request", e);
    }
    return FilterResponse.responsibleWithoutXynaorder();
  }

  private FilterResponse rejectCredentials(HTTPTriggerConnection tc) {
    logger.debug("MCP authentication failed: missing or invalid credentials");
    Properties headers = new Properties();
    headers.setProperty("WWW-Authenticate", "Bearer");
    send(tc, HTTPTriggerConnection.HTTP_UNAUTHORIZED, McpMethodHandler.MIME_JSON, headers, "");
    return FilterResponse.responsibleWithoutXynaorder();
  }

  private FilterResponse rejectPolicy(HTTPTriggerConnection tc, String reason) {
    logger.debug("MCP authorization denied: " + reason);
    send(tc, HTTPTriggerConnection.HTTP_FORBIDDEN, McpMethodHandler.MIME_JSON, new Properties(), "");
    return FilterResponse.responsibleWithoutXynaorder();
  }

  private FilterResponse rejectUnavailable(HTTPTriggerConnection tc) {
    logger.warn("MCP authentication unavailable: TokenManagement did not resolve the token");
    send(tc, "503 Service Unavailable", McpMethodHandler.MIME_JSON, new Properties(), "");
    return FilterResponse.responsibleWithoutXynaorder();
  }


  private void sendNoAsync(HTTPTriggerConnection tc) {
    Properties properties = new Properties();
    properties.setProperty("Allow", "POST");
    send(tc, "405 Method Not Allowed", McpMethodHandler.MIME_JSON, properties, "");
  }


  private void deleteSession(HTTPTriggerConnection tc, String sessionId, McpLegacySession session) {
    if (session != null && legacySessions.remove(sessionId, session)) {
      try {
        tc.sendResponse("");
      } catch (SocketNotAvailableException e) {
        if (logger.isWarnEnabled()) {
          logger.warn("Could not send deleteSession response to client. SessionId: " + sessionId, e);
        }
      }
    } else {
      ErrorMessages.sendUnknownSessionIdResponse(tc);
    }
  }


  private void processRequest(HTTPTriggerConnection tc, JSONObject obj, Optional<McpLegacySession> sessionOpt, String tokenId) {
    Era era = Era.determineEra(obj);
    if (!REQUEST_VALIDATION.validateRequest(tc, obj, sessionOpt, era)) {
      return;
    }
    String method = obj.getMember("method").getStringOrNumberValue();
    McpLegacySession session = sessionOpt == null ? null : sessionOpt.orElse(null);

    infoPerTrigger.computeIfAbsent(tc.getTrigger().hashCode(), (x) -> new McpPrimitivesData(getRevision()));
    McpPrimitivesData primitivesData = infoPerTrigger.get(tc.getTrigger().hashCode());

    if (logger.isDebugEnabled()) {
      logger.debug(String.format("processing [%s] request %s", era, method));
    }

    McpRequestData data = new McpRequestData(tc, obj, legacySessions, session, primitivesData, era, tokenId);
    switch (method) {
      case "initialize" :
        METHOD_INITIALIZE.process(data);
        break;
      case "notifications/initialized" :
        METHOD_NOTIFICATIONS_INITIALIZED.process(data);
        break;
      case "ping" :
        METHOD_PING.process(data);
        break;
      case "tools/list" :
        METHOD_TOOLS_LIST.process(data);
        break;
      case "tools/call" :
        METHOD_TOOLS_CALL.process(data);
        break;
      case "resources/list" :
        METHOD_RESOURCES_LIST.process(data);
        break;
      case "resources/read" :
        METHOD_RESOURCES_READ.process(data);
        break;
      case "prompts/list" :
        METHOD_PROMPTS_LIST.process(data);
        break;
      case "prompts/get" :
        METHOD_PROMPTS_GET.process(data);
        break;
      case "server/discover" :
        MRTHOD_SERVER_DISCOVER.process(data);
        break;
      default :
        ErrorMessages.sendMethodNotFoundResponse(tc, obj.getMember("id"), method);
        break;
    }
  }


  private void ensureTokenClientRegistration(McpServerConfigurationParameter config, int triggerHash, long revision, boolean force)
      throws XynaException {
    synchronized (registeredDefinitionsByClientId) {
      McpPrimitivesData primitivesData =
          infoPerTrigger.computeIfAbsent(triggerHash, x -> new McpPrimitivesData(revision));
      TokenClientDefinition definition = McpTokenClientDefinition.build(config.getTokenClientId(), primitivesData);
      String definitionContent = definition.toXml("", false);
      String clientId = config.getTokenClientId();
      if (!force && definitionContent.equals(registeredDefinitionsByClientId.get(clientId))) {
        return;
      }

      TokenClientRegistrationResult response = TokenManagementService.registerOrUpdateTokenClient(definition);

      if (response == null || !"REGISTERED".equals(response.getStatus())) {
        throw new XynaException("TokenManagement did not register the MCP token client");
      }

      registeredDefinitionsByClientId.put(clientId, definitionContent);
    }
  }


  private void unregisterTokenClient(McpServerConfigurationParameter config) {
    try {
      TokenClientRegistrationResult response = TokenManagementService.unregisterTokenClient(new Text(config.getTokenClientId()));
      if (response == null || !"UNREGISTERED".equals(response.getStatus())) {
        throw new XynaException("TokenManagement did not unregister the MCP token client");
      }
    } catch (XynaException e) {
      logger.warn("Could not unregister MCP token client " + config.getTokenClientId(), e);
    } finally {
      registeredDefinitionsByClientId.remove(config.getTokenClientId());
    }
  }


  /**
   * Called when above XynaOrder returns successfully.
   * @param response by XynaOrder returned GeneralXynaObject
   * @param tc corresponding triggerconnection
   */
  @Override
  public void onResponse(GeneralXynaObject response, HTTPTriggerConnection tc) {
  }


  /**
   * Called when above XynaOrder returns with error or if an XynaException occurs in generateXynaOrder().
   * @param e
   * @param tc corresponding triggerconnection
   */
  public void onError(XynaException[] e, HTTPTriggerConnection tc) {
  }


  /**
   * @return description of this filter
   */
  public String getClassDescription() {
    return "Model Context Protocol Server Filter";
  }


  /**
   * Called once for each filter instance when it is deployed and again on each classloader change (e.g. when changing corresponding implementation jars).
   * @param triggerInstance trigger instance this filter instance is registered to
   */
  @SuppressWarnings("rawtypes")
  @Override
  public void onDeployment(EventListener triggerInstance) {
    super.onDeployment(triggerInstance);

    ClassLoaderBase loader = (ClassLoaderBase) getClass().getClassLoader();
    if (loader.getParentRevision() != null) {
      return;
    }

    // Normal deployment sets the revision and then parses configuration on this object.
    // Classloader reload calls the hook on a fresh object and leaves existing instances attached.
    if (instanceRevisionSet) {
      pendingDeployment = triggerInstance;
    } else {
      registerReloadedInstances(triggerInstance, loader.getRevision());
      addRevisionHandlers();
    }
  }


  private void completeDeployment(McpServerConfigurationParameter config) {
    EventListener<?, ?> trigger = pendingDeployment;
    if (trigger != null) {
      pendingDeployment = null;
      registerOnDeployment(config, trigger.hashCode(), getRevision());
      deployedConfiguration = config;
      addRevisionHandlers();
    }
  }


  private void registerReloadedInstances(EventListener<?, ?> trigger, long filterRevision) {
    for (ConnectionFilterInstance<?> instance : trigger.getAllFilters()) {
      Class<?> filterClass = instance.getCF().getClass();
      if (!getClass().getName().equals(filterClass.getName())
          || ((ClassLoaderBase) filterClass.getClassLoader()).getRevision() != filterRevision) {
        continue;
      }

      try {
        FilterInstanceInformation stored = XynaFactory.getInstance().getActivation().getActivationTrigger()
            .getFilterInstanceInformation(instance.getInstanceName(), instance.getRevision());
        if (stored == null) {
          throw new IllegalStateException("No stored configuration for MCP filter " + instance.getInstanceName());
        }
        McpServerConfigurationParameter template = new McpServerConfigurationParameter();
        McpServerConfigurationParameter config =
            template.build(StringParameter.parse(stored.getConfiguration()).with(template.getAllStringParameters()));
        registerOnDeployment(config, trigger.hashCode(), instance.getRevision());
      } catch (StringParameterParsingException | XynaException e) {
        throw new IllegalStateException("Could not load configuration for MCP filter " + instance.getInstanceName(), e);
      }
    }
  }


  private void registerOnDeployment(McpServerConfigurationParameter config, int triggerHash, long revision) {
    try {
      ensureTokenClientRegistration(config, triggerHash, revision, true);
    } catch (XynaException e) {
      registeredDefinitionsByClientId.remove(config.getTokenClientId());
      if (config.isTokenRequired()) {
        throw new IllegalStateException("MCP token client registration failed", e);
      }
      logger.warn("MCP token client registration failed; legacy tokenless mode remains available", e);
    }
  }


  private void addRevisionHandlers() {
    XynaFactory.getInstance().getProcessing().getWorkflowEngine().getDeploymentHandling()
        .addDeploymentHandler(DeploymentHandling.PRIORITY_REMOTESERIALIZATION,
                              new RevisionChangeUnDeploymentHandler(McpServerFilter::invalidateRevisions));

    XynaFactory.getInstance().getProcessing().getWorkflowEngine().getDeploymentHandling()
        .addUndeploymentHandler(DeploymentHandling.PRIORITY_REMOTESERIALIZATION,
                                new RevisionChangeUnDeploymentHandler(McpServerFilter::invalidateRevisions));

  }


  /**
   * Called once for each filter instance when it is undeployed and again on each classloader change (e.g. when changing corresponding implementation jars).
   * @param triggerInstance trigger instance this filter instance is registered to
   */
  @SuppressWarnings("rawtypes")
  @Override
  public void onUndeployment(EventListener triggerInstance) {
    super.onUndeployment(triggerInstance);

    pendingDeployment = null;
    if (deployedConfiguration != null) {
      unregisterTokenClient(deployedConfiguration);
    }

    XynaFactory.getInstance().getProcessing().getWorkflowEngine().getDeploymentHandling()
        .removeDeploymentHandler(new RevisionChangeUnDeploymentHandler(McpServerFilter::invalidateRevisions));

    XynaFactory.getInstance().getProcessing().getWorkflowEngine().getDeploymentHandling()
        .removeUndeploymentHandler(new RevisionChangeUnDeploymentHandler(McpServerFilter::invalidateRevisions));

  }


  public static boolean send(HTTPTriggerConnection tc, String status, String mime, Properties responseHeader, String body) {
    try {
      byte[] msgBytes = body.getBytes(Charset.forName("UTF8"));
      send(tc, status, mime, responseHeader, msgBytes, Long.valueOf(msgBytes.length));
    } catch (Exception e) {
      return false;
    }
    return true;
  }


  public static boolean send(HTTPTriggerConnection tc, String status, String mime, Properties responseHeader, byte[] msgBytes, long size) {
    try {
      tc.sendResponse(status, mime, responseHeader, new ByteArrayInputStream(msgBytes), size);
    } catch (Exception e) {
      return false;
    }
    return true;
  }


  private static void invalidateRevisions(Collection<Long> revisions) {
    if (logger.isDebugEnabled()) {
      logger.debug("Invalidating " + revisions);
    }
    infoPerTrigger.clear();
  }


  public static void addIdToBuilder(JsonBuilder jb, JSONValue idValue, String name) {
    if (idValue == null) {
      return;
    }
    if ("NUMBER".equals(idValue.getType())) {
      String idAsString = idValue.getStringOrNumberValue();
      if (idAsString.contains(".")) {
        jb.addNumberAttribute(name, Double.valueOf(idAsString));
      } else {
        jb.addNumberAttribute(name, Long.valueOf(idAsString));
      }
    } else {
      jb.addStringAttribute(name, idValue.getStringOrNumberValue());
    }
  }


  public static void addIdToBuilder(JsonBuilder jb, JSONValue idValue) {
    addIdToBuilder(jb, idValue, "id");
  }


  public static JSONValue getNestedValue(JSONObject obj, String... path) {
    JSONValue result = null;
    for (String p : path) {
      if (obj == null) {
        return null;
      }
      result = obj.getMember(p);
      if (result == null) {
        return null;
      }
      obj = result.getObjectValue();
    }
    return result;
  }


  public static String getRtcVersion(ClassLoader cb) {
    String result = "unknown";

    ClassLoaderBase clb = (ClassLoaderBase) cb;
    Long rev = clb.getRevision();
    RevisionManagement rm = XynaFactory.getInstance().getFactoryManagement().getXynaFactoryControl().getRevisionManagement();
    try {
      RuntimeContext rc = rm.getRuntimeContext(rev);
      if (rc instanceof Workspace) {
        result = "workingset";
      } else if (rc instanceof Application) {
        result = ((Application) rc).getVersionName();
      }
    } catch (Exception e) {
      if (logger.isWarnEnabled()) {
        logger.warn("Could not determine RuntimeContext.", e);
      }
    }

    return result;
  }
}
