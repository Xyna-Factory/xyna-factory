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
package xfmg.tokenmanagement.storage;

import java.util.List;

import com.gip.xyna.xnwh.persistence.ODSConnection;
import com.gip.xyna.xnwh.persistence.ODSConnectionType;
import com.gip.xyna.xnwh.persistence.ODSImpl;
import com.gip.xyna.xnwh.persistence.Parameter;
import com.gip.xyna.xnwh.persistence.PersistenceLayerException;
import com.gip.xyna.xnwh.persistence.PreparedQuery;
import com.gip.xyna.xnwh.persistence.PreparedQueryCache;
import com.gip.xyna.xnwh.xclusteringservices.WarehouseRetryExecutableNoException;
import com.gip.xyna.xnwh.xclusteringservices.WarehouseRetryExecutor;

public final class OdsTokenRecordRepository implements TokenRecordRepository {

  private static final PreparedQueryCache QUERY_CACHE = new PreparedQueryCache();
  private static final String SELECT_COLUMNS = "SELECT " +
      TokenRecordStorable.COL_TOKEN_ID + ", " +
      TokenRecordStorable.COL_TOKEN_HASH + ", " +
      TokenRecordStorable.COL_CLIENT_ID + ", " +
      TokenRecordStorable.COL_EXPIRES_AT_MILLIS + ", " +
      TokenRecordStorable.COL_DETAILS_JSON + ", " +
      TokenRecordStorable.COL_OWNER_NAME + ", " +
      TokenRecordStorable.COL_PURPOSE + ", " +
      TokenRecordStorable.COL_ISSUER_TYPE + ", " +
      TokenRecordStorable.COL_ISSUED_AT_MILLIS + ", " +
      TokenRecordStorable.COL_ACTIVE +
      " FROM " + TokenRecordStorable.TABLE_NAME;

  public static void initializeStorage() {
    try {
      ODSImpl.getInstance().registerStorable(TokenRecordStorable.class);
    } catch (PersistenceLayerException e) {
      throw new TokenStorageException("Could not initialize token storage.", e);
    }
  }

  public static void shutdownStorage() {
    try {
      ODSImpl.getInstance().unregisterStorable(TokenRecordStorable.class);
    } catch (PersistenceLayerException e) {
      throw new TokenStorageException("Could not shut down token storage.", e);
    }
  }

  @Override
  public void insert(TokenRecord record) {
    execute(con -> {
      con.persistObject(TokenRecordStorable.fromRecord(record));
      return null;
    });
  }

  @Override
  public TokenRecord findById(String tokenId) {
    return select(TokenRecordStorable.COL_TOKEN_ID, tokenId);
  }

  @Override
  public TokenRecord findByTokenHash(String tokenHash) {
    return select(TokenRecordStorable.COL_TOKEN_HASH, tokenHash);
  }

  @Override
  public TokenRecord revoke(String tokenId) {
    return execute(con -> {
      TokenRecordStorable storable = findOne(con, TokenRecordStorable.COL_TOKEN_ID, tokenId);
      if (storable == null) {
        return null;
      }
      if (storable.toRecord().active()) {
        con.persistObject(TokenRecordStorable.fromRecord(storable.toRecord().withActive(false)));
        storable.setAllFieldsFromData(TokenRecordStorable.fromRecord(storable.toRecord().withActive(false)));
      }
      return storable.toRecord();
    });
  }

  private TokenRecord select(String column, String value) {
    return execute(con -> {
      TokenRecordStorable storable = findOne(con, column, value);
      return storable == null ? null : storable.toRecord();
    });
  }

  private TokenRecordStorable findOne(ODSConnection con, String column, String value) throws PersistenceLayerException {
    String sql = SELECT_COLUMNS + " WHERE " + column + " = ?";
    PreparedQuery<TokenRecordStorable> query = QUERY_CACHE.getQueryFromCache(sql, con, TokenRecordStorable.READER,
        TokenRecordStorable.TABLE_NAME);
    List<TokenRecordStorable> results = con.query(query, new Parameter(value), 1);
    return results.isEmpty() ? null : results.get(0);
  }

  private <T> T execute(WarehouseRetryExecutableNoException<T> operation) {
    try {
      return WarehouseRetryExecutor.buildMinorExecutor()
          .connection(ODSConnectionType.HISTORY)
          .storable(TokenRecordStorable.class)
          .execute(operation);
    } catch (PersistenceLayerException e) {
      throw new TokenStorageException("Token storage operation failed.", e);
    }
  }
}
