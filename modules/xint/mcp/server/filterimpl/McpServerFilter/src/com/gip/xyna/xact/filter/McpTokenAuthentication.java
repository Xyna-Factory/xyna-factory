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
