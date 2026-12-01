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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertThrows;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

import org.junit.Test;

import xfmg.tokenmanagement.storage.TokenRecord;
import xfmg.tokenmanagement.storage.TokenRecordRepository;

public class TokenManagementServiceTest {

  private static final String SCHEMA = "{\"$schema\":\"https://json-schema.org/draft/2020-12/schema\","
      + "\"type\":\"object\",\"properties\":{\"scope\":{\"type\":\"string\"}},"
      + "\"required\":[\"scope\"],\"additionalProperties\":false}";

  private final Instant now = Instant.parse("2026-11-23T10:00:00Z");
  private final InMemoryTokenRecordRepository repository = new InMemoryTokenRecordRepository();
  private final TokenManagementService service = new TokenManagementService(repository,
      new xfmg.tokenmanagement.validation.ClientJsonValidator(), new java.security.SecureRandom(),
      Clock.fixed(now, ZoneOffset.UTC), "test-user"::equals);

  @Test
  public void storesOnlyTokenHashAndResolvesForRegisteredAudience() throws NoSuchAlgorithmException {
    service.registerOrUpdateClient(definition(SCHEMA));

    IssuedToken issued = service.createToken("client-a", "{\"scope\":\"read\"}",
        DateTimeFormatter.ISO_INSTANT.format(now.plusSeconds(60)),
        "test-user", "Integration test", TokenIssuerContext.CLI);

    TokenRecord stored = repository.findById(issued.tokenId());
    TokenInfo info = service.getTokenInfo(issued.tokenId());
    assertEquals("test-user", info.ownerName());
    assertEquals("Integration test", info.purpose());
    assertEquals(32, Base64.getUrlDecoder().decode(issued.rawToken()).length);
    assertNotEquals(issued.rawToken(), stored.tokenHash());
    assertEquals(toSha256Hex(issued.rawToken()), stored.tokenHash());
    assertFalse(issued.toString().contains(issued.rawToken()));
    assertFalse(stored.toString().contains(issued.rawToken()));
    assertFalse(stored.toString().contains(stored.tokenHash()));
    assertFalse(stored.toString().contains(stored.detailsJson()));
    TokenResolution resolution = service.resolveToken("client-a", issued.rawToken());
    assertEquals(TokenResolution.Status.VALID, resolution.status());
    assertFalse(resolution.toString().contains(resolution.detailsJson()));
    assertEquals(TokenResolution.Status.INVALID,
        service.resolveToken("client-b", issued.rawToken()).status());
  }

  @Test
  public void registrationIsIdempotentForEquivalentSchemaAndReplacesChangedContent() {
    service.registerOrUpdateClient(definition(SCHEMA));
    String reorderedSchema = "{\"type\":\"object\",\"$schema\":\"https://json-schema.org/draft/2020-12/schema\","
        + "\"required\":[\"scope\"],\"additionalProperties\":false,\"properties\":{\"scope\":{\"type\":\"string\"}}}";

    service.registerOrUpdateClient(definition(reorderedSchema));

    service.registerOrUpdateClient(
        new TokenClientDefinition("client-a", "Changed", "Description", SCHEMA, null));
    assertEquals("Changed", service.getRegisteredClient("client-a").getDisplayName());
  }

  @Test
  public void validatesJsonSyntaxAndMakesRevocationIdempotent() {
    service.registerOrUpdateClient(definition(SCHEMA));
    TokenManagementException invalidDetails = assertThrows(TokenManagementException.class,
        () -> service.createToken("client-a", "{\"scope\":",
        DateTimeFormatter.ISO_INSTANT.format(now.plusSeconds(60)), "test-user", null, TokenIssuerContext.CLI));
    assertEquals(TokenManagementException.Code.INVALID_DETAILS, invalidDetails.getCode());

    IssuedToken issued = service.createToken("client-a", "{\"scope\":1}",
        DateTimeFormatter.ISO_INSTANT.format(now.plusSeconds(60)), "test-user", null, TokenIssuerContext.CLI);
    assertEquals(TokenRevocationResult.Status.REVOKED, service.revokeToken(issued.tokenId()).getStatus());
    assertEquals(TokenRevocationResult.Status.ALREADY_REVOKED,
        service.revokeToken(issued.tokenId()).getStatus());
    assertEquals(TokenResolution.Status.INVALID, service.resolveToken("client-a", issued.rawToken()).status());
  }

  @Test
  public void acceptsValidJsonThatDoesNotMatchTheSchema() {
    service.registerOrUpdateClient(definition("{\"type\":\"not-a-json-schema-type\"}"));

    IssuedToken issued = service.createToken("client-a", "{\"unconstrained\":true}",
        DateTimeFormatter.ISO_INSTANT.format(now.plusSeconds(60)),
        "test-user", null, TokenIssuerContext.CLI);

    assertEquals("", service.getTokenInfo(issued.tokenId()).purpose());
    assertEquals(TokenResolution.Status.VALID, service.resolveToken("client-a", issued.rawToken()).status());
  }

  @Test
  public void rejectsMissingOrUnknownOwnersAndOversizedPurpose() {
    service.registerOrUpdateClient(definition(SCHEMA));
    String expiry = DateTimeFormatter.ISO_INSTANT.format(now.plusSeconds(60));
    for (String owner : new String[] {null, " ", "unknown-user"}) {
      assertEquals(TokenManagementException.Code.INVALID_ARGUMENT, assertThrows(TokenManagementException.class,
          () -> service.createToken("client-a", "{}", expiry, owner, null, TokenIssuerContext.CLI)).getCode());
    }
    assertEquals(TokenManagementException.Code.INVALID_ARGUMENT, assertThrows(TokenManagementException.class,
        () -> service.createToken("client-a", "{}", expiry, "test-user", "x".repeat(256), TokenIssuerContext.CLI)).getCode());
  }

  private TokenClientDefinition definition(String schema) {
    return new TokenClientDefinition("client-a", "Client A", "Test client", schema, null);
  }

  private String toSha256Hex(String rawToken) throws NoSuchAlgorithmException {
    byte[] hash = MessageDigest.getInstance("SHA-256").digest(rawToken.getBytes(StandardCharsets.UTF_8));
    StringBuilder result = new StringBuilder(hash.length * 2);
    for (byte value : hash) {
      result.append(Character.forDigit((value >>> 4) & 0x0f, 16));
      result.append(Character.forDigit(value & 0x0f, 16));
    }
    return result.toString();
  }

  private static final class InMemoryTokenRecordRepository implements TokenRecordRepository {

    private final Map<String, TokenRecord> records = new HashMap<>();

    @Override
    public void insert(TokenRecord record) {
      records.put(record.tokenId(), record);
    }

    @Override
    public TokenRecord findById(String tokenId) {
      return records.get(tokenId);
    }

    @Override
    public TokenRecord findByTokenHash(String tokenHash) {
      for (TokenRecord record : records.values()) {
        if (record.tokenHash().equals(tokenHash)) {
          return record;
        }
      }
      return null;
    }

    @Override
    public TokenRecord revoke(String tokenId) {
      TokenRecord record = records.get(tokenId);
      if (record == null) {
        return null;
      }
      TokenRecord revoked = record.withActive(false);
      records.put(tokenId, revoked);
      return revoked;
    }
  }
}
