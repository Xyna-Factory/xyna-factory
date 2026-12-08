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
package xfmg.tokenmanagement.validation;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import xfmg.tokenmanagement.service.TokenManagementException;
import xfmg.tokenmanagement.service.TokenManagementException.Code;

public final class ClientJsonValidator {

  private final ObjectMapper objectMapper;

  public ClientJsonValidator() {
    objectMapper = new ObjectMapper();
    objectMapper.enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
  }

  public ClientDefinitionDocuments parseClientDefinition(String detailsSchemaJson, String editorHintsJson) {
    JsonNode detailsSchema = parseObject(detailsSchemaJson, "detailsSchema");
    JsonNode editorHints = editorHintsJson == null ? null : parseObject(editorHintsJson, "editorHints");
    return new ClientDefinitionDocuments(detailsSchema, editorHints);
  }

  private JsonNode parseObject(String json, String fieldName) {
    JsonNode node = parseJson(json, fieldName);
    if (!node.isObject()) {
      throw invalidDetails(fieldName + " must contain a JSON object.");
    }
    return node;
  }

  private JsonNode parseJson(String json, String fieldName) {
    if (json == null || json.trim().isEmpty()) {
      throw invalidDetails(fieldName + " must contain JSON.");
    }
    try {
      JsonNode node = objectMapper.readTree(json);
      if (node == null) {
        throw invalidDetails(fieldName + " must contain JSON.");
      }
      return node;
    } catch (JsonProcessingException e) {
      throw new TokenManagementException(Code.INVALID_DETAILS, fieldName + " is not valid JSON.", e);
    }
  }

  private TokenManagementException invalidDetails(String message) {
    return new TokenManagementException(Code.INVALID_DETAILS, message);
  }

  public final class ClientDefinitionDocuments {

    private final JsonNode detailsSchema;
    private final JsonNode editorHints;

    private ClientDefinitionDocuments(JsonNode detailsSchema, JsonNode editorHints) {
      this.detailsSchema = detailsSchema;
      this.editorHints = editorHints;
    }

    public void validateDetailsJson(String detailsJson) {
      parseJson(detailsJson, "detailsJson");
    }

    public boolean sameDocuments(ClientDefinitionDocuments other) {
      return detailsSchema.equals(other.detailsSchema)
          && (editorHints == null ? other.editorHints == null : editorHints.equals(other.editorHints));
    }
  }
}
