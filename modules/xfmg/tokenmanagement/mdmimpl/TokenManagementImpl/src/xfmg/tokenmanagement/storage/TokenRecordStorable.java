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

import java.sql.ResultSet;
import java.sql.SQLException;

import com.gip.xyna.xnwh.persistence.Column;
import com.gip.xyna.xnwh.persistence.ColumnType;
import com.gip.xyna.xnwh.persistence.IndexType;
import com.gip.xyna.xnwh.persistence.Persistable;
import com.gip.xyna.xnwh.persistence.ResultSetReader;
import com.gip.xyna.xnwh.persistence.Storable;

@Persistable(primaryKey = TokenRecordStorable.COL_TOKEN_ID, tableName = TokenRecordStorable.TABLE_NAME,
    tableProperties = { Persistable.StorableProperty.PROTECTED })
public class TokenRecordStorable extends Storable<TokenRecordStorable> {

  private static final long serialVersionUID = 1L;

  public static final String TABLE_NAME = "tokenmanagementtoken";
  public static final String COL_TOKEN_ID = "tokenId";
  public static final String COL_TOKEN_HASH = "tokenHash";
  public static final String COL_CLIENT_ID = "clientId";
  public static final String COL_EXPIRES_AT_MILLIS = "expiresAtMillis";
  public static final String COL_DETAILS_JSON = "detailsJson";
  public static final String COL_ISSUER_NAME = "issuerName";
  public static final String COL_ISSUER_TYPE = "issuerType";
  public static final String COL_ISSUED_AT_MILLIS = "issuedAtMillis";
  public static final String COL_ACTIVE = "active";

  public static final ResultSetReader<TokenRecordStorable> READER = new ResultSetReader<TokenRecordStorable>() {
    @Override
    public TokenRecordStorable read(ResultSet rs) throws SQLException {
      TokenRecordStorable result = new TokenRecordStorable();
      result.tokenId = rs.getString(COL_TOKEN_ID);
      result.tokenHash = rs.getString(COL_TOKEN_HASH);
      result.clientId = rs.getString(COL_CLIENT_ID);
      result.expiresAtMillis = rs.getLong(COL_EXPIRES_AT_MILLIS);
      result.detailsJson = (String) result.readBlobbedJavaObjectFromResultSet(rs, COL_DETAILS_JSON);
      result.issuerName = rs.getString(COL_ISSUER_NAME);
      result.issuerType = rs.getString(COL_ISSUER_TYPE);
      result.issuedAtMillis = rs.getLong(COL_ISSUED_AT_MILLIS);
      result.active = rs.getBoolean(COL_ACTIVE);
      return result;
    }
  };

  @Column(name = COL_TOKEN_ID, size = 36, index = IndexType.PRIMARY)
  private String tokenId;

  @Column(name = COL_TOKEN_HASH, size = 64, index = IndexType.UNIQUE)
  private String tokenHash;

  @Column(name = COL_CLIENT_ID, size = 255)
  private String clientId;

  @Column(name = COL_EXPIRES_AT_MILLIS)
  private long expiresAtMillis;

  @Column(name = COL_DETAILS_JSON, type = ColumnType.BLOBBED_JAVAOBJECT)
  private String detailsJson;

  @Column(name = COL_ISSUER_NAME, size = 255)
  private String issuerName;

  @Column(name = COL_ISSUER_TYPE, size = 32)
  private String issuerType;

  @Column(name = COL_ISSUED_AT_MILLIS)
  private long issuedAtMillis;

  @Column(name = COL_ACTIVE)
  private boolean active;

  @Override
  public ResultSetReader<? extends TokenRecordStorable> getReader() {
    return READER;
  }

  @Override
  public Object getPrimaryKey() {
    return tokenId;
  }

  @Override
  public <U extends TokenRecordStorable> void setAllFieldsFromData(U data) {
    TokenRecordStorable source = data;
    tokenId = source.tokenId;
    tokenHash = source.tokenHash;
    clientId = source.clientId;
    expiresAtMillis = source.expiresAtMillis;
    detailsJson = source.detailsJson;
    issuerName = source.issuerName;
    issuerType = source.issuerType;
    issuedAtMillis = source.issuedAtMillis;
    active = source.active;
  }

  public static TokenRecordStorable fromRecord(TokenRecord record) {
    TokenRecordStorable storable = new TokenRecordStorable();
    storable.tokenId = record.tokenId();
    storable.tokenHash = record.tokenHash();
    storable.clientId = record.clientId();
    storable.expiresAtMillis = record.expiresAtMillis();
    storable.detailsJson = record.detailsJson();
    storable.issuerName = record.issuerName();
    storable.issuerType = record.issuerType();
    storable.issuedAtMillis = record.issuedAtMillis();
    storable.active = record.active();
    return storable;
  }

  public TokenRecord toRecord() {
    return new TokenRecord(tokenId, tokenHash, clientId, expiresAtMillis, detailsJson, issuerName, issuerType,
        issuedAtMillis, active);
  }
}
