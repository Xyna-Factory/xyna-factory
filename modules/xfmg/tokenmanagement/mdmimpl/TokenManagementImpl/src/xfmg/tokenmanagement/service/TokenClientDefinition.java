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
package xfmg.tokenmanagement.service;

public final class TokenClientDefinition {

  private final String clientId;
  private final String displayName;
  private final String description;
  private final String detailsSchema;
  private final String editorHints;

  public TokenClientDefinition(String clientId, String displayName, String description, String detailsSchema,
      String editorHints) {
    this.clientId = clientId;
    this.displayName = displayName;
    this.description = description;
    this.detailsSchema = detailsSchema;
    this.editorHints = editorHints;
  }

  public String getClientId() {
    return clientId;
  }

  public String getDisplayName() {
    return displayName;
  }

  public String getDescription() {
    return description;
  }

  public String getDetailsSchema() {
    return detailsSchema;
  }

  public String getEditorHints() {
    return editorHints;
  }
}
