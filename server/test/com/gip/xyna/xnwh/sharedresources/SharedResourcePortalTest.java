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

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

import com.gip.xyna.xnwh.sharedresources.VersionedSharedResourceDefinitionTest.CurrentValue;
import com.gip.xyna.xnwh.sharedresources.VersionedSharedResourceDefinitionTest.PreviousValue;
import com.gip.xyna.xprc.xsched.capacities.CMSharedResource;
import com.gip.xyna.xprc.xsched.capacities.CMSharedResource.SharedResourceCapacity;

import junit.framework.TestCase;

public class SharedResourcePortalTest extends TestCase {

  private SharedResourcePortal portal;
  private MemorySynchronizer synchronizer;
  private VersionedSharedResourceDefinition<String> definition;

  @Override
  protected void setUp() {
    portal = new SharedResourcePortal(() -> new SharedResourceRequestRecorder() {
      public void recordStartRequest(String requestType, String resourceType, String synchronizerName) {
      }

      public <T> void recordEndRequest(String requestType, String resourceType, SharedResourceRequestResult<T> result) {
      }
    });
    synchronizer = new MemorySynchronizer();
    definition = new VersionedSharedResourceDefinition<>((byte) 2, format("test", "previous:", false, (byte) 2),
                                                       (byte) 3, format("test", "current:", true, (byte) 3));
    portal.configureSharedResource("test", synchronizer, portal.isCompatibilityModeEnabled("test"));
  }

  public void testCreatesUsePreviousOrCurrentFormatWithoutChangingCallerInstances() {
    SharedResourceInstance<String> input = new SharedResourceInstance<>("id", 42L, "value");
    assertSuccess(portal.create(definition, Arrays.asList(input)));
    assertEquals(2, read("id").getVersion());
    assertEquals(Long.valueOf(42L), read("id").getCreated());
    assertEquals(0, input.getVersion());

    portal.configureSharedResource("test", synchronizer, false);
    assertSuccess(portal.create(definition, Arrays.asList(new SharedResourceInstance<>("new", null, "value"))));
    assertEquals(3, read("new").getVersion());
    assertNull(read("new").getCreated());
  }

  public void testCapacityFormatsAcrossCompatibilityModeChanges() {
    SharedResourceDefinition<SharedResourceCapacity> capacityDefinition = CMSharedResource.XYNA_CAP_SR_DEF;
    String path = capacityDefinition.getPath();
    portal.configureSharedResource(path, synchronizer, true);
    assertSuccess(portal.create(capacityDefinition,
        Arrays.asList(new SharedResourceInstance<>("legacy", 42L, new SharedResourceCapacity(5, "ACTIVE")))));

    SharedResourceInstance<SharedResourceCapacity> legacy = portal.read(capacityDefinition, Arrays.asList("legacy")).getResources().get(0);
    assertEquals(0, legacy.getVersion());
    assertFalse(legacy.getValue().local);

    portal.configureSharedResource(path, synchronizer, false);
    assertSuccess(portal.update(capacityDefinition, Arrays.asList("legacy"), old -> old));
    SharedResourceCapacity local = new SharedResourceCapacity(3, "ACTIVE");
    local.local = true;
    assertSuccess(portal.create(capacityDefinition, Arrays.asList(new SharedResourceInstance<>("current", 43L, local))));
    assertEquals(1, portal.read(capacityDefinition, Arrays.asList("legacy")).getResources().get(0).getVersion());

    portal.configureSharedResource(path, synchronizer, true);
    assertSuccess(portal.update(capacityDefinition, Arrays.asList("current"), old -> old));
    SharedResourceInstance<SharedResourceCapacity> current =
        portal.read(capacityDefinition, Arrays.asList("current")).getResources().get(0);
    assertEquals(1, current.getVersion());
    assertTrue(current.getValue().local);
    SharedResourceRequestResult<SharedResourceCapacity> unsupported =
        portal.create(capacityDefinition, Arrays.asList(new SharedResourceInstance<>("unsupported", 44L, local)));
    assertFalse(unsupported.isSuccess());
    assertTrue(unsupported.getException() instanceof IllegalArgumentException);
  }

  public void testCompatibilityUpdatesPreserveEachStoredVersion() {
    seedMixedVersions();

    assertSuccess(portal.update(definition, Arrays.asList("previous", "current"),
                                old -> new SharedResourceInstance<>(old.getId(), old.getCreated(), old.getValue() + "!")));

    assertEquals(2, read("previous").getVersion());
    assertEquals(3, read("current").getVersion());
    assertEquals("value!", read("previous").getValue());
    assertEquals("extra!", read("current").getValue());
  }

  public void testCompatibilityModeIsIndependentPerResourceType() {
    VersionedSharedResourceDefinition<String> other = new VersionedSharedResourceDefinition<>(
        (byte) 2, format("other", "previous:", false, (byte) 2), (byte) 3, format("other", "current:", true, (byte) 3));
    portal.configureSharedResource("other", synchronizer, false);

    assertSuccess(portal.create(definition, Arrays.asList(new SharedResourceInstance<>("id", 42L, "value"))));
    assertSuccess(portal.create(other, Arrays.asList(new SharedResourceInstance<>("id", 42L, "value"))));

    assertEquals(2, read("id").getVersion());
    assertEquals(3, portal.read(other, Arrays.asList("id")).getResources().get(0).getVersion());
  }

  public void testNonCompatibilityUpdatesUpgradePreviousAndKeepCurrentVersions() {
    seedMixedVersions();
    portal.configureSharedResource("test", synchronizer, false);

    assertSuccess(portal.update(definition, Arrays.asList("previous", "current"), old -> old));

    assertEquals(3, read("previous").getVersion());
    assertEquals(3, read("current").getVersion());
    assertEquals("extra", read("current").getValue());
  }

  public void testUpdateUsesVersionReadBySynchronizerRatherThanAnEarlierSnapshot() {
    assertSuccess(synchronizer.create(definition, Arrays.asList(new SharedResourceInstance<>("id", 42L, "value", (byte) 2))));
    synchronizer.beforeUpdate = () -> assertSuccess(synchronizer.create(
        definition, Arrays.asList(new SharedResourceInstance<>("id", 42L, "extra", (byte) 3))));

    assertSuccess(portal.update(definition, Arrays.asList("id"), old -> {
      assertEquals(3, old.getVersion());
      return new SharedResourceInstance<>(old.getId(), old.getCreated(), old.getValue());
    }));

    assertEquals(3, read("id").getVersion());
    assertEquals("extra", read("id").getValue());
  }

  public void testModeChangesDuringBatchApplyOnlyToSubsequentRequests() {
    assertSuccess(synchronizer.create(definition, Arrays.asList(
        new SharedResourceInstance<>("first", 42L, "value", (byte) 2),
        new SharedResourceInstance<>("second", 42L, "value", (byte) 2))));

    assertSuccess(portal.update(definition, Arrays.asList("first", "second"), old -> {
      portal.configureSharedResource("test", synchronizer, false);
      return old;
    }));

    assertEquals(2, read("first").getVersion());
    assertEquals(2, read("second").getVersion());
    assertSuccess(portal.create(definition, Arrays.asList(new SharedResourceInstance<>("new", 42L, "value"))));
    assertEquals(3, read("new").getVersion());
  }

  public void testUnrepresentableWritesFailWithoutLosingCurrentFields() {
    SharedResourceInstance<String> input = new SharedResourceInstance<>("id", 42L, "extra");
    SharedResourceRequestResult<String> rejected = portal.create(definition, Arrays.asList(input));
    assertFalse(rejected.isSuccess());
    assertTrue(rejected.getException() instanceof IllegalArgumentException);
    assertTrue(portal.readAll(definition).getResources().isEmpty());

    portal.configureSharedResource("test", synchronizer, false);
    assertSuccess(portal.create(definition, Arrays.asList(input)));
    portal.configureSharedResource("test", synchronizer, true);
    assertSuccess(portal.update(definition, Arrays.asList("id"),
                                old -> new SharedResourceInstance<>(old.getId(), old.getCreated(), old.getValue())));
    assertEquals(3, read("id").getVersion());
    assertEquals("extra", read("id").getValue());

    assertSuccess(synchronizer.create(definition, Arrays.asList(new SharedResourceInstance<>("previous", 42L, "value", (byte) 2))));
    assertFalse(portal.update(definition, Arrays.asList("previous"),
                              old -> new SharedResourceInstance<>(old.getId(), old.getCreated(), "extra")).isSuccess());
    assertEquals("value", read("previous").getValue());
  }

  public void testUnversionedDefinitionsAreUnaffectedByEitherMode() {
    SharedResourceDefinition<String> unversioned = format("test", "legacy:", true, (byte) 0);
    for (boolean mode : new boolean[] { true, false }) {
      portal.configureSharedResource("test", synchronizer, mode);
      assertSuccess(portal.create(unversioned, Arrays.asList(new SharedResourceInstance<>("id", 42L, "value"))));
      assertSuccess(portal.update(unversioned, Arrays.asList("id"), old -> old));
      SharedResourceInstance<String> instance = portal.read(unversioned, Arrays.asList("id")).getResources().get(0);
      assertEquals(0, instance.getVersion());
      assertEquals("value", instance.getValue());
    }
  }

  public void testCompatibilityWritesConvertBetweenDifferentJavaModels() {
    VersionedSharedResourceDefinition<CurrentValue> converted = VersionedSharedResourceDefinitionTest.convertingDefinition("test");
    CurrentValue global = new CurrentValue("global", Map.of(7L, 2), false);
    CurrentValue local = new CurrentValue("local", Map.of(8L, 3), true);
    assertSuccess(portal.create(converted, List.of(new SharedResourceInstance<>("previous", 42L, global))));
    assertSuccess(synchronizer.create(converted, List.of(new SharedResourceInstance<>("current", 43L, local, (byte) 1))));

    assertSuccess(portal.update(converted, List.of("previous", "current"), old -> {
      CurrentValue value = old.getValue();
      value.allocations.put(9L, 4);
      return new SharedResourceInstance<>(old.getId(), old.getCreated(), value);
    }));

    SharedResourceInstance<PreviousValue> previous = synchronizer.read(VersionedSharedResourceDefinitionTest.previousDefinition("test"),
                                                                      List.of("previous")).getResources().get(0);
    assertEquals("global", previous.getValue().name);
    assertEquals(Map.of(7L, 2, 9L, 4), previous.getValue().allocations);
    assertEquals(Long.valueOf(42L), previous.getCreated());
    SharedResourceInstance<CurrentValue> current = portal.read(converted, List.of("current")).getResources().get(0);
    assertEquals(1, current.getVersion());
    assertTrue(current.getValue().local);
    assertEquals(Map.of(8L, 3, 9L, 4), current.getValue().allocations);
  }

  public void testUnrepresentableConvertedUpdatesFailUntilCurrentFormatWritesAreEnabled() {
    VersionedSharedResourceDefinition<CurrentValue> converted = VersionedSharedResourceDefinitionTest.convertingDefinition("test");
    CurrentValue value = new CurrentValue("resource", Map.of(7L, 2), false);
    assertSuccess(portal.create(converted, List.of(new SharedResourceInstance<>("id", 42L, value))));
    Function<SharedResourceInstance<CurrentValue>, SharedResourceInstance<CurrentValue>> makeLocal = old ->
        new SharedResourceInstance<>(old.getId(), old.getCreated(), new CurrentValue(old.getValue().name, old.getValue().allocations, true));

    SharedResourceRequestResult<CurrentValue> rejected = portal.update(converted, List.of("id"), makeLocal);

    assertFalse(rejected.isSuccess());
    assertTrue(rejected.getException() instanceof IllegalArgumentException);
    SharedResourceInstance<CurrentValue> unchanged = portal.read(converted, List.of("id")).getResources().get(0);
    assertEquals(0, unchanged.getVersion());
    assertFalse(unchanged.getValue().local);
    assertEquals(value.allocations, unchanged.getValue().allocations);

    portal.configureSharedResource("test", synchronizer, false);
    assertSuccess(portal.update(converted, List.of("id"), makeLocal));
    SharedResourceInstance<CurrentValue> updated = portal.read(converted, List.of("id")).getResources().get(0);
    assertEquals(1, updated.getVersion());
    assertTrue(updated.getValue().local);
    assertEquals(value.allocations, updated.getValue().allocations);
  }

  public void testRestoringConfigurationAndChangingSynchronizerPreserveMode() {
    SharedResourceTypeStorable restored = new SharedResourceTypeStorable("test", "sql", false);
    portal.configureSharedResource(restored.getSharedResourceTypeIdentifier(), synchronizer, restored.isCompatibilityModeEnabled());
    MemorySynchronizer replacement = new MemorySynchronizer();
    portal.configureSharedResource("test", replacement, portal.isCompatibilityModeEnabled("test"));

    assertFalse(portal.isCompatibilityModeEnabled("test"));
    assertSuccess(portal.create(definition, Arrays.asList(new SharedResourceInstance<>("id", 42L, "value"))));
    assertEquals(3, read("id").getVersion());

    portal.configureSharedResource("test", null, portal.isCompatibilityModeEnabled("test"));
    assertTrue(portal.isCompatibilityModeEnabled("test"));
    assertFalse(portal.create(definition, Arrays.asList(new SharedResourceInstance<>("id", 42L, "value"))).isSuccess());
  }

  public void testAbortedUpdateIsStillAborted() {
    seedMixedVersions();

    assertFalse(portal.update(definition, Arrays.asList("previous", "current"), old -> null).isSuccess());

    assertEquals("value", read("previous").getValue());
    assertEquals("extra", read("current").getValue());
  }

  private void seedMixedVersions() {
    assertSuccess(synchronizer.create(definition, Arrays.asList(
        new SharedResourceInstance<>("previous", 42L, "value", (byte) 2),
        new SharedResourceInstance<>("current", 42L, "extra", (byte) 3))));
  }

  private SharedResourceInstance<String> read(String id) {
    SharedResourceRequestResult<String> result = portal.read(definition, Arrays.asList(id));
    assertSuccess(result);
    return result.getResources().get(0);
  }

  private void assertSuccess(SharedResourceRequestResult<?> result) {
    assertTrue(String.valueOf(result.getException()), result.isSuccess());
  }

  private SharedResourceDefinition<String> format(String path, String prefix, boolean supportsExtra, byte expectedVersion) {
    return new SharedResourceDefinition<String>(path) {
      public byte[] serialize(String value, byte version) {
        assertEquals(expectedVersion, version);
        if (!supportsExtra && value.contains("extra")) {
          throw new IllegalArgumentException("Previous format cannot represent extra fields");
        }
        return (prefix + value).getBytes(StandardCharsets.UTF_8);
      }

      public SharedResourceInstance<String> deserialize(byte[] data, String id, Long created, byte version) {
        assertEquals(expectedVersion, version);
        String text = new String(data, StandardCharsets.UTF_8);
        if (!text.startsWith(prefix)) {
          throw new IllegalArgumentException("Wrong format");
        }
        return new SharedResourceInstance<>(id, created, text.substring(prefix.length()), version);
      }
    };
  }

  static class MemorySynchronizer extends NoSynchronizerConfiguredSharedResourceSynchronizer {
    private final Map<String, Map<String, Stored>> records = new HashMap<>();
    private Runnable beforeUpdate;

    @Override
    public <T> SharedResourceRequestResult<T> create(SharedResourceDefinition<T> resource, List<SharedResourceInstance<T>> data) {
      Map<String, Stored> prepared = new HashMap<>();
      for (SharedResourceInstance<T> instance : data) {
        prepared.put(instance.getId(), new Stored(resource.serialize(instance.getValue(), instance.getVersion()),
                                                  instance.getCreated(), instance.getVersion()));
      }
      records.computeIfAbsent(resource.getPath(), path -> new HashMap<>()).putAll(prepared);
      return new SharedResourceRequestResult<>(true, null, null);
    }

    @Override
    public <T> SharedResourceRequestResult<T> read(SharedResourceDefinition<T> resource, List<String> ids) {
      List<SharedResourceInstance<T>> result = new ArrayList<>();
      for (String id : ids) {
        Stored stored = records.getOrDefault(resource.getPath(), new HashMap<>()).get(id);
        if (stored != null) {
          result.add(resource.deserialize(stored.data, id, stored.created, stored.version));
        }
      }
      return new SharedResourceRequestResult<>(true, null, result);
    }

    @Override
    public <T> SharedResourceRequestResult<T> readAll(SharedResourceDefinition<T> resource) {
      return read(resource, new ArrayList<>(records.getOrDefault(resource.getPath(), new HashMap<>()).keySet()));
    }

    @Override
    public <T> SharedResourceRequestResult<T> delete(SharedResourceDefinition<T> resource, List<String> ids) {
      Map<String, Stored> stored = records.get(resource.getPath());
      if (stored != null) {
        ids.forEach(stored::remove);
      }
      return new SharedResourceRequestResult<>(true, null, null);
    }

    @Override
    public <T> SharedResourceRequestResult<T> update(SharedResourceDefinition<T> resource, List<String> ids,
                                                    Function<SharedResourceInstance<T>, SharedResourceInstance<T>> update) {
      if (beforeUpdate != null) {
        beforeUpdate.run();
      }
      List<SharedResourceInstance<T>> updated = new ArrayList<>();
      for (SharedResourceInstance<T> old : read(resource, ids).getResources()) {
        SharedResourceInstance<T> instance = update.apply(old);
        if (instance == null || !Objects.equals(old.getId(), instance.getId())) {
          return new SharedResourceRequestResult<>(false, new IllegalArgumentException("Update aborted or modified id"), null);
        }
        updated.add(instance);
      }
      return create(resource, updated);
    }
  }

  private static class Stored {
    private final byte[] data;
    private final Long created;
    private final byte version;

    private Stored(byte[] data, Long created, byte version) {
      this.data = data;
      this.created = created;
      this.version = version;
    }
  }
}
