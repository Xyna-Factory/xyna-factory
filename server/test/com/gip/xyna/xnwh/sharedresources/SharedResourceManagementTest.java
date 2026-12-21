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
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.gip.xyna.xnwh.sharedresources;

import static org.junit.Assert.assertThrows;

import java.io.ByteArrayOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.lang.reflect.Method;
import java.lang.reflect.InvocationTargetException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;

import com.gip.xyna.FutureExecution;
import com.gip.xyna.XynaFactory;
import com.gip.xyna.XynaFactoryBase;
import com.gip.xyna.utils.exceptions.XynaException;
import com.gip.xyna.xmcp.xfcli.generated.Migratesharedresourceversion;
import com.gip.xyna.xmcp.xfcli.generated.Configuresharedresourcetype;
import com.gip.xyna.xmcp.xfcli.generated.Listsharedresourcetypes;
import com.gip.xyna.xmcp.xfcli.impl.ConfiguresharedresourcetypeImpl;
import com.gip.xyna.xmcp.xfcli.impl.ListsharedresourcetypesImpl;
import com.gip.xyna.xmcp.xfcli.impl.MigratesharedresourceversionImpl;
import com.gip.xyna.xnwh.exceptions.XNWH_SharedResourceConcurrentUpdateException;
import com.gip.xyna.xnwh.exceptions.XNWH_SharedResourceInstanceDoesNotExist;
import com.gip.xyna.xnwh.sharedresources.VersionedSharedResourceDefinitionTest.CurrentValue;
import com.gip.xyna.xnwh.sharedresources.VersionedSharedResourceDefinitionTest.PreviousValue;
import com.gip.xyna.xprc.xsched.CapacityInformation;
import com.gip.xyna.xprc.xsched.CapacityManagement.State;
import com.gip.xyna.xprc.xsched.capacities.CMSharedResource;
import com.gip.xyna.xprc.xsched.capacities.CMSharedResource.SharedResourceCapacity;

import junit.framework.TestCase;

public class SharedResourceManagementTest extends TestCase {

  private XynaFactoryBase originalFactory;
  private SharedResourceManagement management;
  private TestStorage storage;
  private final Map<String, String> environment = new HashMap<>();

  @Override
  protected void setUp() throws Exception {
    originalFactory = XynaFactory.getInstance();
    FutureExecution future = new FutureExecution("shared resource test");
    XynaFactoryBase factory = (XynaFactoryBase) Proxy.newProxyInstance(XynaFactoryBase.class.getClassLoader(),
        new Class<?>[] { XynaFactoryBase.class }, (proxy, method, args) -> {
          if (method.getName().equals("getFutureExecution")) {
            return future;
          }
          if (method.getName().equals("isStartingUp")) {
            return true;
          }
          if (method.getName().equals("addComponentToBeInitializedLater")) {
            return null;
          }
          throw new UnsupportedOperationException(method.getName());
        });
    XynaFactory.setInstance(factory);
    management = new TestManagement();
    storage = new TestStorage();
    field("sharedResourceTypeStorage").set(management, storage);
    Map<String, SharedResourceSynchronizer> synchronizers = synchronizers();
    synchronizers.put("sql", new NoSynchronizerConfiguredSharedResourceSynchronizer());
    synchronizers.put("other", new NoSynchronizerConfiguredSharedResourceSynchronizer());
    management.configureSharedResourceType("test", "sql", false);
  }

  @Override
  protected void tearDown() {
    XynaFactory.setInstance(originalFactory);
  }

  public void testModePersistsAndAppearsInListing() {
    assertTrue(management.isSharedResourceCompatibilityModeEnabled("test"));

    management.setSharedResourceCompatibilityMode("test", false);

    assertFalse(management.isSharedResourceCompatibilityModeEnabled("test"));
    SharedResourceTypeStorable persisted = storage.types.get("test");
    assertFalse(persisted.isCompatibilityModeEnabled());
    assertEquals("sql", persisted.getSynchronizerInstanceIdentifier());
    assertFalse(management.listSharedResourceTypes().get(0).isCompatibilityModeEnabled());
  }

  public void testEnvironmentReferenceSurvivesReconfigurationAndResolvesAgainOnRestore() throws Exception {
    environment.put("MODE", "off");
    management.configureSharedResourceCompatibilityMode("test", null, "MODE");
    assertFalse(management.isSharedResourceCompatibilityModeEnabled("test"));
    assertEquals("MODE", storage.types.get("test").getCompatibilityModeEnv());
    management.configureSharedResourceType("test", "other", false);
    assertEquals("MODE", management.listSharedResourceTypes().get(0).getCompatibilityModeEnv());

    environment.put("MODE", "on");
    assertFalse(management.isSharedResourceCompatibilityModeEnabled("test"));
    restoreType(storage.types.get("test"));
    assertTrue(management.isSharedResourceCompatibilityModeEnabled("test"));
    assertEquals("MODE", management.listSharedResourceTypes().get(0).getCompatibilityModeEnv());

    management.setSharedResourceCompatibilityMode("test", false);
    assertNull(storage.types.get("test").getCompatibilityModeEnv());
    assertNull(management.listSharedResourceTypes().get(0).getCompatibilityModeEnv());
    environment.remove("MODE");
    restoreType(storage.types.get("test"));
    assertFalse(management.isSharedResourceCompatibilityModeEnabled("test"));
  }

  public void testInvalidEnvironmentAndPersistenceFailureDoNotPublishChanges() throws Exception {
    for (String value : List.of("", "true", "OFF")) {
      environment.put("MODE", value);
      assertThrows(IllegalArgumentException.class,
          () -> management.configureSharedResourceCompatibilityMode("test", null, "MODE"));
    }
    environment.remove("MODE");
    assertThrows(IllegalArgumentException.class,
        () -> management.configureSharedResourceCompatibilityMode("test", null, "MODE"));
    assertTrue(management.isSharedResourceCompatibilityModeEnabled("test"));
    assertNull(storage.types.get("test").getCompatibilityModeEnv());

    SharedResourceTypeStorable stored = new SharedResourceTypeStorable("test", "sql", false);
    stored.setCompatibilityModeEnv("MODE");
    InvocationTargetException failure = assertThrows(InvocationTargetException.class, () -> restoreType(stored));
    assertTrue(failure.getCause() instanceof IllegalArgumentException);
    assertTrue(management.isSharedResourceCompatibilityModeEnabled("test"));

    environment.put("MODE", "off");
    storage.failWrites = true;
    assertThrows(IllegalStateException.class,
        () -> management.configureSharedResourceCompatibilityMode("test", null, "MODE"));
    assertTrue(management.isSharedResourceCompatibilityModeEnabled("test"));
    assertNull(management.listSharedResourceTypes().get(0).getCompatibilityModeEnv());
  }

  public void testDeletionClearsEnvironmentEvenWhenVariableIsUnavailable() {
    environment.put("MODE", "off");
    management.configureSharedResourceCompatibilityMode("test", null, "MODE");
    environment.remove("MODE");
    management.configureSharedResourceType("test", null, false);
    assertNull(management.listSharedResourceTypes().get(0).getCompatibilityModeEnv());
    assertFalse(storage.types.containsKey("test"));
    management.configureSharedResourceType("test", "sql", false);
    assertTrue(management.isSharedResourceCompatibilityModeEnabled("test"));
  }

  public void testCompatibilityCliSupportsModeOnlyAndEnvironmentAndListsVersions() throws Exception {
    registerVersioned();
    Configuresharedresourcetype payload = parseConfigureCommand("-resourceType", "test", "-compatibilityMode", "off");
    String output = executeConfigureCommand(payload);
    assertTrue(output.contains("synchronizer 'sql', compatibility mode: off"));
    assertTrue(output.endsWith("SUCCESS"));
    assertFalse(management.isSharedResourceCompatibilityModeEnabled("test"));

    payload = parseConfigureCommand("-resourceType", "test", "-compatibilityModeEnv", "MODE");
    environment.put("MODE", "on");
    assertTrue(executeConfigureCommand(payload).contains("(environment: MODE)"));
    assertTrue(management.isSharedResourceCompatibilityModeEnabled("test"));
    assertEquals("MODE", storage.types.get("test").getCompatibilityModeEnv());

    String listing = executeListCommand();
    assertTrue(listing.contains("current factory"));
    assertTrue(listing.contains("compatibility mode: enabled (environment: MODE), previous version: 0, current version: 1"));
  }

  public void testListingOmitsCompatibilityForUnconfiguredTypes() throws Exception {
    management.addSharedResource("unconfigured", (old, next, copy, mode) -> { });
    String listing = executeListCommand();
    assertTrue(listing.contains("unconfigured - no synchronizer configured, unversioned\n"));
    assertTrue(listing.contains("test - synchronizer: sql, compatibility mode: enabled, unversioned\n"));
  }

  public void testCompatibilityCliRejectsInvalidCombinationsAndUnconfiguredTypes() throws Exception {
    Configuresharedresourcetype payload = new Configuresharedresourcetype();
    payload.setResourceType("test");
    payload.setCompatibilityMode("invalid");
    assertTrue(executeConfigureCommand(payload).endsWith("GENERAL_ERROR"));
    payload.setCompatibilityMode("off");
    payload.setCompatibilityModeEnv("MODE");
    assertTrue(executeConfigureCommand(payload).contains("not both"));
    payload.setCompatibilityModeEnv(null);
    assertTrue(executeConfigureCommand(parseConfigureCommand("-resourceType", "test", "-compatibilityMode", "off", "-d"))
        .contains("cannot be combined"));
    assertTrue(executeConfigureCommand(parseConfigureCommand("-resourceType", "test", "-compatibilityMode", "off", "-c"))
        .endsWith("GENERAL_ERROR"));
    payload.setResourceType("unknown");
    assertTrue(executeConfigureCommand(payload).contains("Unknown shared resource type"));
    management.addSharedResource("unconfigured", (old, next, copy, mode) -> { });
    payload.setResourceType("unconfigured");
    assertTrue(executeConfigureCommand(payload).contains("No SharedResourceSynchronizer configured"));
    payload.setResourceType("test");
    environment.remove("MODE");
    payload.setCompatibilityMode(null);
    payload.setCompatibilityModeEnv("MODE");
    assertTrue(executeConfigureCommand(payload).endsWith("GENERAL_ERROR"));
    assertTrue(management.isSharedResourceCompatibilityModeEnabled("test"));
  }

  public void testCompatibilityCliConfiguresSynchronizerAndModeTogether() throws Exception {
    Configuresharedresourcetype payload = parseConfigureCommand("-resourceType", "test", "-synchronizerInstanceName", "other",
                                                               "-compatibilityMode", "off");
    assertTrue(executeConfigureCommand(payload).endsWith("SUCCESS"));
    assertEquals("other", storage.types.get("test").getSynchronizerInstanceIdentifier());
    assertFalse(storage.types.get("test").isCompatibilityModeEnabled());
  }

  private String executeListCommand() throws Exception {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    new ListsharedresourcetypesImpl() {
      @Override
      protected SharedResourceManagement getSharedResourceManagement() {
        return management;
      }
    }.execute(bytes, new Listsharedresourcetypes());
    return bytes.toString(StandardCharsets.UTF_8.name());
  }

  private void restoreType(SharedResourceTypeStorable type) throws Exception {
    Method restore = SharedResourceManagement.class.getDeclaredMethod("restoreSharedResourceType", SharedResourceTypeStorable.class);
    restore.setAccessible(true);
    restore.invoke(management, type);
  }

  private String executeConfigureCommand(Configuresharedresourcetype payload) throws XynaException {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    new ConfiguresharedresourcetypeImpl() {
      @Override
      protected SharedResourceManagement getSharedResourceManagement() {
        return management;
      }
    }.execute(bytes, payload);
    return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
  }

  private Configuresharedresourcetype parseConfigureCommand(String... args) throws Exception {
    class ParsedCommand extends Configuresharedresourcetype {
      private void parseOptions() throws org.apache.commons.cli.ParseException {
        setFieldsByParsedOptions(new org.apache.commons.cli.GnuParser().parse(getAllOptions(), args).getOptions());
      }
    }
    ParsedCommand payload = new ParsedCommand();
    payload.parseOptions();
    return payload;
  }

  public void testPersistenceFailureDoesNotPublishModeChange() {
    storage.failWrites = true;

    assertThrows(IllegalStateException.class, () -> management.setSharedResourceCompatibilityMode("test", false));

    assertTrue(management.isSharedResourceCompatibilityModeEnabled("test"));
    assertTrue(storage.types.get("test").isCompatibilityModeEnabled());
  }

  public void testReconfigurationPreservesModeAndRemovalResetsIt() {
    management.setSharedResourceCompatibilityMode("test", false);
    management.configureSharedResourceType("test", "other", false);

    assertFalse(management.isSharedResourceCompatibilityModeEnabled("test"));
    assertFalse(storage.types.get("test").isCompatibilityModeEnabled());
    assertEquals("other", storage.types.get("test").getSynchronizerInstanceIdentifier());

    management.configureSharedResourceType("test", null, false);
    assertFalse(storage.types.containsKey("test"));
    assertTrue(management.isSharedResourceCompatibilityModeEnabled("test"));
    management.configureSharedResourceType("test", "sql", false);
    assertTrue(storage.types.get("test").isCompatibilityModeEnabled());
  }

  public void testCapacityCopyUsesResolvedTargetModeBeforeItIsPublished() throws Exception {
    String type = CMSharedResource.XYNA_CAP_SR_DEF.getPath();
    List<Boolean> receivedModes = new ArrayList<>();
    List<Boolean> publishedModes = new ArrayList<>();
    management.addSharedResource(CMSharedResource.XYNA_CAP_SR_DEF, (from, to, copy, mode) -> {
      assertTrue(copy);
      receivedModes.add(mode);
      publishedModes.add(management.isSharedResourceCompatibilityModeEnabled(type));
      SharedResourceRequestResult<SharedResourceCapacity> result = CMSharedResource.copyCapacitiesTo(to,
          List.of(new CapacityInformation("first", 5, 0, State.ACTIVE, false),
                  new CapacityInformation("second", 3, 0, State.DISABLED, false)), mode);
      assertTrue(String.valueOf(result.getException()), result.isSuccess());
    });

    SharedResourcePortalTest.MemorySynchronizer current = new SharedResourcePortalTest.MemorySynchronizer();
    SharedResourcePortalTest.MemorySynchronizer previous = new SharedResourcePortalTest.MemorySynchronizer();
    SharedResourcePortalTest.MemorySynchronizer environmentCurrent = new SharedResourcePortalTest.MemorySynchronizer();
    SharedResourcePortalTest.MemorySynchronizer environmentPrevious = new SharedResourcePortalTest.MemorySynchronizer();
    synchronizers().put("current", current);
    synchronizers().put("previous", previous);
    synchronizers().put("environmentCurrent", environmentCurrent);
    synchronizers().put("environmentPrevious", environmentPrevious);

    management.configureSharedResourceType(type, "current", true, false, null);
    assertCopiedCapacities(current, (byte) 1);
    management.configureSharedResourceType(type, "previous", true, true, null);
    assertCopiedCapacities(previous, (byte) 0);
    environment.put("CAPACITY_MODE", "off");
    management.configureSharedResourceType(type, "environmentCurrent", true, null, "CAPACITY_MODE");
    assertCopiedCapacities(environmentCurrent, (byte) 1);
    environment.put("CAPACITY_MODE", "on");
    management.configureSharedResourceType(type, "environmentPrevious", true);
    assertCopiedCapacities(environmentPrevious, (byte) 0);

    assertEquals(List.of(false, true, false, true), receivedModes);
    assertEquals(List.of(true, false, true, false), publishedModes);
  }

  public void testCapacityCopyPreservesLocalFlag() {
    SharedResourcePortalTest.MemorySynchronizer synchronizer = new SharedResourcePortalTest.MemorySynchronizer();
    SharedResourceRequestResult<SharedResourceCapacity> result = CMSharedResource.copyCapacitiesTo(synchronizer,
        List.of(new CapacityInformation("local", 5, 0, State.ACTIVE, true)), false);
    assertTrue(String.valueOf(result.getException()), result.isSuccess());
    SharedResourceRequestResult<SharedResourceCapacity> read =
        synchronizer.read(CMSharedResource.XYNA_CAP_SR_DEF, List.of("local"));
    assertTrue(String.valueOf(read.getException()), read.isSuccess());
    assertTrue(read.getResources().get(0).getValue().local);
  }

  private void assertCopiedCapacities(SharedResourceSynchronizer synchronizer, byte expectedVersion) {
    SharedResourceRequestResult<SharedResourceCapacity> result =
        synchronizer.read(CMSharedResource.XYNA_CAP_SR_DEF, List.of("first", "second"));
    assertTrue(String.valueOf(result.getException()), result.isSuccess());
    assertEquals(2, result.getResources().size());
    SharedResourceInstance<SharedResourceCapacity> first = result.getResources().get(0);
    SharedResourceInstance<SharedResourceCapacity> second = result.getResources().get(1);
    assertEquals(expectedVersion, first.getVersion());
    assertEquals(expectedVersion, second.getVersion());
    assertEquals("first", first.getId());
    assertEquals(5, first.getValue().cardinality);
    assertEquals("ACTIVE", first.getValue().stateString);
    assertFalse(first.getValue().local);
    assertEquals("second", second.getId());
    assertEquals(3, second.getValue().cardinality);
    assertEquals("DISABLED", second.getValue().stateString);
    assertEquals(first.getCreated(), second.getCreated());
    assertNotNull(first.getCreated());
  }

  public void testRejectsUnknownTypesAndUnavailableSynchronizers() throws Exception {
    assertThrows(IllegalArgumentException.class, () -> management.isSharedResourceCompatibilityModeEnabled("unknown"));
    assertThrows(IllegalArgumentException.class, () -> management.setSharedResourceCompatibilityMode("unknown", false));

    management.addSharedResource("unconfigured", (oldSynchronizer, newSynchronizer, copy, mode) -> { });
    assertThrows(IllegalStateException.class, () -> management.setSharedResourceCompatibilityMode("unconfigured", false));

    synchronizers().remove("sql");
    assertThrows(IllegalStateException.class, () -> management.setSharedResourceCompatibilityMode("test", false));
  }

  public void testMigrationPreservesLatestValuesMetadataAndOtherTypesAndIsIdempotent() throws Exception {
    VersionedSharedResourceDefinition<String> definition = registerVersioned();
    MigrationSynchronizer synchronizer = migrationSynchronizer();
    synchronizer.create(definition, List.of(new SharedResourceInstance<>("previous", 42L, "old", (byte) 0),
                                            new SharedResourceInstance<>("current", 43L, "current", (byte) 1)));
    SharedResourceDefinition<String> other = new KryoSerializedSharedResourceDefinition<>("other-type", (byte) 0, String.class);
    synchronizer.create(other, List.of(new SharedResourceInstance<>("other", 44L, "untouched")));
    synchronizer.duringUpdate = id -> synchronizer.create(definition,
        List.of(new SharedResourceInstance<>(id, 42L, "concurrent", (byte) 0)));

    SharedResourceVersionMigrationResult result = management.migrateSharedResourceVersion("test");

    assertTrue(result.isSuccess());
    assertEquals(1, result.getMigrated());
    assertEquals(1, result.getAlreadyCurrent());
    assertTrue(management.isSharedResourceCompatibilityModeEnabled("test"));
    SharedResourceInstance<String> migrated = synchronizer.read(definition, List.of("previous")).getResources().get(0);
    assertEquals("concurrent", migrated.getValue());
    assertEquals(Long.valueOf(42L), migrated.getCreated());
    assertEquals(1, migrated.getVersion());
    assertEquals(0, synchronizer.read(other, List.of("other")).getResources().get(0).getVersion());

    SharedResourceVersionMigrationResult rerun = management.migrateSharedResourceVersion("test");
    assertTrue(rerun.isSuccess());
    assertEquals(0, rerun.getMigrated());
    assertEquals(2, rerun.getAlreadyCurrent());
    assertEquals(1, synchronizer.updateCalls);
  }

  public void testMigrationCountsDeletionConcurrentUpgradeAndRetriedCallbacksOnce() throws Exception {
    VersionedSharedResourceDefinition<String> definition = registerVersioned();
    MigrationSynchronizer synchronizer = migrationSynchronizer();
    synchronizer.create(definition, List.of(new SharedResourceInstance<>("deleted", 42L, "value"),
                                            new SharedResourceInstance<>("upgraded", 42L, "value"),
                                            new SharedResourceInstance<>("retried", 42L, "value")));
    synchronizer.retryId = "retried";
    synchronizer.duringUpdate = id -> {
      if (id.equals("deleted")) {
        synchronizer.delete(definition, List.of(id));
      } else {
        synchronizer.create(definition, List.of(new SharedResourceInstance<>(id, 42L, "concurrent", (byte) 1)));
      }
    };

    SharedResourceVersionMigrationResult result = management.migrateSharedResourceVersion("test");

    assertTrue(result.isSuccess());
    assertEquals(0, result.getMigrated());
    assertEquals(2, result.getAlreadyCurrent());
    assertEquals(1, result.getSkipped());
    assertEquals(2, result.getVerifiedCurrent());
    assertEquals("concurrent", synchronizer.read(definition, List.of("retried")).getResources().get(0).getValue());
  }

  public void testMigrationConvertsPreviousJavaTypeWithoutLosingAllocationData() throws Exception {
    VersionedSharedResourceDefinition<CurrentValue> definition = VersionedSharedResourceDefinitionTest.convertingDefinition("test");
    management.addSharedResource(definition, (old, next, copy, mode) -> { });
    MigrationSynchronizer synchronizer = migrationSynchronizer();
    PreviousValue previous = new PreviousValue("global", Map.of(7L, 2, 8L, 3));
    CurrentValue current = new CurrentValue("local", Map.of(9L, 4), true);
    synchronizer.create(VersionedSharedResourceDefinitionTest.previousDefinition("test"),
                        List.of(new SharedResourceInstance<>("previous", 42L, previous)));
    synchronizer.create(definition, List.of(new SharedResourceInstance<>("current", 43L, current, (byte) 1)));

    SharedResourceVersionMigrationResult result = management.migrateSharedResourceVersion("test");

    assertTrue(result.isSuccess());
    assertEquals(1, result.getMigrated());
    assertEquals(1, result.getAlreadyCurrent());
    assertTrue(management.isSharedResourceCompatibilityModeEnabled("test"));
    SharedResourceInstance<CurrentValue> migrated = synchronizer.read(definition, List.of("previous")).getResources().get(0);
    assertEquals("previous", migrated.getId());
    assertEquals(Long.valueOf(42L), migrated.getCreated());
    assertEquals(1, migrated.getVersion());
    assertEquals(previous.name, migrated.getValue().name);
    assertEquals(previous.allocations, migrated.getValue().allocations);
    assertFalse(migrated.getValue().local);
    CurrentValue preserved = synchronizer.read(definition, List.of("current")).getResources().get(0).getValue();
    assertEquals(current.allocations, preserved.allocations);
    assertTrue(preserved.local);
    SharedResourceVersionMigrationResult rerun = management.migrateSharedResourceVersion("test");
    assertTrue(rerun.isSuccess());
    assertEquals(0, rerun.getMigrated());
  }

  public void testMigrationReportsPartialFailuresAndResumes() throws Exception {
    VersionedSharedResourceDefinition<String> definition = registerVersioned();
    MigrationSynchronizer synchronizer = migrationSynchronizer();
    synchronizer.create(definition, List.of(new SharedResourceInstance<>("good", 42L, "value"),
                                            new SharedResourceInstance<>("failed", 42L, "value")));
    synchronizer.failedIds.add("failed");

    SharedResourceVersionMigrationResult result = management.migrateSharedResourceVersion("test");

    assertFalse(result.isSuccess());
    assertEquals(1, result.getMigrated());
    assertEquals(1, result.getFailures().size());
    assertTrue(result.getFailures().get("failed") instanceof XNWH_SharedResourceConcurrentUpdateException);
    assertEquals(1, result.getRemainingPrevious());
    synchronizer.failedIds.clear();
    SharedResourceVersionMigrationResult rerun = management.migrateSharedResourceVersion("test");
    assertTrue(rerun.isSuccess());
    assertEquals(1, rerun.getMigrated());
    assertEquals(1, rerun.getAlreadyCurrent());
  }

  public void testFinalSnapshotDetectsConcurrentPreviousFormatCreation() throws Exception {
    VersionedSharedResourceDefinition<String> definition = registerVersioned();
    MigrationSynchronizer synchronizer = migrationSynchronizer();
    synchronizer.create(definition, List.of(new SharedResourceInstance<>("initial", 42L, "value")));
    synchronizer.beforeVerification = () -> synchronizer.create(definition,
        List.of(new SharedResourceInstance<>("new", 43L, "concurrent")));

    SharedResourceVersionMigrationResult result = management.migrateSharedResourceVersion("test");

    assertFalse(result.isSuccess());
    assertEquals(1, result.getMigrated());
    assertEquals(1, result.getRemainingPrevious());
  }

  public void testMigrationRejectsUnknownUnversionedUnavailableAndUnsafeResources() throws Exception {
    assertThrows(IllegalArgumentException.class, () -> management.migrateSharedResourceVersion("unknown"));
    management.addSharedResource(new KryoSerializedSharedResourceDefinition<>("legacy", (byte) 0, String.class),
                                 (old, next, copy, mode) -> { });
    assertThrows(IllegalArgumentException.class, () -> management.migrateSharedResourceVersion("legacy"));
    VersionedSharedResourceDefinition<String> definition = registerVersioned();
    assertThrows(IllegalStateException.class, () -> management.migrateSharedResourceVersion("test"));
    assertThrows(IllegalArgumentException.class, () -> management.addSharedResource(
        new KryoSerializedSharedResourceDefinition<>("test", (byte) 0, String.class), (old, next, copy, mode) -> { }));
    management.configureSharedResourceType(definition.getPath(), null, false);
    assertThrows(IllegalStateException.class, () -> management.migrateSharedResourceVersion("test"));
  }

  public void testEnumerationAndVerificationFailuresAreExplicit() throws Exception {
    VersionedSharedResourceDefinition<String> definition = registerVersioned();
    MigrationSynchronizer synchronizer = migrationSynchronizer();
    synchronizer.create(definition, List.of(new SharedResourceInstance<>("id", 42L, "value")));
    synchronizer.enumerationFails = true;
    assertThrows(IllegalStateException.class, () -> management.migrateSharedResourceVersion("test"));
    assertEquals(0, synchronizer.updateCalls);

    synchronizer.enumerationFails = false;
    synchronizer.readAllCalls = 0;
    synchronizer.verificationFails = true;
    SharedResourceVersionMigrationResult result = management.migrateSharedResourceVersion("test");
    assertFalse(result.isSuccess());
    assertEquals(1, result.getMigrated());
    assertNotNull(result.getVerificationFailure());
  }

  public void testConfigurationChangesInvalidateVerification() throws Exception {
    VersionedSharedResourceDefinition<String> definition = registerVersioned();
    MigrationSynchronizer synchronizer = migrationSynchronizer();
    synchronizer.create(definition, List.of(new SharedResourceInstance<>("id", 42L, "value")));
    synchronizer.duringUpdate = id -> management.configureSharedResourceType("test", "other", false);

    SharedResourceVersionMigrationResult result = management.migrateSharedResourceVersion("test");

    assertFalse(result.isSuccess());
    assertTrue(result.getVerificationFailure().getMessage().contains("configuration changed"));
  }

  public void testMigrationRejectsCorruptDataBeforeWritingAnyRecord() throws Exception {
    VersionedSharedResourceDefinition<String> definition = registerVersioned();
    MigrationSynchronizer synchronizer = migrationSynchronizer();
    synchronizer.create(definition, List.of(new SharedResourceInstance<>("valid", 42L, "value")));
    SharedResourceDefinition<String> corruptWriter = new SharedResourceDefinition<String>("test") {
      public byte[] serialize(String value, byte version) {
        assertEquals(0, version);
        return new byte[0];
      }

      public SharedResourceInstance<String> deserialize(byte[] value, String id, Long created, byte version) {
        throw new UnsupportedOperationException();
      }
    };
    synchronizer.create(corruptWriter, List.of(new SharedResourceInstance<>("corrupt", 42L, "value")));

    assertThrows(com.esotericsoftware.kryo.KryoException.class, () -> management.migrateSharedResourceVersion("test"));

    assertEquals(0, synchronizer.updateCalls);
  }

  public void testCliReportsVerifiedPassCountsAndExplicitCompletionScope() throws Exception {
    VersionedSharedResourceDefinition<String> definition = registerVersioned();
    MigrationSynchronizer synchronizer = migrationSynchronizer();
    synchronizer.create(definition, List.of(new SharedResourceInstance<>("id", 42L, "value")));

    String output = executeMigrationCommand("test");

    assertTrue(output.contains("Migrated: 1, already-current: 0, skipped (deleted): 0, failed: 0"));
    assertTrue(output.contains("Final snapshot: 1 current-format records; 0 previous-format records remaining."));
    assertTrue(output.contains("does not certify cluster-wide completion"));
    assertTrue(output.endsWith("SUCCESS"));
  }

  public void testCliReturnsFailureForPartialMigrationAndInvalidRequests() throws Exception {
    VersionedSharedResourceDefinition<String> definition = registerVersioned();
    MigrationSynchronizer synchronizer = migrationSynchronizer();
    synchronizer.create(definition, List.of(new SharedResourceInstance<>("failed", 42L, "value")));
    synchronizer.failedIds.add("failed");

    String partial = executeMigrationCommand("test");
    assertTrue(partial.contains("failed: 1"));
    assertTrue(partial.contains("Failed record 'failed'"));
    assertTrue(partial.endsWith("GENERAL_ERROR"));
    String unknown = executeMigrationCommand("unknown");
    assertTrue(unknown.contains("Unknown shared resource type"));
    assertTrue(unknown.endsWith("GENERAL_ERROR"));
    synchronizer.failedIds.clear();
    synchronizer.readAllCalls = 0;
    synchronizer.verificationFails = true;
    String unverified = executeMigrationCommand("test");
    assertTrue(unverified.contains("Snapshot verification failed"));
    assertTrue(unverified.endsWith("GENERAL_ERROR"));
  }

  private String executeMigrationCommand(String type) throws XynaException {
    Migratesharedresourceversion payload = new Migratesharedresourceversion();
    payload.setResourceType(type);
    ByteArrayOutputStream output = new ByteArrayOutputStream();
    new MigratesharedresourceversionImpl() {
      @Override
      protected SharedResourceManagement getSharedResourceManagement() {
        return management;
      }
    }.execute(output, payload);
    return new String(output.toByteArray(), StandardCharsets.UTF_8);
  }

  private VersionedSharedResourceDefinition<String> registerVersioned() {
    VersionedSharedResourceDefinition<String> definition = new VersionedSharedResourceDefinition<>(
        (byte) 0, new KryoSerializedSharedResourceDefinition<>("test", (byte) 0, String.class),
        (byte) 1, new KryoSerializedSharedResourceDefinition<>("test", (byte) 1, String.class));
    management.addSharedResource(definition, (old, next, copy, mode) -> { });
    return definition;
  }

  private MigrationSynchronizer migrationSynchronizer() throws Exception {
    MigrationSynchronizer synchronizer = new MigrationSynchronizer();
    synchronizers().put("sql", synchronizer);
    return synchronizer;
  }

  private Field field(String name) throws Exception {
    Field field = SharedResourceManagement.class.getDeclaredField(name);
    field.setAccessible(true);
    return field;
  }

  @SuppressWarnings("unchecked")
  private Map<String, SharedResourceSynchronizer> synchronizers() throws Exception {
    return (Map<String, SharedResourceSynchronizer>) field("synchronizerInstances").get(management);
  }

  private class TestManagement extends SharedResourceManagement {
    private TestManagement() throws XynaException {
      super();
    }

    @Override
    protected void init() {
    }

    @Override
    protected String getEnvironmentVariable(String name) {
      return environment.get(name);
    }
  }

  private static class TestStorage extends SharedResourceTypeStorage {
    private final Map<String, SharedResourceTypeStorable> types = new HashMap<>();
    private boolean failWrites;

    @Override
    public void storeType(String type, String synchronizer, boolean compatibilityMode, String compatibilityModeEnv) {
      if (failWrites) {
        throw new IllegalStateException("Persistence unavailable");
      }
      if (synchronizer == null) {
        types.remove(type);
      } else {
        SharedResourceTypeStorable storable = new SharedResourceTypeStorable(type, synchronizer, compatibilityMode);
        storable.setCompatibilityModeEnv(compatibilityModeEnv);
        types.put(type, storable);
      }
    }

    @Override
    public List<SharedResourceTypeStorable> listAllTypes() {
      return new ArrayList<>(types.values());
    }
  }

  private static class MigrationSynchronizer extends SharedResourcePortalTest.MemorySynchronizer {
    private Consumer<String> duringUpdate = id -> { };
    private Runnable beforeVerification = () -> { };
    private final Set<String> failedIds = new HashSet<>();
    private String retryId;
    private boolean enumerationFails;
    private boolean verificationFails;
    private int readAllCalls;
    private int updateCalls;

    @Override
    public <T> SharedResourceRequestResult<T> readAll(SharedResourceDefinition<T> resource) {
      readAllCalls++;
      if (enumerationFails || (verificationFails && readAllCalls == 2)) {
        return new SharedResourceRequestResult<>(false, new IllegalArgumentException("Cannot enumerate records"), null);
      }
      if (readAllCalls == 2) {
        beforeVerification.run();
      }
      return super.readAll(resource);
    }

    @Override
    public <T> SharedResourceRequestResult<T> update(SharedResourceDefinition<T> resource, List<String> ids,
                                                    Function<SharedResourceInstance<T>, SharedResourceInstance<T>> update) {
      updateCalls++;
      if (failedIds.contains(ids.get(0))) {
        return new SharedResourceRequestResult<>(false, new XNWH_SharedResourceConcurrentUpdateException(), null);
      }
      if (ids.get(0).equals(retryId)) {
        update.apply(read(resource, ids).getResources().get(0));
      }
      duringUpdate.accept(ids.get(0));
      if (read(resource, ids).getResources().isEmpty()) {
        return new SharedResourceRequestResult<>(false,
            new XNWH_SharedResourceInstanceDoesNotExist(resource.getPath(), ids, ids.get(0)), null);
      }
      return super.update(resource, ids, update);
    }
  }
}
