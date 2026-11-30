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

import xfmg.tokenmanagement.service.TokenManagementException.Code;

public final class TokenIssuerContext {

  public enum Type {
    CLI,
    USER,
    COMPONENT
  }

  private final String name;
  private final Type type;

  /**
   * Create from trusted server-side invocation context only, never from workflow input fields.
   */
  public TokenIssuerContext(String name, Type type) {
    if (name == null || name.trim().isEmpty() || name.length() > 255 || type == null) {
      throw new TokenManagementException(Code.INVALID_ARGUMENT, "Trusted issuer context is invalid.");
    }
    this.name = name;
    this.type = type;
  }

  public String getName() {
    return name;
  }

  public String getType() {
    return type.name();
  }
}
