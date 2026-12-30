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
package com.gip.xyna.xnwh.sharedresources.synchronizers.sqlsharedresourcesynchronizer;



import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.apache.log4j.Logger;

import com.gip.xyna.CentralFactoryLogging;
import com.gip.xyna.utils.concurrent.AtomicEnum;
import com.gip.xyna.utils.db.DBConnectionData;
import com.gip.xyna.utils.db.DBConnectionData.DBConnectionDataBuilder;
import com.gip.xyna.utils.db.DBConnectionData.Type;
import com.gip.xyna.utils.db.Parameter;
import com.gip.xyna.utils.db.types.BLOB;
import com.gip.xyna.utils.timing.Duration;
import com.gip.xyna.xnwh.exceptions.XNWH_SharedResourceConcurrentUpdateException;
import com.gip.xyna.xnwh.exceptions.XNWH_SharedResourceInstanceAlreadyExists;
import com.gip.xyna.xnwh.exceptions.XNWH_SharedResourceInstanceDoesNotExist;
import com.gip.xyna.xnwh.sharedresources.SharedResourceDefinition;
import com.gip.xyna.xnwh.sharedresources.SharedResourceInstance;
import com.gip.xyna.xnwh.sharedresources.SharedResourceRequestResult;
import com.gip.xyna.xnwh.sharedresources.SharedResourceSynchronizer;



public class SQLSharedResourceSynchronizer implements SharedResourceSynchronizer {

  private static final Logger logger = CentralFactoryLogging.getLogger(SQLSharedResourceSynchronizer.class);

  private static final Exception NO_CONNECTION_AVAILABLE_EXCEPTION = new RuntimeException("No connection available");
  private static final Exception UPDATE_INTERRUPTED_EXCEPTION = new RuntimeException("Update method returned null");
  private static final Exception UPDATE_MODIFIED_ID_EXCEPTION = new RuntimeException("Update modified instance id");
  private static final String INSERT_VALUE_PLACEHOLDER = "(?, ?, ?, ?, ?),\n";
  private static final String DESC_FORMAT = "SQLSharedResourceSynchronizer - %s - %s - Connections[idle/configured/missing]: %d/%d/%d";
  static final Duration DEFAULT_VALIDATION_IDLE_THRESHOLD = Duration.valueOf("60 s");

  static {
    NO_CONNECTION_AVAILABLE_EXCEPTION.setStackTrace(new StackTraceElement[0]);
  }


  private String INSERT_TEMPLATE;
  private String DELETE_TEMPLATE;
  private String SELECT_TEMPLATE;
  private String SELECT_ALL_TEMPLATE;
  private String UPDATE_STATEMENT;

  private String tableName;
  private String url;
  private String username;
  private String password;
  private int numConnections;
  private int concurrentModificationRetries;
  private Duration connectionTimeout;
  private Duration socketTimeout;
  private int queryTimeoutSeconds;
  private final long validationIdleThresholdNanos;

  private DBConnectionData connectionData;
  private Set<Connection> allConnections;
  private final ConcurrentLinkedQueue<IdleConnection> idleConnections;

  /**
   * number of connections that cannot be used due to some exception.
   * If a connection is requested and there are no idle connections
   * available, a missing connection is recreated.
   */
  private final AtomicInteger missingConnections;

  private final AtomicEnum<State> state;

  private final ExecutorService cleanupExecutor;

  private final Map<Type, Map<SQLErrorType, Integer>> errorCodes = setupErrorCodes();


  private enum State {
    starting, running, stopping, stopped
  }

  private static class IdleConnection {
    private final Connection connection;
    private final long idleSinceNanos;

    private IdleConnection(Connection connection) {
      this.connection = connection;
      this.idleSinceNanos = System.nanoTime();
    }
  }
  
  private enum SQLErrorType {
    uniqueCostraint, changeDuringTransaction
  }

  private static Map<Type, Map<SQLErrorType, Integer>> setupErrorCodes() {
    Map<Type, Map<SQLErrorType, Integer>> result = new HashMap<>();

    Map<SQLErrorType, Integer> codeMap = new HashMap<>();
    codeMap.put(SQLErrorType.uniqueCostraint, 1062);
    codeMap.put(SQLErrorType.changeDuringTransaction, 1020);
    result.put(Type.MARIADB, codeMap);
    result.put(Type.MySQL, codeMap);

    codeMap = new HashMap<>();
    codeMap.put(SQLErrorType.uniqueCostraint, 1);
    codeMap.put(SQLErrorType.changeDuringTransaction, 1555);
    result.put(Type.Oracle, codeMap);

    codeMap = new HashMap<>();
    codeMap.put(SQLErrorType.uniqueCostraint, 23505);
    codeMap.put(SQLErrorType.changeDuringTransaction, 40001);
    result.put(Type.POSTGRESQL, codeMap);

    return result;
  }

  static String createTableStatement(String tableName, Type type) {
    String ifNotExists = type == Type.Oracle ? "" : "IF NOT EXISTS ";
    String createdType = type == Type.Oracle ? "NUMBER(19)" : "BIGINT";
    String dataType;
    if (type == Type.POSTGRESQL) {
      dataType = "BYTEA";
    } else if (type == Type.Oracle) {
      dataType = "BLOB";
    } else {
      dataType = "MEDIUMBLOB";
    }
    String version = "";
    return String.format("CREATE TABLE %s%s (sr_path VARCHAR(128) NOT NULL, sr_id VARCHAR(128) NOT NULL, "
                         + "sr_created %s, sr_data %s, sr_version %s PRIMARY KEY (sr_path, sr_id))",
                         ifNotExists, tableName, createdType, dataType, version);
  }


  public SQLSharedResourceSynchronizer(String tableName, String url, String username, String password, int numConnections,
                                       int concurrentModificationRetries, Duration connectionTimeout, Duration socketTimeout,
                                       Duration validationIdleThreshold) {
    long idleThresholdNanos = validationIdleThreshold.getDuration(TimeUnit.NANOSECONDS);
    if (idleThresholdNanos < 0) {
      throw new IllegalArgumentException("Connection validation idle threshold must not be negative");
    }
    DELETE_TEMPLATE = String.format("DELETE FROM %s WHERE sr_id IN (", tableName);
    INSERT_TEMPLATE = String.format("INSERT INTO %s (sr_path, sr_id, sr_created, sr_data) VALUES\n", tableName);
    INSERT_TEMPLATE = String.format("INSERT INTO %s (sr_path, sr_id, sr_created, sr_data, sr_version) VALUES\n", tableName);
    SELECT_TEMPLATE = String.format("SELECT sr_path, sr_id, sr_created, sr_data, sr_version FROM %s WHERE sr_path = ? AND sr_id IN (", tableName);
    SELECT_ALL_TEMPLATE = String.format("SELECT sr_path, sr_id, sr_created, sr_data, sr_version FROM %s WHERE sr_path = ?", tableName);
    UPDATE_STATEMENT = String.format("UPDATE %s SET sr_data = ?, sr_created = ?, sr_version = ? WHERE sr_path = ? AND sr_id = ?", tableName);

    this.tableName = tableName;
    this.url = url;
    this.username = username;
    this.password = password;
    this.numConnections = numConnections;
    this.concurrentModificationRetries = concurrentModificationRetries;
    this.connectionTimeout = connectionTimeout;
    this.socketTimeout = socketTimeout;
    this.queryTimeoutSeconds = (int) connectionTimeout.getDuration(TimeUnit.SECONDS);
    this.validationIdleThresholdNanos = idleThresholdNanos;

    allConnections = new HashSet<>();
    idleConnections = new ConcurrentLinkedQueue<>();
    missingConnections = new AtomicInteger();
    state = new AtomicEnum<>(State.class, State.stopped);
    cleanupExecutor = Executors.newSingleThreadExecutor();
  }


  @Override
  public void start() {
    if (state.is(State.running)) {
      return;
    }
    if (!state.compareAndSet(State.stopped, State.starting)) {
      if (logger.isWarnEnabled()) {
        logger.warn("rejecting start of " + this + ". Current state is " + state.get());
        return;
      }
    }
    boolean started = false;
    try {
      DBConnectionDataBuilder cdb = DBConnectionData.newDBConnectionData();
      cdb.user(username);
      cdb.password(password);
      cdb.url(url);
      cdb.socketTimeoutInSeconds((int) socketTimeout.getDuration(TimeUnit.SECONDS));
      cdb.connectTimeoutInSeconds((int) connectionTimeout.getDuration(TimeUnit.SECONDS));
      cdb.autoCommit(true);
      connectionData = cdb.build();
      String createTableStatement = createTableStatement(tableName, connectionData.getType());
      try (Connection c = connectionData.createConnection()) {
        try (PreparedStatement stmt = c.prepareStatement(createTableStatement)) {
        ensureTable(c);
      } catch (Exception e) {
        logger.error("Error during table check", e);
        throw new IllegalStateException("Could not initialize shared resource table " + tableName, e);
      }

      Set<Connection> createdConnections = new HashSet<>();
      for (int i = 0; i < numConnections; i++) {
        try {
          Connection con = connectionData.createConnection();
          createdConnections.add(con);
          returnConnection(con);
        } catch (Exception e) {
          missingConnections.incrementAndGet();
          if (logger.isWarnEnabled()) {
            logger.warn("Could not create connection to " + url, e);
          }
        }
      }

      synchronized (allConnections) {
        allConnections.addAll(createdConnections);
      }
      started = true;
    } finally {
      state.set(started ? State.running : State.stopped);
    }
  }


  void ensureTable(Connection connection) throws SQLException {
    boolean postgres = connectionData.getType() == Type.POSTGRESQL;
    String versionType = postgres ? "SMALLINT" : "TINYINT";
    String versionConstraint = postgres ? " CHECK (sr_version BETWEEN -128 AND 127)" : "";
    String versionColumn = versionType + " NOT NULL DEFAULT 0" + versionConstraint;
    String createTableStatement = CREATE_TABLE_STATEMENT.replace("{{BINTYPE}}", postgres ? "BYTEA" : "MEDIUMBLOB")
        .replace("{{VERSIONCOLUMN}}", versionColumn);
    try (PreparedStatement statement = connection.prepareStatement(createTableStatement)) {
      statement.execute();
    }
    if (!hasVersionColumn(connection)) {
      String alter = "ALTER TABLE " + tableName + " ADD COLUMN sr_version " + versionColumn;
      try (PreparedStatement statement = connection.prepareStatement(alter)) {
        statement.execute();
      } catch (SQLException e) {
        // Another factory may have added the column after our check.
        try {
          if (hasVersionColumn(connection)) {
            return;
          }
        } catch (SQLException checkException) {
          e.addSuppressed(checkException);
        }
        throw e;
      }
    }
  }


  private boolean hasVersionColumn(Connection connection) throws SQLException {
    try (PreparedStatement statement = connection.prepareStatement("SELECT * FROM " + tableName + " WHERE 1 = 0");
        ResultSet resultSet = statement.executeQuery()) {
      ResultSetMetaData metadata = resultSet.getMetaData();
      for (int i = 1; i <= metadata.getColumnCount(); i++) {
        if ("sr_version".equalsIgnoreCase(metadata.getColumnName(i))) {
          return true;
        }
      }
      return false;
    }
  }


  @Override
  public void stop() {
    if (state.is(State.stopped)) {
      return;
    }
    if (!state.compareAndSet(State.running, State.stopping)) {
      if (logger.isWarnEnabled()) {
        logger.warn("rejecting stop of " + this + ". Current state is " + state.get());
      }
      return;
    }
    try {
      List<Connection> capturedConnections = new ArrayList<Connection>();
      IdleConnection idleConnection = null;
      do {
        idleConnection = idleConnections.poll();
        if (idleConnection != null) {
          capturedConnections.add(idleConnection.connection);
        }
      } while (idleConnection != null);

      int missingConnectionCount = missingConnections.addAndGet(-numConnections);
      missingConnectionCount = numConnections + missingConnectionCount;
      if (logger.isDebugEnabled()) {
        String format = "Stopping %d connections. Initially captured %d idle connections. %d connections were missing";
        logger.debug(String.format(format, numConnections, capturedConnections.size(), missingConnectionCount));
      }
      for (Connection con : capturedConnections) {
        try {
          con.close();
        } catch (Exception e) {
          if (logger.isWarnEnabled()) {
            logger.warn("Could not close connection " + con, e);
          }
        }
      }


      synchronized (allConnections) {
        allConnections.removeAll(capturedConnections);
        for (Connection c : allConnections) {
          try {
            c.abort(cleanupExecutor);
          } catch (Exception e) {
            if (logger.isErrorEnabled()) {
              logger.error("Could not abort Connection " + c, e);
            }
          }
        }
        allConnections.clear();
      }

      do {
        idleConnection = idleConnections.poll();
      } while (idleConnection != null);

      missingConnections.set(0);
    } finally {
      state.set(State.stopped);
    }
    if (logger.isDebugEnabled()) {
      logger.debug("Stopped " + getInstanceDescription());
    }
  }


  @Override
  public String getInstanceDescription() {
    return String.format(DESC_FORMAT, url, tableName, idleConnections.size(), numConnections, missingConnections.get());
  }


  private Connection getConnection() {
    if (state.get() != State.running) {
      return null;
    }

    Connection result = null;
    IdleConnection idleConnection;
    while ((idleConnection = idleConnections.poll()) != null) {
      result = idleConnection.connection;
      if (System.nanoTime() - idleConnection.idleSinceNanos < validationIdleThresholdNanos) {
        return result;
      }
      try {
        if (result.isValid(Math.max(1, queryTimeoutSeconds))) {
          return result;
        }
        logger.warn("Discarding invalid shared resource database connection");
      } catch (SQLException e) {
        logger.warn("Could not validate shared resource database connection", e);
      }

      boolean closed = false;
      try {
        result.close();
        closed = true;
      } catch (SQLException e) {
        logger.warn("Could not close invalid shared resource database connection", e);
      }
      synchronized (allConnections) {
        if (closed) {
          allConnections.remove(result);
        }
        if (state.get() == State.running) {
          missingConnections.incrementAndGet();
        }
      }
      result = null;
    }
    if (missingConnections.get() <= 0) {
      return null; // there was no free connection and there are no missing connections to replace
    }
    int actualMissingConnections = missingConnections.decrementAndGet();
    if (actualMissingConnections < 0) {
      missingConnections.incrementAndGet();
      return null; // we thought there were missing connections, but some other thread was faster
    }
    try {
      synchronized (allConnections) {
        if (state.get() != State.running) {
          return null;
        }
        result = connectionData.createConnection();
        allConnections.add(result);
      }
      if (logger.isInfoEnabled()) {
        logger.info("Recreated missing connection");
      }
    } catch (Exception e) {
      if (logger.isWarnEnabled()) {
        logger.warn("Could not recreate missing connection", e);
      }
      missingConnections.incrementAndGet();
    }
    return result;
  }


  private <T> Parameter createFullParameter(SharedResourceDefinition<T> resource, List<SharedResourceInstance<T>> data, boolean blobFirst)
      throws IOException {
    Parameter result = new Parameter();
    for (int i = 0; i < data.size(); i++) {
      SharedResourceInstance<T> instance = data.get(i);
      byte[] serializedData = resource.serialize(instance.getValue(), instance.getVersion());
      ByteArrayOutputStream stream = new ByteArrayOutputStream(serializedData.length);
      stream.write(serializedData);
      stream.flush();
      if (blobFirst) {
        result.addParameter(new BLOB(stream));
        result.addParameter(instance.getCreated());
        result.addParameter((int) instance.getVersion());
      }
      result.addParameter(resource.getPath());
      result.addParameter(instance.getId());
      if (!blobFirst) {
        result.addParameter(instance.getCreated());
        result.addParameter(new BLOB(stream));
        result.addParameter((int) instance.getVersion());
      }
    }
    return result;
  }


  @Override
  public <T> SharedResourceRequestResult<T> create(SharedResourceDefinition<T> resource, List<SharedResourceInstance<T>> data) {
    if (data == null || data.isEmpty()) {
      return new SharedResourceRequestResult<T>(true, null, null);
    }
    Connection con = getConnection();
    if (con == null) {
      return new SharedResourceRequestResult<T>(false, NO_CONNECTION_AVAILABLE_EXCEPTION, null);
    }
    try {
      String sql = INSERT_TEMPLATE + INSERT_VALUE_PLACEHOLDER.repeat(data.size());
      sql = sql.substring(0, sql.length() - 2); // remove final ,\n
      try (PreparedStatement ps = con.prepareStatement(sql)) {
        Parameter params = createFullParameter(resource, data, false);
        params.addParameterTo(ps);
        ps.setQueryTimeout(queryTimeoutSeconds);
        ps.executeUpdate();
      }
    } catch (Exception e) {
      Exception exceptionToReturn = e;
      if (e instanceof SQLException) {
        int errorCode = ((SQLException) e).getErrorCode();
        if (isError(errorCode, SQLErrorType.uniqueCostraint)) {
          List<String> ids = data.stream().map(x -> x.getId()).collect(Collectors.toList());
          String idString = String.join(", ", ids);
          exceptionToReturn = new XNWH_SharedResourceInstanceAlreadyExists(resource.getPath(), idString);
        }
      }
      return new SharedResourceRequestResult<T>(false, exceptionToReturn, null);
    } finally {
      returnConnection(con);
    }

    return new SharedResourceRequestResult<T>(true, null, null);
  }


  @Override
  public <T> SharedResourceRequestResult<T> delete(SharedResourceDefinition<T> resource, List<String> ids) {
    if (ids == null || ids.size() == 0) {
      if (logger.isDebugEnabled()) {
        logger.debug("No ids passed to delete request. resource: " + resource.getPath());
      }
      return new SharedResourceRequestResult<T>(true, null, null);
    }

    Connection con = getConnection();
    if (con == null) {
      return new SharedResourceRequestResult<T>(false, NO_CONNECTION_AVAILABLE_EXCEPTION, null);
    }
    try {
      String parameterString = "?, ".repeat(ids.size());
      parameterString = parameterString.substring(0, parameterString.length() - 2);
      String sql = String.format("%s%s)", DELETE_TEMPLATE, parameterString);
      try (PreparedStatement ps = con.prepareStatement(sql)) {
        Parameter params = new Parameter(ids.toArray(new Object[0]));
        params.addParameterTo(ps);
        ps.setQueryTimeout(queryTimeoutSeconds);
        ps.executeUpdate();
      }
    } catch (Exception e) {
      return new SharedResourceRequestResult<T>(false, e, null);
    } finally {
      returnConnection(con);
    }

    return new SharedResourceRequestResult<T>(true, null, null);
  }


  @Override
  public <T> SharedResourceRequestResult<T> read(SharedResourceDefinition<T> resource, List<String> ids) {
    Connection con = getConnection();
    if (con == null) {
      return new SharedResourceRequestResult<T>(false, NO_CONNECTION_AVAILABLE_EXCEPTION, null);
    }
    List<SharedResourceInstance<T>> resources = new ArrayList<SharedResourceInstance<T>>();
    try {
      resources = executeRead(con, resource, ids, false);
    } catch (Exception e) {
      return new SharedResourceRequestResult<T>(false, e, null);
    } finally {
      returnConnection(con);
    }
    return new SharedResourceRequestResult<T>(true, null, resources);
  }


  private <T> List<SharedResourceInstance<T>> executeRead(Connection con, SharedResourceDefinition<T> resource, List<String> ids,
                                                          boolean forUpdate)
      throws Exception {
    if (ids == null || ids.size() == 0) {
      return new ArrayList<>();
    }
    List<SharedResourceInstance<T>> resources = new ArrayList<>();
    String parameter = "?, ".repeat(ids.size());
    parameter = parameter.substring(0, parameter.length() - 2); //remove final ", "
    String sql = String.format("%s%s) %s", SELECT_TEMPLATE, parameter, forUpdate ? "FOR UPDATE" : "");
    try (PreparedStatement ps = con.prepareStatement(sql)) {
      Parameter params = new Parameter(resource.getPath());
      for (String id : ids) {
        params.addParameter(id);
      }
      params.addParameterTo(ps);
      ps.setQueryTimeout(queryTimeoutSeconds);
      try (ResultSet rs = ps.executeQuery()) {
        while (rs.next()) {
          resources.add(readFromResultSet(resource, rs));
        }
      }
    }
    return resources;
  }


  @Override
  public <T> SharedResourceRequestResult<T> readAll(SharedResourceDefinition<T> resource) {
    Connection con = getConnection();
    if (con == null) {
      return new SharedResourceRequestResult<T>(false, NO_CONNECTION_AVAILABLE_EXCEPTION, null);
    }
    List<SharedResourceInstance<T>> resources = new ArrayList<>();
    try {
      try (PreparedStatement ps = con.prepareStatement(SELECT_ALL_TEMPLATE)) {
        ps.setString(1, resource.getPath());
        try (ResultSet rs = ps.executeQuery()) {
          while (rs.next()) {
            resources.add(readFromResultSet(resource, rs));
          }
        }
      }
    } catch (Exception e) {
      return new SharedResourceRequestResult<T>(false, e, null);
    } finally {
      returnConnection(con);
    }
    return new SharedResourceRequestResult<T>(true, null, resources);
  }


  private <T> SharedResourceInstance<T> readFromResultSet(SharedResourceDefinition<T> resource, ResultSet rs) throws SQLException {
    String id = rs.getString("sr_id");
    Long created = rs.getLong("sr_created");
    byte[] data = rs.getBytes("sr_data");
    int version = rs.getInt("sr_version");
    if (rs.wasNull() || version < Byte.MIN_VALUE || version > Byte.MAX_VALUE) {
      throw new SQLException("Invalid shared resource version for " + resource.getPath() + "/" + id);
    }
    SharedResourceInstance<T> instance = resource.deserialize(data, id, created, (byte) version);
    return instance;
  }


  @Override
  public <T> SharedResourceRequestResult<T> update(SharedResourceDefinition<T> resource, List<String> ids,
                                                   Function<SharedResourceInstance<T>, SharedResourceInstance<T>> update) {
    if (ids == null || ids.isEmpty()) {
      return new SharedResourceRequestResult<T>(true, null, null);
    }
    for (int i = 0; i < concurrentModificationRetries; i++) {
      Connection con = getConnection();
      if (con == null) {
        return new SharedResourceRequestResult<T>(false, NO_CONNECTION_AVAILABLE_EXCEPTION, null);
      }
      SharedResourceRequestResult<T> result = updateInternal(resource, ids, update, con);
      if (!result.isSuccess() && result.getException() instanceof XNWH_SharedResourceConcurrentUpdateException) {
        if (logger.isDebugEnabled()) {
          logger.debug("Concurrent update detected. Retrying update. Attempt " + (i + 1));
        }
      } else {
        return result;
      }
    }

    return new SharedResourceRequestResult<T>(false, new XNWH_SharedResourceConcurrentUpdateException(), null);
  }


  private <T> SharedResourceRequestResult<T> updateInternal(SharedResourceDefinition<T> resource, List<String> ids,
                                                            Function<SharedResourceInstance<T>, SharedResourceInstance<T>> update,
                                                            Connection con) {
    List<SharedResourceInstance<T>> resources = new ArrayList<>();
    List<SharedResourceInstance<T>> newInstances = new ArrayList<>();
    try {
      con.setAutoCommit(false);
      resources = executeRead(con, resource, ids, true);
      if (resources.size() != ids.size()) {
        con.setAutoCommit(true);
        List<String> missingIdList = new ArrayList<>(ids);
        missingIdList.removeAll(resources.stream().map(x -> x.getId()).collect(Collectors.toList()));
        String missingIds = String.join(", ", missingIdList);
        XNWH_SharedResourceInstanceDoesNotExist ex;
        ex = new XNWH_SharedResourceInstanceDoesNotExist(resource.getPath(), missingIdList, missingIds);
        return new SharedResourceRequestResult<T>(false, ex, null);
      }
      for (SharedResourceInstance<T> oldInstance : resources) {
        SharedResourceInstance<T> newInstance = update.apply(oldInstance);
        if (newInstance == null) {
          con.setAutoCommit(true);
          return new SharedResourceRequestResult<T>(false, UPDATE_INTERRUPTED_EXCEPTION, null);
        }
        if (!Objects.equals(newInstance.getId(), oldInstance.getId())) {
          con.setAutoCommit(true);
          return new SharedResourceRequestResult<T>(false, UPDATE_MODIFIED_ID_EXCEPTION, null);
        }
        newInstances.add(newInstance);
      }

      try (PreparedStatement ps = con.prepareStatement(UPDATE_STATEMENT)) {
        for (SharedResourceInstance<T> newInstance : newInstances) {
          Parameter params = createFullParameter(resource, List.of(newInstance), true);
          params.addParameterTo(ps);
          ps.addBatch();
        }
        ps.setQueryTimeout(queryTimeoutSeconds);
        ps.executeBatch();
        con.commit();
        con.setAutoCommit(true);
      }
    } catch (Exception e) {
      con = rollbackOrCloseConnection(con);
      if (e instanceof SQLException) {
        int errorCode = ((SQLException) e).getErrorCode();
        if (isError(errorCode, SQLErrorType.changeDuringTransaction)) {
          return new SharedResourceRequestResult<T>(false, new XNWH_SharedResourceConcurrentUpdateException(e), null);
        }
      }
      return new SharedResourceRequestResult<T>(false, e, null);
    } finally {
      if (con != null) {
        returnConnection(con);
      }
    }

    return new SharedResourceRequestResult<T>(true, null, null);
  }


  private boolean isError(int errorCode, SQLErrorType type) {
    Map<SQLErrorType, Integer> errorCodeMap = errorCodes.get(connectionData.getType());
    if(errorCodeMap != null && errorCodeMap.containsKey(type)) {
      int uniqueConstraintErrorCode = errorCodeMap.get(type);
      return errorCode == uniqueConstraintErrorCode;
    }
    return false;
  }


  private Connection rollbackOrCloseConnection(Connection con) {
    Connection result = con;
    try {
      con.rollback();
      con.setAutoCommit(true);
      if (logger.isDebugEnabled()) {
        logger.debug("Successfully rolled back connection " + con);
      }
      return result;
    } catch (Exception e) {
      try {
        con.close();
      } catch (Exception e1) {
        if (state.get() == State.running) {
          int totalMissingConnections = missingConnections.incrementAndGet();
          if (logger.isWarnEnabled()) {
            logger.warn("Could not close connection " + e + " - new total of missing connections: " + totalMissingConnections, e1);
          }
        } else {
          if (logger.isDebugEnabled()) {
            logger.debug("Could not close connection " + con + " but synchronizer is no longer running.", e);
          }
        }
      }
    }

    return result;
  }

  private void returnConnection(Connection con) {
    if(con == null) {
      return;
    }
    try {
      if(con.isClosed()) {
        missingConnections.incrementAndGet();
      } else {
        idleConnections.add(new IdleConnection(con));
      }
    } catch (Exception e) {
      missingConnections.incrementAndGet();
    }

  }
}
