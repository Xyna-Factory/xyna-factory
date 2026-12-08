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
        (byte) 2, format("test", "previous:"), (byte) 3, format("test", "current:"));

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


  public void testUnversionedCallsSelectVersionZeroEvenWhenItIsNotPrevious() {
    VersionedSharedResourceDefinition<String> definition = new VersionedSharedResourceDefinition<>(
        (byte) 1, format("test", "other:"), (byte) 0, format("test", "legacy:"));

    byte[] data = definition.serialize("value");
    assertEquals("legacy:value", new String(data, StandardCharsets.UTF_8));
    SharedResourceInstance<String> instance = definition.deserialize(data, "id", null);
    assertEquals("value", instance.getValue());
    assertEquals(0, instance.getVersion());
    assertNull(instance.getCreated());
  }


  public void testRejectsUnsupportedVersionsIncludingUnconfiguredVersionZero() {
    VersionedSharedResourceDefinition<String> definition = new VersionedSharedResourceDefinition<>(
        (byte) 2, format("test", "previous:"), (byte) 3, format("test", "current:"));
    byte[] data = "previous:value".getBytes(StandardCharsets.UTF_8);

    assertThrows(IllegalArgumentException.class, () -> definition.serialize("value", (byte) 4));
    assertThrows(IllegalArgumentException.class, () -> definition.deserialize(data, "id", 42L, (byte) 4));
    assertThrows(IllegalArgumentException.class, () -> definition.serialize("value"));
    assertThrows(IllegalArgumentException.class, () -> definition.deserialize(data, "id", 42L));
  }


  public void testRejectsAmbiguousVersionsAndDifferentPaths() {
    SharedResourceDefinition<String> previous = format("test", "previous:");
    SharedResourceDefinition<String> current = format("test", "current:");

    assertThrows(IllegalArgumentException.class,
                 () -> new VersionedSharedResourceDefinition<>((byte) 0, previous, (byte) 0, current));
    assertThrows(IllegalArgumentException.class,
                 () -> new VersionedSharedResourceDefinition<>((byte) 0, previous, (byte) 1, format("other", "current:")));
  }


  public void testDoesNotFallbackWhenSelectedFormatRejectsData() {
    VersionedSharedResourceDefinition<String> definition = new VersionedSharedResourceDefinition<>(
        (byte) 0, format("test", "previous:"), (byte) 1, format("test", "current:"));
    byte[] previousData = definition.serialize("value", (byte) 0);

    assertThrows(IllegalArgumentException.class, () -> definition.deserialize(previousData, "id", 42L, (byte) 1));
  }


  public void testSupportsKryoDefinitionsAssignedNonzeroVersions() {
    SharedResourceDefinition<String> previous = new KryoSerializedSharedResourceDefinition<>("test", String.class);
    SharedResourceDefinition<String> current = new KryoSerializedSharedResourceDefinition<>("test", String.class);
    VersionedSharedResourceDefinition<String> definition = new VersionedSharedResourceDefinition<>(
        (byte) 4, previous, (byte) 5, current);

    for (byte version : new byte[] { 4, 5 }) {
      byte[] data = definition.serialize("value", version);
      SharedResourceInstance<String> instance = definition.deserialize(data, "id", 42L, version);
      assertEquals("value", instance.getValue());
      assertEquals(version, instance.getVersion());
    }
  }

  public void testPreviousJavaTypeIsConvertedToCurrentModelAndBack() {
    SharedResourceDefinition<PreviousValue> previous = previousDefinition("test");
    PreviousValue original = new PreviousValue("resource", Map.of(7L, 2, 8L, 3));
    byte[] legacyBytes = previous.serialize(original);
    VersionedSharedResourceDefinition<CurrentValue> definition = convertingDefinition("test");

    SharedResourceInstance<CurrentValue> instance = definition.deserialize(legacyBytes, "id", 42L, (byte) 0);

    assertEquals("resource", instance.getValue().name);
    assertEquals(original.allocations, instance.getValue().allocations);
    assertFalse(instance.getValue().local);
    assertEquals("id", instance.getId());
    assertEquals(Long.valueOf(42L), instance.getCreated());
    assertEquals(0, instance.getVersion());
    PreviousValue roundTrip = previous.deserialize(definition.serialize(instance.getValue(), (byte) 0), "id", 42L).getValue();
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
    byte[] data = previous.serialize(new PreviousValue("resource", Map.of(7L, 2)));

    assertSame(readFailure, assertThrows(IllegalArgumentException.class, () -> definition.deserialize(data, "id", 42L)));
    assertSame(writeFailure, assertThrows(IllegalArgumentException.class,
                                         () -> definition.serialize(new CurrentValue("resource", Map.of(), false))));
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
    return new KryoSerializedSharedResourceDefinition<>(path, PreviousValue.class, HashMap.class);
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
        (byte) 1, new KryoSerializedSharedResourceDefinition<>(path, CurrentValue.class, HashMap.class));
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


  private SharedResourceDefinition<String> format(String path, String prefix) {
    return new SharedResourceDefinition<String>(path) {
      @Override
      public byte[] serialize(String value) {
        return (prefix + value).getBytes(StandardCharsets.UTF_8);
      }

      @Override
      public SharedResourceInstance<String> deserialize(byte[] value, String id, Long created) {
        String text = new String(value, StandardCharsets.UTF_8);
        if (!text.startsWith(prefix)) {
          throw new IllegalArgumentException("Invalid format");
        }
        return new SharedResourceInstance<>(id, created, text.substring(prefix.length()));
      }
    };
  }
}
