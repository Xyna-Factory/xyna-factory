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

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

import com.gip.xyna.XynaFactory;
import com.gip.xyna.xnwh.persistence.PersistenceLayerException;

import xfmg.tokenmanagement.service.TokenClientRegistrationResult.Status;
import xfmg.tokenmanagement.service.TokenManagementException.Code;
import xfmg.tokenmanagement.storage.TokenRecord;
import xfmg.tokenmanagement.storage.TokenRecordRepository;
import xfmg.tokenmanagement.storage.TokenStorageException;
import xfmg.tokenmanagement.validation.ClientJsonValidator;
import xfmg.tokenmanagement.validation.ClientJsonValidator.ClientDefinitionDocuments;

public final class TokenManagementService {

  private static final int TOKEN_ENTROPY_BYTES = 32;
  private static final int MAX_CLIENT_ID_LENGTH = 255;

  private final TokenRecordRepository repository;
  private final ClientJsonValidator jsonValidator;
  private final SecureRandom secureRandom;
  private final Clock clock;
  private final Predicate<String> ownerExists;
  private final Object registryLock = new Object();
  private final Map<String, RegisteredClient> registeredClients = new HashMap<>();

  public TokenManagementService(TokenRecordRepository repository) {
    this(repository, new ClientJsonValidator(), new SecureRandom(), Clock.systemUTC(), TokenManagementService::xynaUserExists);
  }

  public TokenManagementService(TokenRecordRepository repository, ClientJsonValidator jsonValidator,
      SecureRandom secureRandom, Clock clock, Predicate<String> ownerExists) {
    if (repository == null || jsonValidator == null || secureRandom == null || clock == null || ownerExists == null) {
      throw new IllegalArgumentException("TokenManagement dependencies must not be null.");
    }
    this.repository = repository;
    this.jsonValidator = jsonValidator;
    this.secureRandom = secureRandom;
    this.clock = clock;
    this.ownerExists = ownerExists;
  }

  public TokenClientRegistrationResult registerOrUpdateClient(TokenClientDefinition definition) {
    validateDefinitionFields(definition);
    ClientDefinitionDocuments documents =
        jsonValidator.parseClientDefinition(definition.getDetailsSchema(), definition.getEditorHints());
    RegisteredClient candidate = new RegisteredClient(definition, documents);

    synchronized (registryLock) {
      RegisteredClient current = registeredClients.get(definition.getClientId());
      if (current != null && sameDefinition(current, candidate)) {
        return new TokenClientRegistrationResult(definition.getClientId(), Status.REGISTERED);
      }
      registeredClients.put(definition.getClientId(), candidate);
    }
    return new TokenClientRegistrationResult(definition.getClientId(), Status.REGISTERED);
  }

  public TokenClientRegistrationResult unregisterClient(String clientId) {
    validateClientId(clientId);
    synchronized (registryLock) {
      registeredClients.remove(clientId);
    }
    return new TokenClientRegistrationResult(clientId, Status.UNREGISTERED);
  }

  public List<TokenClientDefinition> listRegisteredClients() {
    synchronized (registryLock) {
      List<TokenClientDefinition> result = new ArrayList<>();
      for (RegisteredClient client : registeredClients.values()) {
        result.add(client.definition);
      }
      result.sort(Comparator.comparing(TokenClientDefinition::getClientId));
      return Collections.unmodifiableList(result);
    }
  }

  public TokenClientDefinition getRegisteredClient(String clientId) {
    validateClientId(clientId);
    synchronized (registryLock) {
      RegisteredClient client = registeredClients.get(clientId);
      if (client == null) {
        throw new TokenManagementException(Code.CLIENT_NOT_FOUND, "Token client is not currently registered.");
      }
      return client.definition;
    }
  }

  public IssuedToken createToken(String clientId, String detailsJson, String expiresAtUtc,
      String ownerName, String purpose, TokenIssuerContext issuerContext) {
    validateClientId(clientId);
    if (issuerContext == null) {
      throw new TokenManagementException(Code.INVALID_ARGUMENT, "Trusted issuer context is required.");
    }
    if (ownerName == null || ownerName.isBlank() || ownerName.length() > 255 || !ownerExists.test(ownerName)) {
      throw new TokenManagementException(Code.INVALID_ARGUMENT, "ownerName must identify an existing Xyna user.");
    }
    if (purpose != null && purpose.length() > 255) {
      throw new TokenManagementException(Code.INVALID_ARGUMENT, "purpose must be at most 255 characters.");
    }
    Instant expiresAt = parseExpiry(expiresAtUtc);
    Instant now = clock.instant();
    if (!expiresAt.isAfter(now)) {
      throw new TokenManagementException(Code.INVALID_EXPIRY, "expiresAtUtc must be in the future.");
    }
    expiresAt = Instant.ofEpochMilli(expiresAt.toEpochMilli());

    synchronized (registryLock) {
      RegisteredClient client = registeredClients.get(clientId);
      if (client == null) {
        throw new TokenManagementException(Code.CLIENT_NOT_FOUND, "Token client is not currently registered.");
      }
      client.documents.validateDetailsJson(detailsJson);

      byte[] entropy = new byte[TOKEN_ENTROPY_BYTES];
      secureRandom.nextBytes(entropy);
      String rawToken = Base64.getUrlEncoder().withoutPadding().encodeToString(entropy);
      String tokenId = UUID.randomUUID().toString();
      TokenRecord record = new TokenRecord(tokenId, sha256Hex(rawToken), clientId, expiresAt.toEpochMilli(),
          detailsJson, ownerName, purpose == null ? "" : purpose, issuerContext.name(), now.toEpochMilli(), true);
      insert(record);
      return new IssuedToken(tokenId, rawToken, DateTimeFormatter.ISO_INSTANT.format(expiresAt));
    }
  }

  public TokenResolution resolveToken(String clientId, String rawToken) {
    if (clientId == null || rawToken == null || rawToken.isEmpty()) {
      return TokenResolution.invalid();
    }
    String tokenHash = sha256Hex(rawToken);
    synchronized (registryLock) {
      if (!registeredClients.containsKey(clientId)) {
        return TokenResolution.invalid();
      }
    }
    TokenRecord record = findByHash(tokenHash);
    synchronized (registryLock) {
      if (!registeredClients.containsKey(clientId)) {
        return TokenResolution.invalid();
      }
      if (record == null || !clientId.equals(record.clientId())
          || !MessageDigest.isEqual(tokenHash.getBytes(java.nio.charset.StandardCharsets.US_ASCII),
              record.tokenHash().getBytes(java.nio.charset.StandardCharsets.US_ASCII))
          || !record.active() || record.expiresAtMillis() <= clock.millis()) {
        return TokenResolution.invalid();
      }
      return TokenResolution.valid(record.tokenId(), DateTimeFormatter.ISO_INSTANT
          .format(Instant.ofEpochMilli(record.expiresAtMillis())), record.detailsJson());
    }
  }

  public TokenInfo getTokenInfo(String tokenId) {
    validateTokenId(tokenId);
    TokenRecord record = findById(tokenId);
    if (record == null) {
      throw new TokenManagementException(Code.TOKEN_NOT_FOUND, "Token ID was not found.");
    }
    return toTokenInfo(record);
  }

  public TokenRevocationResult revokeToken(String tokenId) {
    validateTokenId(tokenId);
    TokenRecord current = findById(tokenId);
    if (current == null) {
      throw new TokenManagementException(Code.TOKEN_NOT_FOUND, "Token ID was not found.");
    }
    if (!current.active()) {
      return new TokenRevocationResult(tokenId, TokenRevocationResult.Status.ALREADY_REVOKED);
    }
    TokenRecord revoked = revoke(tokenId);
    if (revoked == null) {
      throw new TokenManagementException(Code.TOKEN_NOT_FOUND, "Token ID was not found.");
    }
    return new TokenRevocationResult(tokenId, revoked.active()
        ? TokenRevocationResult.Status.ALREADY_REVOKED : TokenRevocationResult.Status.REVOKED);
  }

  private boolean sameDefinition(RegisteredClient left, RegisteredClient right) {
    TokenClientDefinition a = left.definition;
    TokenClientDefinition b = right.definition;
    return a.getClientId().equals(b.getClientId())
        && a.getDisplayName().equals(b.getDisplayName())
        && a.getDescription().equals(b.getDescription())
        && left.documents.sameDocuments(right.documents);
  }

  private void validateDefinitionFields(TokenClientDefinition definition) {
    if (definition == null) {
      throw new TokenManagementException(Code.INVALID_ARGUMENT, "TokenClientDefinition is required.");
    }
    validateClientId(definition.getClientId());
    if (definition.getDisplayName() == null || definition.getDisplayName().trim().isEmpty()
        || definition.getDescription() == null) {
      throw new TokenManagementException(Code.INVALID_ARGUMENT, "displayName and description are required.");
    }
  }

  private void validateClientId(String clientId) {
    if (clientId == null || clientId.trim().isEmpty() || !clientId.equals(clientId.trim())
        || clientId.length() > MAX_CLIENT_ID_LENGTH) {
      throw new TokenManagementException(Code.INVALID_ARGUMENT, "clientId is invalid.");
    }
  }

  private void validateTokenId(String tokenId) {
    if (tokenId == null || tokenId.trim().isEmpty()) {
      throw new TokenManagementException(Code.INVALID_ARGUMENT, "tokenId is required.");
    }
  }

  private Instant parseExpiry(String expiresAtUtc) {
    if (expiresAtUtc == null || expiresAtUtc.trim().isEmpty()) {
      throw new TokenManagementException(Code.INVALID_EXPIRY, "expiresAtUtc is required.");
    }
    try {
      OffsetDateTime parsed = OffsetDateTime.parse(expiresAtUtc);
      if (!ZoneOffset.UTC.equals(parsed.getOffset())) {
        throw new TokenManagementException(Code.INVALID_EXPIRY, "expiresAtUtc must use UTC.");
      }
      return parsed.toInstant();
    } catch (DateTimeParseException e) {
      throw new TokenManagementException(Code.INVALID_EXPIRY, "expiresAtUtc must be an ISO 8601 UTC timestamp.", e);
    }
  }

  private String sha256Hex(String value) {
    try {
      byte[] hash = MessageDigest.getInstance("SHA-256")
          .digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
      StringBuilder hex = new StringBuilder(hash.length * 2);
      for (byte b : hash) {
        hex.append(Character.forDigit((b >>> 4) & 0x0f, 16));
        hex.append(Character.forDigit(b & 0x0f, 16));
      }
      return hex.toString();
    } catch (NoSuchAlgorithmException e) {
      throw new TokenManagementException(Code.INTERNAL, "SHA-256 is unavailable.", e);
    }
  }

  private void insert(TokenRecord record) {
    try {
      repository.insert(record);
    } catch (TokenStorageException e) {
      throw storageUnavailable(e);
    }
  }

  private TokenRecord findById(String tokenId) {
    try {
      return repository.findById(tokenId);
    } catch (TokenStorageException e) {
      throw storageUnavailable(e);
    }
  }

  private TokenRecord findByHash(String tokenHash) {
    try {
      return repository.findByTokenHash(tokenHash);
    } catch (TokenStorageException e) {
      throw storageUnavailable(e);
    }
  }

  private TokenRecord revoke(String tokenId) {
    try {
      return repository.revoke(tokenId);
    } catch (TokenStorageException e) {
      throw storageUnavailable(e);
    }
  }

  private TokenManagementException storageUnavailable(TokenStorageException cause) {
    return new TokenManagementException(Code.STORAGE_UNAVAILABLE, "Token storage is unavailable.", cause);
  }

  private TokenInfo toTokenInfo(TokenRecord record) {
    return new TokenInfo(record.tokenId(), record.clientId(),
        DateTimeFormatter.ISO_INSTANT.format(Instant.ofEpochMilli(record.expiresAtMillis())),
        DateTimeFormatter.ISO_INSTANT.format(Instant.ofEpochMilli(record.issuedAtMillis())),
        record.ownerName(), record.purpose(), record.issuerType(), record.active());
  }

  private static boolean xynaUserExists(String ownerName) {
    try {
      return XynaFactory.getInstance().getFactoryManagement().getXynaOperatorControl().getUserManagement()
         .getUser(ownerName) != null;
    } catch (PersistenceLayerException e) {
      throw new TokenManagementException(Code.STORAGE_UNAVAILABLE, "Could not verify the token owner.", e);
    }
  }

  private static final class RegisteredClient {

    private final TokenClientDefinition definition;
    private final ClientDefinitionDocuments documents;

    private RegisteredClient(TokenClientDefinition definition, ClientDefinitionDocuments documents) {
      this.definition = definition;
      this.documents = documents;
    }
  }
}
