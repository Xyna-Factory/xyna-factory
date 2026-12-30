/*
 * Copyright 2026 Xyna GmbH, Germany
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 */
package com.gip.xyna.xnwh.sharedresources.synchronizers.sqlsharedresourcesynchronizer;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import com.gip.xyna.utils.db.DBConnectionData;
import com.gip.xyna.utils.db.DBConnectionData.Type;
import com.gip.xyna.utils.timing.Duration;
import com.gip.xyna.xnwh.sharedresources.KryoSerializedSharedResourceDefinition;
import com.gip.xyna.xnwh.sharedresources.SharedResourceDefinition;
import com.gip.xyna.xnwh.sharedresources.SharedResourceInstance;
import com.gip.xyna.xnwh.sharedresources.SharedResourceRequestResult;
import com.gip.xyna.xnwh.sharedresources.VersionedSharedResourceDefinition;

import junit.framework.TestCase;

public class SQLSharedResourceSynchronizerTest extends TestCase {

  private SQLSharedResourceSynchronizer synchronizer;
  private TestConnectionData connectionData;

  @Override
  protected void setUp() throws Exception {
    initialize("0 s");
  }

  private void initialize(String threshold) throws Exception {
    synchronizer = new SQLSharedResourceSynchronizer("test", "jdbc:mysql://localhost/test", "user", "password",
                                                     2, 1, Duration.valueOf("10 s"), Duration.valueOf("10 s"),
                                                     Duration.valueOf(threshold));
    connectionData = new TestConnectionData();
    field("connectionData").set(synchronizer, connectionData);
    Object state = field("state").get(synchronizer);
    Object running = null;
    for (Object value : Class.forName(SQLSharedResourceSynchronizer.class.getName() + "$State").getEnumConstants()) {
      if (value.toString().equals("running")) {
        running = value;
      }
    }
    assertNotNull(running);
    state.getClass().getMethod("set", Enum.class).invoke(state, running);
  }

  @Override
  protected void tearDown() {
    synchronizer.stop();
  }

  public void testValidConnectionIsCheckedOnEachBorrow() throws Exception {
    TestConnection connection = new TestConnection(true, false);
    addIdle(connection.proxy);

    assertSame(connection.proxy, borrow());
    returnConnection(connection.proxy);
    assertSame(connection.proxy, borrow());
    assertEquals(2, connection.validations);
    assertEquals(10, connection.validationTimeout);
    assertEquals(0, connectionData.creations);
  }

  public void testInvalidConnectionIsClosedAndReplaced() throws Exception {
    TestConnection invalid = new TestConnection(false, false);
    TestConnection replacement = new TestConnection(true, false);
    connectionData.next = replacement.proxy;
    addIdle(invalid.proxy);

    assertSame(replacement.proxy, borrow());
    assertTrue(invalid.closed);
    assertFalse(allConnections().contains(invalid.proxy));
    assertTrue(allConnections().contains(replacement.proxy));
    assertEquals(1, connectionData.creations);
  }

  public void testValidationExceptionUsesAnotherIdleConnection() throws Exception {
    TestConnection invalid = new TestConnection(false, true);
    TestConnection valid = new TestConnection(true, false);
    addIdle(invalid.proxy);
    addIdle(valid.proxy);

    assertSame(valid.proxy, borrow());
    assertTrue(invalid.closed);
    assertEquals(0, connectionData.creations);
    assertSame(connectionData.next, borrow());
    assertEquals(1, connectionData.creations);
  }

  public void testFailedReplacementCanBeRetried() throws Exception {
    TestConnection invalid = new TestConnection(false, false);
    TestConnection replacement = new TestConnection(true, false);
    addIdle(invalid.proxy);
    connectionData.fail = true;

    assertNull(borrow());
    assertTrue(invalid.closed);
    connectionData.fail = false;
    connectionData.next = replacement.proxy;
    assertSame(replacement.proxy, borrow());
    assertEquals(2, connectionData.creations);
  }

  public void testConnectionThatCannotBeClosedRemainsTracked() throws Exception {
    TestConnection invalid = new TestConnection(false, false);
    invalid.closeFails = true;
    addIdle(invalid.proxy);

    assertSame(connectionData.next, borrow());
    assertTrue(allConnections().contains(invalid.proxy));
  }

  public void testValidationOnlyAfterIdleThresholdAndResetsOnReturn() throws Exception {
    synchronizer.stop();
    initialize("60 s");
    TestConnection connection = new TestConnection(true, false);
    addIdle(connection.proxy);

    ageIdleConnection(59);
    assertSame(connection.proxy, borrow());
    assertEquals(0, connection.validations);
    returnConnection(connection.proxy);
    ageIdleConnection(61);
    assertSame(connection.proxy, borrow());
    assertEquals(1, connection.validations);
    returnConnection(connection.proxy);
    assertSame(connection.proxy, borrow());
    assertEquals(1, connection.validations);
  }

  public void testRequestUsesValidConnectionAfterInvalidConnections() throws Exception {
    TestConnection invalid = new TestConnection(false, false);
    TestConnection valid = new TestConnection(true, false);
    addIdle(invalid.proxy);
    addIdle(valid.proxy);

    SharedResourceRequestResult<String> result = synchronizer.readAll(resource());
    assertTrue(result.isSuccess());
    assertTrue(invalid.closed);
    assertEquals(1, valid.queries);
    assertEquals(0, connectionData.creations);
  }

  public void testRequestFailsWhenAllConnectionsAndReplacementFail() throws Exception {
    TestConnection first = new TestConnection(false, false);
    TestConnection second = new TestConnection(false, true);
    addIdle(first.proxy);
    addIdle(second.proxy);
    connectionData.fail = true;

    SharedResourceRequestResult<String> result = synchronizer.readAll(resource());
    assertFalse(result.isSuccess());
    assertEquals("No connection available", result.getException().getMessage());
    assertTrue(first.closed);
    assertTrue(second.closed);
    assertEquals(1, connectionData.creations);
  }

  public void testRecentlyReturnedConnectionReportsQueryFailure() throws Exception {
    synchronizer.stop();
    initialize("60 s");
    TestConnection connection = new TestConnection(false, false);
    connection.failQueries = true;
    addIdle(connection.proxy);

    SharedResourceRequestResult<String> result = synchronizer.readAll(resource());
    assertFalse(result.isSuccess());
    assertEquals("Query failed", result.getException().getMessage());
    assertEquals(0, connection.validations);
  }

  public void testFactoryConfiguresIdleThreshold() throws Exception {
    SQLSharedResourceSynchronizerFactory factory = new SQLSharedResourceSynchronizerFactory();
    SQLSharedResourceSynchronizer defaultSynchronizer = (SQLSharedResourceSynchronizer) factory.createSynchronizer(
        Arrays.asList("url=jdbc:mysql://localhost/test", "username=user", "password=password"));
    SQLSharedResourceSynchronizer configuredSynchronizer = (SQLSharedResourceSynchronizer) factory.createSynchronizer(
        Arrays.asList("url=jdbc:mysql://localhost/test", "username=user", "password=password", "validationIdleThreshold=5 min"));

    assertEquals(TimeUnit.SECONDS.toNanos(60), field("validationIdleThresholdNanos").getLong(defaultSynchronizer));
    assertEquals(TimeUnit.MINUTES.toNanos(5), field("validationIdleThresholdNanos").getLong(configuredSynchronizer));
  }

  public void testCreateWritesExplicitAndLegacyVersions() throws Exception {
    TestConnection connection = new TestConnection(true, false);
    addIdle(connection.proxy);

    SharedResourceRequestResult<String> result = synchronizer.create(versionedResource(), Arrays.asList(
        new SharedResourceInstance<>("legacy", 10L, "old"), new SharedResourceInstance<>("current", 20L, "new", (byte) 1)));

    assertTrue(String.valueOf(result.getException()), result.isSuccess());
    assertTrue(connection.statements.get(0).contains("(sr_path, sr_id, sr_created, sr_data, sr_version)"));
    assertTrue(connection.statements.get(0).contains("(?, ?, ?, ?, ?),\n(?, ?, ?, ?, ?)"));
    Map<Integer, Object> parameters = connection.writes.get(0);
    assertEquals("legacy", parameters.get(2));
    assertEquals("0:old", new String((byte[]) parameters.get(4), StandardCharsets.UTF_8));
    assertEquals(0, parameters.get(5));
    assertEquals("current", parameters.get(7));
    assertEquals("1:new", new String((byte[]) parameters.get(9), StandardCharsets.UTF_8));
    assertEquals(1, parameters.get(10));
  }

  public void testReadAndReadAllPassStoredVersionToDeserializer() throws Exception {
    TestConnection connection = new TestConnection(true, false);
    connection.rows.add(row("legacy", 0, "0:old"));
    connection.rows.add(row("current", 1, "1:new"));
    addIdle(connection.proxy);

    SharedResourceRequestResult<String> all = synchronizer.readAll(versionedResource());
    assertTrue(String.valueOf(all.getException()), all.isSuccess());
    assertEquals(2, all.getResources().size());
    assertEquals(0, all.getResources().get(0).getVersion());
    assertEquals("old", all.getResources().get(0).getValue());
    assertEquals(1, all.getResources().get(1).getVersion());
    assertEquals("new", all.getResources().get(1).getValue());
    SharedResourceRequestResult<String> selected = synchronizer.read(versionedResource(), Arrays.asList("legacy", "current"));
    assertTrue(String.valueOf(selected.getException()), selected.isSuccess());
    assertEquals(1, selected.getResources().get(1).getVersion());
  }

  public void testUpdateReceivesStoredVersionAndWritesSelectedVersion() throws Exception {
    TestConnection connection = new TestConnection(true, false);
    connection.rows.add(row("id", 1, "1:old"));
    addIdle(connection.proxy);

    for (byte targetVersion : new byte[] { 1, 0 }) {
      SharedResourceRequestResult<String> result = synchronizer.update(versionedResource(), Arrays.asList("id"), old -> {
        assertEquals(1, old.getVersion());
        assertEquals("old", old.getValue());
        return new SharedResourceInstance<>(old.getId(), old.getCreated(), "updated", targetVersion);
      });

      assertTrue(String.valueOf(result.getException()), result.isSuccess());
      assertTrue(connection.statements.get(1).contains("sr_version = ?"));
      Map<Integer, Object> parameters = connection.writes.get(connection.writes.size() - 1);
      assertEquals(targetVersion + ":updated", new String((byte[]) parameters.get(1), StandardCharsets.UTF_8));
      assertEquals(10L, parameters.get(2));
      assertEquals((int) targetVersion, parameters.get(3));
      assertEquals("test", parameters.get(4));
      assertEquals("id", parameters.get(5));
    }
    assertEquals(2, connection.commits);
  }

  public void testConcurrentUpdateRetryBorrowsItsConnectionExclusively() throws Exception {
    field("concurrentModificationRetries").setInt(synchronizer, 2);
    TestConnection connection = new TestConnection(true, false);
    connection.rows.add(row("id", 1, "1:old"));
    connection.batchFailures = 1;
    addIdle(connection.proxy);
    int[] calls = { 0 };

    SharedResourceRequestResult<String> result = synchronizer.update(versionedResource(), Arrays.asList("id"), old -> {
      calls[0]++;
      assertFalse(synchronizer.readAll(versionedResource()).isSuccess());
      return old;
    });

    assertTrue(String.valueOf(result.getException()), result.isSuccess());
    assertEquals(2, calls[0]);
    assertEquals(4, connection.closedStatements);
    assertSame(connection.proxy, borrow());
    assertNull(borrow());
  }

  public void testFailedUpdateRestoresAutoCommitBeforeReturningConnection() throws Exception {
    TestConnection connection = new TestConnection(true, false);
    connection.rows.add(row("id", 1, "1:old"));
    addIdle(connection.proxy);

    SharedResourceRequestResult<String> result = synchronizer.update(versionedResource(), Arrays.asList("id"), old -> {
      throw new IllegalArgumentException("Invalid update");
    });

    assertFalse(result.isSuccess());
    assertTrue(connection.autoCommit);
  }

  public void testLegacyDefinitionRejectsUnknownVersionsOnReadAndWrite() throws Exception {
    TestConnection connection = new TestConnection(true, false);
    connection.rows.add(row("id", 1, "data"));
    addIdle(connection.proxy);

    SharedResourceRequestResult<String> read = synchronizer.readAll(resource());
    assertFalse(read.isSuccess());
    assertTrue(read.getException() instanceof IllegalArgumentException);
    SharedResourceRequestResult<String> create = synchronizer.create(resource(),
        Arrays.asList(new SharedResourceInstance<>("id", 10L, "data", (byte) 1)));
    assertFalse(create.isSuccess());
    assertTrue(create.getException() instanceof IllegalArgumentException);
    assertTrue(connection.writes.isEmpty());
  }

  public void testMismatchedKryoConfigurationReportsVersionDetails() throws Exception {
    SharedResourceDefinition<String> definition = new VersionedSharedResourceDefinition<>(
        (byte) 0, new KryoSerializedSharedResourceDefinition<>("test", (byte) 0, String.class),
        (byte) 1, new KryoSerializedSharedResourceDefinition<>("test", (byte) 2, String.class));
    TestConnection connection = new TestConnection(true, false);
    connection.rows.add(row("id", 1, "data"));
    addIdle(connection.proxy);

    SharedResourceRequestResult<String> read = synchronizer.readAll(definition);
    SharedResourceRequestResult<String> create = synchronizer.create(definition,
        Arrays.asList(new SharedResourceInstance<>("id", 10L, "data", (byte) 1)));
    String message = "Kryo shared resource definition for test is configured for version 2 but was called with version 1";
    assertFalse(read.isSuccess());
    assertEquals(message, read.getException().getMessage());
    assertFalse(create.isSuccess());
    assertEquals(message, create.getException().getMessage());
    assertTrue(connection.writes.isEmpty());
  }

  public void testReadRejectsCorruptVersionsAndPayloads() throws Exception {
    TestConnection connection = new TestConnection(true, false);
    addIdle(connection.proxy);
    for (Integer version : Arrays.asList(null, -129, 128, 2)) {
      connection.rows.clear();
      connection.rows.add(row("id", version, "1:value"));
      assertFalse(synchronizer.readAll(versionedResource()).isSuccess());
    }
    connection.rows.clear();
    connection.rows.add(row("id", 1, "0:wrong-format"));
    assertFalse(synchronizer.readAll(versionedResource()).isSuccess());
  }

  public void testLegacyDefinitionStillUsesOriginalSerializationMethods() throws Exception {
    TestConnection connection = new TestConnection(true, false);
    connection.rows.add(row("id", 0, "legacy"));
    addIdle(connection.proxy);

    SharedResourceRequestResult<String> read = synchronizer.readAll(resource());
    assertTrue(String.valueOf(read.getException()), read.isSuccess());
    SharedResourceInstance<String> instance = read.getResources().get(0);
    assertEquals("legacy", instance.getValue());
    assertEquals(0, instance.getVersion());
    assertTrue(synchronizer.create(resource(), Arrays.asList(instance)).isSuccess());
    assertEquals("legacy", new String((byte[]) connection.writes.get(0).get(4), StandardCharsets.UTF_8));
  }

  public void testSchemaCreatesVersionColumnForNewTable() throws Exception {
    TestConnection connection = new TestConnection(true, false);
    connection.tableExists = false;
    connection.versionColumn = false;

    synchronizer.ensureTable(connection.proxy);

    assertTrue(connection.statements.get(0).contains("sr_version TINYINT NOT NULL DEFAULT 0"));
    assertTrue(connection.versionColumn);
    assertEquals(0, connection.alters);
  }

  public void testSchemaUpgradesLegacyTableOnlyOnce() throws Exception {
    TestConnection connection = new TestConnection(true, false);
    connection.versionColumn = false;
    connection.rows.add(row("legacy", null, "legacy-data"));

    synchronizer.ensureTable(connection.proxy);
    synchronizer.ensureTable(connection.proxy);

    assertEquals(1, connection.alters);
    assertEquals("legacy", connection.rows.get(0).get("sr_id"));
    assertEquals(10L, connection.rows.get(0).get("sr_created"));
    assertEquals("legacy-data", new String((byte[]) connection.rows.get(0).get("sr_data"), StandardCharsets.UTF_8));
    assertEquals(0, connection.rows.get(0).get("sr_version"));
  }

  public void testSchemaAcceptsConcurrentColumnAdditionButPropagatesFailures() throws Exception {
    TestConnection concurrent = new TestConnection(true, false);
    concurrent.versionColumn = false;
    concurrent.alterFails = true;
    concurrent.concurrentColumnAddition = true;
    synchronizer.ensureTable(concurrent.proxy);
    assertEquals(1, concurrent.alters);

    TestConnection failure = new TestConnection(true, false);
    failure.versionColumn = false;
    failure.alterFails = true;
    try {
      synchronizer.ensureTable(failure.proxy);
      fail("Expected schema upgrade to fail");
    } catch (SQLException expected) {
      assertEquals("Alter failed", expected.getMessage());
    }
  }

  public void testPostgresSchemaUsesByteRangeSmallint() throws Exception {
    connectionData.type = Type.POSTGRESQL;
    TestConnection connection = new TestConnection(true, false);
    connection.versionColumn = false;

    synchronizer.ensureTable(connection.proxy);

    assertTrue(connection.statements.get(0).contains("sr_data BYTEA"));
    String versionColumn = "sr_version SMALLINT NOT NULL DEFAULT 0 CHECK (sr_version BETWEEN -128 AND 127)";
    assertTrue(connection.statements.get(0).contains(versionColumn));
    assertTrue(connection.statements.stream().anyMatch(sql -> sql.startsWith("ALTER TABLE") && sql.contains(versionColumn)));
  }

  public void testOracleSchemaUpgradesExistingTable() throws Exception {
    connectionData.type = Type.Oracle;
    TestConnection connection = new TestConnection(true, false);
    connection.versionColumn = false;

    synchronizer.ensureTable(connection.proxy);

    assertTrue(connection.statements.contains("ALTER TABLE test ADD sr_version NUMBER(3) DEFAULT 0 NOT NULL "
                                              + "CHECK (sr_version BETWEEN -128 AND 127)"));
    assertEquals(1, connection.alters);
    assertTrue(connection.versionColumn);
  }

  public void testOracleSchemaPropagatesCreateErrors() throws Exception {
    connectionData.type = Type.Oracle;
    for (int errorCode : new int[] { 955, 1031 }) {
      TestConnection connection = new TestConnection(true, false);
      connection.createErrorCode = errorCode;
      try {
        synchronizer.ensureTable(connection.proxy);
        fail("Expected table creation to fail");
      } catch (SQLException expected) {
        assertEquals(errorCode, expected.getErrorCode());
      }
    }
  }

  private Map<String, Object> row(String id, Integer version, String data) {
    Map<String, Object> row = new HashMap<>();
    row.put("sr_id", id);
    row.put("sr_created", 10L);
    row.put("sr_data", data.getBytes(StandardCharsets.UTF_8));
    row.put("sr_version", version);
    return row;
  }

  private SharedResourceDefinition<String> versionedResource() {
    return new SharedResourceDefinition<String>("test") {
      @Override
      public byte[] serialize(String value, byte version) {
        if (version != 0 && version != 1) {
          throw new IllegalArgumentException("Unsupported version");
        }
        return (version + ":" + value).getBytes(StandardCharsets.UTF_8);
      }

      @Override
      public SharedResourceInstance<String> deserialize(byte[] value, String id, Long created, byte version) {
        String text = new String(value, StandardCharsets.UTF_8);
        if ((version != 0 && version != 1) || !text.startsWith(version + ":")) {
          throw new IllegalArgumentException("Unsupported or corrupt version");
        }
        return new SharedResourceInstance<>(id, created, text.substring(2), version);
      }
    };
  }

  public void testCreateTableStatementUsesDatabaseSpecificTypes() {
    assertEquals("CREATE TABLE IF NOT EXISTS test (sr_path VARCHAR(128) NOT NULL, sr_id VARCHAR(128) NOT NULL, "
                 + "sr_created BIGINT, sr_data BYTEA, sr_version SMALLINT NOT NULL DEFAULT 0 "
                 + "CHECK (sr_version BETWEEN -128 AND 127), PRIMARY KEY (sr_path, sr_id))",
                 SQLSharedResourceSynchronizer.createTableStatement("test", Type.POSTGRESQL));
    assertEquals("CREATE TABLE IF NOT EXISTS test (sr_path VARCHAR(128) NOT NULL, sr_id VARCHAR(128) NOT NULL, "
                 + "sr_created NUMBER(19), sr_data BLOB, sr_version NUMBER(3) DEFAULT 0 NOT NULL "
                 + "CHECK (sr_version BETWEEN -128 AND 127), PRIMARY KEY (sr_path, sr_id))",
                 SQLSharedResourceSynchronizer.createTableStatement("test", Type.Oracle));
    assertEquals("CREATE TABLE IF NOT EXISTS test (sr_path VARCHAR(128) NOT NULL, sr_id VARCHAR(128) NOT NULL, "
                 + "sr_created BIGINT, sr_data MEDIUMBLOB, sr_version TINYINT NOT NULL DEFAULT 0, PRIMARY KEY (sr_path, sr_id))",
                 SQLSharedResourceSynchronizer.createTableStatement("test", Type.MySQL));
  }

  private SharedResourceDefinition<String> resource() {
    return new SharedResourceDefinition<String>("test") {
      @Override
      public byte[] serialize(String value, byte version) {
        requireVersionZero(version);
        return value.getBytes(StandardCharsets.UTF_8);
      }

      @Override
      public SharedResourceInstance<String> deserialize(byte[] value, String id, Long created, byte version) {
        requireVersionZero(version);
        return new SharedResourceInstance<>(id, created, new String(value, StandardCharsets.UTF_8), version);
      }

      private void requireVersionZero(byte version) {
        if (version != 0) {
          throw new IllegalArgumentException("Unsupported version " + version);
        }
      }
    };
  }

  private Field field(String name) throws Exception {
    Field field = SQLSharedResourceSynchronizer.class.getDeclaredField(name);
    field.setAccessible(true);
    return field;
  }

  @SuppressWarnings("unchecked")
  private Set<Connection> allConnections() throws Exception {
    return (Set<Connection>) field("allConnections").get(synchronizer);
  }

  private void addIdle(Connection connection) throws Exception {
    allConnections().add(connection);
    returnConnection(connection);
  }

  private void ageIdleConnection(long seconds) throws Exception {
    Queue<?> idleConnections = (Queue<?>) field("idleConnections").get(synchronizer);
    Object idleConnection = idleConnections.peek();
    assertNotNull(idleConnection);
    Field idleSince = idleConnection.getClass().getDeclaredField("idleSinceNanos");
    idleSince.setAccessible(true);
    idleSince.setLong(idleConnection, System.nanoTime() - TimeUnit.SECONDS.toNanos(seconds));
  }

  private Connection borrow() throws Exception {
    Method method = SQLSharedResourceSynchronizer.class.getDeclaredMethod("getConnection");
    method.setAccessible(true);
    return (Connection) method.invoke(synchronizer);
  }

  private void returnConnection(Connection connection) throws Exception {
    Method method = SQLSharedResourceSynchronizer.class.getDeclaredMethod("returnConnection", Connection.class);
    method.setAccessible(true);
    method.invoke(synchronizer, connection);
  }

  private static class TestConnectionData extends DBConnectionData {
    private Type type = Type.MySQL;
    private Connection next = new TestConnection(true, false).proxy;
    private boolean fail;
    private int creations;

    @Override
    public Type getType() {
      return type;
    }

    @Override
    public Connection createConnection() throws SQLException {
      creations++;
      if (fail) {
        throw new SQLException("Connection creation failed");
      }
      return next;
    }
  }

  private static class TestConnection implements InvocationHandler {
    private final Connection proxy = (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(),
                                                                          new Class<?>[] { Connection.class }, this);
    private final boolean valid;
    private final boolean validationFails;
    private boolean closed;
    private boolean closeFails;
    private boolean failQueries;
    private int validations;
    private int validationTimeout;
    private int queries;
    private int commits;
    private int closedStatements;
    private int batchFailures;
    private boolean autoCommit = true;
    private final List<String> statements = new ArrayList<>();
    private final List<Map<String, Object>> rows = new ArrayList<>();
    private final List<Map<Integer, Object>> writes = new ArrayList<>();
    private boolean tableExists = true;
    private boolean versionColumn = true;
    private boolean alterFails;
    private boolean concurrentColumnAddition;
    private int alters;
    private int createErrorCode;

    private TestConnection(boolean valid, boolean validationFails) {
      this.valid = valid;
      this.validationFails = validationFails;
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws SQLException {
      switch (method.getName()) {
        case "isValid":
          validations++;
          validationTimeout = (Integer) args[0];
          if (validationFails) {
            throw new SQLException("Validation failed");
          }
          return valid;
        case "close":
          if (closeFails) {
            throw new SQLException("Close failed");
          }
          closed = true;
          return null;
        case "abort":
          closed = true;
          return null;
        case "isClosed":
          return closed;
        case "setAutoCommit":
          autoCommit = (Boolean) args[0];
          return null;
        case "rollback":
          return null;
        case "commit":
          commits++;
          return null;
        case "prepareStatement":
          if (failQueries) {
            throw new SQLException("Query failed");
          }
          String sql = (String) args[0];
          statements.add(sql);
          Map<Integer, Object> parameters = new HashMap<>();
          return Proxy.newProxyInstance(PreparedStatement.class.getClassLoader(), new Class<?>[] { PreparedStatement.class },
              (statement, statementMethod, statementArgs) -> {
                switch (statementMethod.getName()) {
                  case "setString":
                  case "setLong":
                  case "setInt":
                    parameters.put((Integer) statementArgs[0], statementArgs[1]);
                    return null;
                  case "setBinaryStream":
                    parameters.put((Integer) statementArgs[0], ((InputStream) statementArgs[1]).readAllBytes());
                    return null;
                  case "setQueryTimeout":
                    return null;
                  case "close":
                    closedStatements++;
                    return null;
                  case "execute":
                    if (sql.startsWith("CREATE TABLE") && createErrorCode != 0) {
                      throw new SQLException("Create failed", "", createErrorCode);
                    }
                    if (sql.startsWith("CREATE TABLE") && !tableExists) {
                      tableExists = true;
                      versionColumn = sql.contains("sr_version");
                    } else if (sql.startsWith("ALTER TABLE")) {
                      alters++;
                      versionColumn = !alterFails || concurrentColumnAddition;
                      if (alterFails) {
                        throw new SQLException("Alter failed");
                      }
                      rows.forEach(row -> row.put("sr_version", 0));
                    }
                    return false;
                  case "executeUpdate":
                    writes.add(new HashMap<>(parameters));
                    return 1;
                  case "addBatch":
                    writes.add(new HashMap<>(parameters));
                    return null;
                  case "executeBatch":
                    if (batchFailures > 0) {
                      batchFailures--;
                      throw new SQLException("Concurrent update", "", 1020);
                    }
                    return new int[] { 1 };
                  case "executeQuery":
                    queries++;
                    int[] index = { -1 };
                    boolean[] wasNull = { false };
                    return Proxy.newProxyInstance(ResultSet.class.getClassLoader(), new Class<?>[] { ResultSet.class },
                        (resultSet, resultMethod, resultArgs) -> {
                          switch (resultMethod.getName()) {
                            case "next":
                              return ++index[0] < rows.size();
                            case "getString":
                            case "getLong":
                            case "getBytes":
                            case "getInt":
                              Object value = rows.get(index[0]).get(resultArgs[0]);
                              wasNull[0] = value == null;
                              return value == null && resultMethod.getName().equals("getInt") ? 0 : value;
                            case "wasNull":
                              return wasNull[0];
                            case "getMetaData":
                              String[] columns = versionColumn ? new String[] { "sr_path", "sr_id", "sr_created", "sr_data", "sr_version" }
                                  : new String[] { "sr_path", "sr_id", "sr_created", "sr_data" };
                              return Proxy.newProxyInstance(ResultSetMetaData.class.getClassLoader(),
                                  new Class<?>[] { ResultSetMetaData.class }, (metadata, metadataMethod, metadataArgs) -> {
                                    if (metadataMethod.getName().equals("getColumnCount")) {
                                      return columns.length;
                                    }
                                    if (metadataMethod.getName().equals("getColumnName")) {
                                      return columns[(Integer) metadataArgs[0] - 1];
                                    }
                                    throw new UnsupportedOperationException(metadataMethod.getName());
                                  });
                            case "close":
                              return null;
                            default:
                              throw new UnsupportedOperationException(resultMethod.getName());
                          }
                        });
                  default:
                    throw new UnsupportedOperationException(statementMethod.getName());
                }
              });
        case "hashCode":
          return System.identityHashCode(proxy);
        case "equals":
          return proxy == args[0];
        case "toString":
          return "TestConnection";
        default:
          throw new UnsupportedOperationException(method.getName());
      }
    }
  }
}
