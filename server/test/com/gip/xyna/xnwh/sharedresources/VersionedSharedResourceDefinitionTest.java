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
 * - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - -
 */
package com.gip.xyna.xnwh.sharedresources;



import static org.junit.Assert.assertThrows;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

import junit.framework.TestCase;



public class VersionedSharedResourceDefinitionTest extends TestCase {

  public void testDispatchesBothFormatsAndRetainsReadMetadata() {
    VersionedSharedResourceDefinition<String> definition = new VersionedSharedResourceDefinition<>(
        (byte) 2, format("test", "previous:", (byte) 2), (byte) 3, format("test", "current:", (byte) 3));

    for (byte version : new byte[] { 2, 3 }) {
      byte[] data = definition.serialize("value", version);
      assertEquals((version == 2 ? "previous:" : "current:") + "value", new String(data, StandardCharsets.UTF_8));

      SharedResourceInstance<String> instance = definition.deserialize(data, "id", 42L, version);
      assertEquals("value", instance.getValue());
      assertEquals(version, instance.getVersion());
      assertEquals("id", instance.getId());
      assertEquals(Long.valueOf(42L), instance.getCreated());
    }
  }


  public void testVersionZeroCanBeCurrent() {
    VersionedSharedResourceDefinition<String> definition = new VersionedSharedResourceDefinition<>(
        (byte) 1, format("test", "other:", (byte) 1), (byte) 0, format("test", "legacy:", (byte) 0));

    byte[] data = definition.serialize("value", (byte) 0);
    assertEquals("legacy:value", new String(data, StandardCharsets.UTF_8));
    SharedResourceInstance<String> instance = definition.deserialize(data, "id", null, (byte) 0);
    assertEquals("value", instance.getValue());
    assertEquals(0, instance.getVersion());
    assertNull(instance.getCreated());
  }


  public void testRejectsUnsupportedVersionsIncludingUnconfiguredVersionZero() {
    VersionedSharedResourceDefinition<String> definition = new VersionedSharedResourceDefinition<>(
        (byte) 2, format("test", "previous:", (byte) 2), (byte) 3, format("test", "current:", (byte) 3));
    byte[] data = "previous:value".getBytes(StandardCharsets.UTF_8);

    assertThrows(IllegalArgumentException.class, () -> definition.serialize("value", (byte) 4));
    assertThrows(IllegalArgumentException.class, () -> definition.deserialize(data, "id", 42L, (byte) 4));
    assertThrows(IllegalArgumentException.class, () -> definition.serialize("value", (byte) 0));
    assertThrows(IllegalArgumentException.class, () -> definition.deserialize(data, "id", 42L, (byte) 0));
  }


  public void testRejectsAmbiguousVersionsAndDifferentPaths() {
    SharedResourceDefinition<String> previous = format("test", "previous:", (byte) 0);
    SharedResourceDefinition<String> current = format("test", "current:", (byte) 1);

    assertThrows(IllegalArgumentException.class,
                 () -> new VersionedSharedResourceDefinition<>((byte) 0, previous, (byte) 0, current));
    assertThrows(IllegalArgumentException.class,
                 () -> new VersionedSharedResourceDefinition<>((byte) 0, previous, (byte) 1, format("other", "current:", (byte) 1)));
  }


  public void testDoesNotFallbackWhenSelectedFormatRejectsData() {
    VersionedSharedResourceDefinition<String> definition = new VersionedSharedResourceDefinition<>(
        (byte) 0, format("test", "previous:", (byte) 0), (byte) 1, format("test", "current:", (byte) 1));
    byte[] previousData = definition.serialize("value", (byte) 0);

    assertThrows(IllegalArgumentException.class, () -> definition.deserialize(previousData, "id", 42L, (byte) 1));
  }


  public void testSupportsKryoDefinitionsAssignedNonzeroVersions() {
    SharedResourceDefinition<String> previous = new KryoSerializedSharedResourceDefinition<>("test", (byte) 4, String.class);
    SharedResourceDefinition<String> current = new KryoSerializedSharedResourceDefinition<>("test", (byte) 5, String.class);
    VersionedSharedResourceDefinition<String> definition = new VersionedSharedResourceDefinition<>(
        (byte) 4, previous, (byte) 5, current);

    for (byte version : new byte[] { 4, 5 }) {
      byte[] data = definition.serialize("value", version);
      SharedResourceInstance<String> instance = definition.deserialize(data, "id", 42L, version);
      assertEquals("value", instance.getValue());
      assertEquals(version, instance.getVersion());
    }
  }

  public void testSingleFormatRejectsUnsupportedVersions() {
    SharedResourceDefinition<String> definition = new KryoSerializedSharedResourceDefinition<>("test", (byte) 2, String.class, 4096);
    byte[] data = definition.serialize("value", (byte) 2);

    IllegalArgumentException writeFailure = assertThrows(IllegalArgumentException.class,
        () -> definition.serialize("value", (byte) 1));
    IllegalArgumentException readFailure = assertThrows(IllegalArgumentException.class,
        () -> definition.deserialize(data, "id", 42L, (byte) 1));
    assertEquals("Kryo shared resource definition for test is configured for version 2 but was called with version 1",
                 writeFailure.getMessage());
    assertEquals(writeFailure.getMessage(), readFailure.getMessage());
  }

  public void testMismatchedKryoConfigurationFailsForBothOperations() {
    SharedResourceDefinition<String> previous = new KryoSerializedSharedResourceDefinition<>("test", (byte) 4, String.class);
    SharedResourceDefinition<String> current = new KryoSerializedSharedResourceDefinition<>("test", (byte) 6, String.class);
    VersionedSharedResourceDefinition<String> definition = new VersionedSharedResourceDefinition<>(
        (byte) 4, previous, (byte) 5, current);
    byte[] data = current.serialize("value", (byte) 6);

    IllegalArgumentException writeFailure = assertThrows(IllegalArgumentException.class,
        () -> definition.serialize("value", (byte) 5));
    IllegalArgumentException readFailure = assertThrows(IllegalArgumentException.class,
        () -> definition.deserialize(data, "id", 42L, (byte) 5));
    assertEquals("Kryo shared resource definition for test is configured for version 6 but was called with version 5",
                 writeFailure.getMessage());
    assertEquals(writeFailure.getMessage(), readFailure.getMessage());

    byte[] previousData = definition.serialize("value", (byte) 4);
    assertEquals("value", definition.deserialize(previousData, "id", 42L, (byte) 4).getValue());
  }

  public void testConverterPassesExplicitVersionToStoredDefinition() {
    SharedResourceDefinition<String> stored = new VersionedSharedResourceDefinition<>(
        (byte) 2, format("test", "previous:", (byte) 2), (byte) 3, format("test", "current:", (byte) 3));
    SharedResourceDefinition<String> converted = new ConvertingSharedResourceDefinition<>(stored, value -> value, value -> value);

    byte[] data = converted.serialize("value", (byte) 3);
    assertEquals("current:value", new String(data, StandardCharsets.UTF_8));
    SharedResourceInstance<String> instance = converted.deserialize(data, "id", 42L, (byte) 3);
    assertEquals("value", instance.getValue());
    assertEquals(3, instance.getVersion());
    assertThrows(IllegalArgumentException.class, () -> converted.serialize("value", (byte) 0));
    assertThrows(IllegalArgumentException.class, () -> converted.deserialize(data, "id", 42L, (byte) 0));
  }

  public void testPreviousJavaTypeIsConvertedToCurrentModelAndBack() {
    SharedResourceDefinition<PreviousValue> previous = previousDefinition("test");
    PreviousValue original = new PreviousValue("resource", Map.of(7L, 2, 8L, 3));
    byte[] legacyBytes = previous.serialize(original, (byte) 0);
    VersionedSharedResourceDefinition<CurrentValue> definition = convertingDefinition("test");

    SharedResourceInstance<CurrentValue> instance = definition.deserialize(legacyBytes, "id", 42L, (byte) 0);

    assertEquals("resource", instance.getValue().name);
    assertEquals(original.allocations, instance.getValue().allocations);
    assertFalse(instance.getValue().local);
    assertEquals("id", instance.getId());
    assertEquals(Long.valueOf(42L), instance.getCreated());
    assertEquals(0, instance.getVersion());
    PreviousValue roundTrip = previous.deserialize(definition.serialize(instance.getValue(), (byte) 0), "id", 42L, (byte) 0).getValue();
    assertEquals(original.name, roundTrip.name);
    assertEquals(original.allocations, roundTrip.allocations);
  }

  public void testCurrentFormatPreservesFieldsNotRepresentableInPreviousType() {
    VersionedSharedResourceDefinition<CurrentValue> definition = convertingDefinition("test");
    CurrentValue value = new CurrentValue("resource", Map.of(7L, 2), true);

    SharedResourceInstance<CurrentValue> instance = definition.deserialize(definition.serialize(value, (byte) 1), "id", 42L, (byte) 1);

    assertEquals(value.name, instance.getValue().name);
    assertEquals(value.allocations, instance.getValue().allocations);
    assertTrue(instance.getValue().local);
    assertEquals(1, instance.getVersion());
    assertThrows(IllegalArgumentException.class, () -> definition.serialize(value, (byte) 0));
  }

  public void testConversionErrorsPropagateWithoutFallback() {
    SharedResourceDefinition<PreviousValue> previous = previousDefinition("test");
    IllegalArgumentException readFailure = new IllegalArgumentException("Cannot upgrade value");
    IllegalArgumentException writeFailure = new IllegalArgumentException("Cannot downgrade value");
    SharedResourceDefinition<CurrentValue> definition = new ConvertingSharedResourceDefinition<>(previous,
        value -> { throw readFailure; }, value -> { throw writeFailure; });
    byte[] data = previous.serialize(new PreviousValue("resource", Map.of(7L, 2)), (byte) 0);

    assertSame(readFailure, assertThrows(IllegalArgumentException.class, () -> definition.deserialize(data, "id", 42L, (byte) 0)));
    assertSame(writeFailure, assertThrows(IllegalArgumentException.class,
                                         () -> definition.serialize(new CurrentValue("resource", Map.of(), false), (byte) 0)));
  }

  public void testConvertedFormatsSupportNullWhenConvertersPreserveNull() {
    VersionedSharedResourceDefinition<CurrentValue> definition = convertingDefinition("test");
    for (byte version : new byte[] { 0, 1 }) {
      SharedResourceInstance<CurrentValue> instance = definition.deserialize(definition.serialize(null, version), "id", null, version);
      assertNull(instance.getValue());
      assertNull(instance.getCreated());
      assertEquals(version, instance.getVersion());
    }
  }

  static SharedResourceDefinition<PreviousValue> previousDefinition(String path) {
    return new KryoSerializedSharedResourceDefinition<>(path, (byte) 0, PreviousValue.class, HashMap.class);
  }

  static VersionedSharedResourceDefinition<CurrentValue> convertingDefinition(String path) {
    SharedResourceDefinition<CurrentValue> previous = new ConvertingSharedResourceDefinition<>(previousDefinition(path),
        value -> value == null ? null : new CurrentValue(value.name, value.allocations, false),
        value -> {
          if (value == null) {
            return null;
          }
          if (value.local) {
            throw new IllegalArgumentException("Previous format cannot represent local resources");
          }
          return new PreviousValue(value.name, value.allocations);
        });
    return new VersionedSharedResourceDefinition<>((byte) 0, previous,
        (byte) 1, new KryoSerializedSharedResourceDefinition<>(path, (byte) 1, CurrentValue.class, HashMap.class));
  }

  public static class PreviousValue {
    public String name;
    public Map<Long, Integer> allocations;

    public PreviousValue() {
    }

    PreviousValue(String name, Map<Long, Integer> allocations) {
      this.name = name;
      this.allocations = new HashMap<>(allocations);
    }
  }

  public static class CurrentValue {
    public String name;
    public Map<Long, Integer> allocations;
    public boolean local;

    public CurrentValue() {
    }

    CurrentValue(String name, Map<Long, Integer> allocations, boolean local) {
      this.name = name;
      this.allocations = new HashMap<>(allocations);
      this.local = local;
    }
  }


  private SharedResourceDefinition<String> format(String path, String prefix, byte expectedVersion) {
    return new SharedResourceDefinition<String>(path) {
      @Override
      public byte[] serialize(String value, byte version) {
        assertEquals(expectedVersion, version);
        return (prefix + value).getBytes(StandardCharsets.UTF_8);
      }

      @Override
      public SharedResourceInstance<String> deserialize(byte[] value, String id, Long created, byte version) {
        assertEquals(expectedVersion, version);
        String text = new String(value, StandardCharsets.UTF_8);
        if (!text.startsWith(prefix)) {
          throw new IllegalArgumentException("Invalid format");
        }
        return new SharedResourceInstance<>(id, created, text.substring(prefix.length()), version);
      }
    };
  }
}
