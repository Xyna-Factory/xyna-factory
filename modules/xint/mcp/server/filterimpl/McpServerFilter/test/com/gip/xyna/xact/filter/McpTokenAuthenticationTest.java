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

import static org.junit.Assert.assertEquals;

import java.util.concurrent.atomic.AtomicInteger;

import org.junit.Test;

import com.gip.xyna.utils.exceptions.XynaException;

import xfmg.tokenmanagement.TokenResolution;

public class McpTokenAuthenticationTest {

  @Test
  public void onlyAbsentCredentialsCanContinueAnonymously() {
    McpTokenAuthentication.Resolver resolver = token -> {
      throw new AssertionError("Unexpected token resolution");
    };
    assertEquals(McpTokenAuthentication.Status.ANONYMOUS, McpTokenAuthentication.authenticate(false, null, resolver).status());
    assertEquals(McpTokenAuthentication.Status.UNAUTHORIZED, McpTokenAuthentication.authenticate(true, null, resolver).status());
    for (String invalid : new String[] {"", "Basic abc", "Bearer", "Bearer a b", "Bearer a, Bearer b", ","}) {
      assertEquals(McpTokenAuthentication.Status.UNAUTHORIZED, McpTokenAuthentication.authenticate(false, invalid, resolver).status());
    }
  }

  @Test
  public void resolvesAgainAfterSuccessAndDistinguishesInvalidTokensFromOutages() {
    AtomicInteger calls = new AtomicInteger();
    McpTokenAuthentication.Resolver resolver = token -> {
      assertEquals("abc_123", token);
      return calls.getAndIncrement() == 0 ? new TokenResolution("VALID", "owner", "", "{}")
          : new TokenResolution("INVALID", "", "", "");
    };
    assertEquals(McpTokenAuthentication.Status.AUTHENTICATED,
        McpTokenAuthentication.authenticate(false, "bEaReR  abc_123", resolver).status());
    assertEquals(McpTokenAuthentication.Status.UNAUTHORIZED,
        McpTokenAuthentication.authenticate(false, "Bearer abc_123", resolver).status());
    assertEquals(McpTokenAuthentication.Status.UNAVAILABLE,
        McpTokenAuthentication.authenticate(false, "Bearer abc_123", token -> {
          throw new XynaException("Unavailable");
        }).status());
    assertEquals(McpTokenAuthentication.Status.UNAVAILABLE,
        McpTokenAuthentication.authenticate(false, "Bearer abc_123", token -> new TokenResolution()).status());
  }
}
