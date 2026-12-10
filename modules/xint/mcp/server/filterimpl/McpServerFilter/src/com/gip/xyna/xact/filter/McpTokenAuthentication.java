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

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.gip.xyna.utils.exceptions.XynaException;

import xfmg.tokenmanagement.TokenResolution;

final class McpTokenAuthentication {

  private static final Pattern BEARER = Pattern.compile("Bearer +([A-Za-z0-9._~+/-]+=*)", Pattern.CASE_INSENSITIVE);

  enum Status {
    ANONYMOUS, AUTHENTICATED, UNAUTHORIZED, UNAVAILABLE
  }

  record Result(Status status, TokenResolution token) {}

  interface Resolver {
    TokenResolution resolve(String bearer) throws XynaException;
  }

  static Result authenticate(boolean required, String authorization, Resolver resolver) {
    if (authorization == null) {
      return new Result(required ? Status.UNAUTHORIZED : Status.ANONYMOUS, null);
    }
    Matcher bearer = BEARER.matcher(authorization);
    if (!bearer.matches()) {
      return new Result(Status.UNAUTHORIZED, null);
    }

    TokenResolution token;
    try {
      token = resolver.resolve(bearer.group(1));
    } catch (XynaException e) {
      return new Result(Status.UNAVAILABLE, null);
    }
    if (token != null && "INVALID".equals(token.getStatus())) {
      return new Result(Status.UNAUTHORIZED, null);
    }
    if (token == null || !"VALID".equals(token.getStatus()) || token.getTokenId() == null || token.getTokenId().isBlank()) {
      return new Result(Status.UNAVAILABLE, null);
    }
    return new Result(Status.AUTHENTICATED, token);
  }

  private McpTokenAuthentication() {}
}
