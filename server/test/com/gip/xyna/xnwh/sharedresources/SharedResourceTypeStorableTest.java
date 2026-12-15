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

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.lang.reflect.Proxy;
import java.sql.ResultSet;
import java.util.Arrays;

import junit.framework.TestCase;

public class SharedResourceTypeStorableTest extends TestCase {

  public void testReaderDefaultsMissingFlagToCompatibilityAndPreservesExplicitValues() throws Exception {
    for (Boolean flag : Arrays.asList(null, Boolean.TRUE, Boolean.FALSE)) {
      ResultSet resultSet = (ResultSet) Proxy.newProxyInstance(ResultSet.class.getClassLoader(), new Class<?>[] { ResultSet.class },
          (proxy, method, args) -> {
            switch (method.getName()) {
              case "getString":
                if (args[0].equals(SharedResourceTypeStorable.COL_COMPATIBILITY_MODE_ENV)) {
                  return "CAPACITY_COMPATIBILITY";
                }
                return args[0].equals(SharedResourceTypeStorable.COL_SHARED_RESOURCE_TYPE_IDENTIFIER) ? "test" : "sql";
              case "getBoolean":
                assertEquals(SharedResourceTypeStorable.COL_COMPATIBILITY_MODE, args[0]);
                return Boolean.TRUE.equals(flag);
              case "wasNull":
                return flag == null;
              default:
                throw new UnsupportedOperationException(method.getName());
            }
          });
      SharedResourceTypeStorable restored = new SharedResourceTypeStorable().getReader().read(resultSet);
      assertEquals(flag == null || flag, restored.isCompatibilityModeEnabled());
      assertEquals("test", restored.getSharedResourceTypeIdentifier());
      assertEquals("sql", restored.getSynchronizerInstanceIdentifier());
      assertEquals("CAPACITY_COMPATIBILITY", restored.getCompatibilityModeEnv());
    }
  }

  public void testPersistenceRoundTripAndCopiesRetainModeIncludingLegacyDefault() throws Exception {
    for (SharedResourceTypeStorable original : Arrays.asList(new SharedResourceTypeStorable(),
        new SharedResourceTypeStorable("test", "sql", true), new SharedResourceTypeStorable("test", "sql", false))) {
      original.setCompatibilityModeEnv("CAPACITY_COMPATIBILITY");
      ByteArrayOutputStream bytes = new ByteArrayOutputStream();
      try (ObjectOutputStream output = new ObjectOutputStream(bytes)) {
        output.writeObject(original);
      }
      SharedResourceTypeStorable restored;
      try (ObjectInputStream input = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
        restored = (SharedResourceTypeStorable) input.readObject();
      }
      SharedResourceTypeStorable copy = new SharedResourceTypeStorable();
      copy.setAllFieldsFromData(restored);
      assertEquals(original.isCompatibilityModeEnabled(), restored.isCompatibilityModeEnabled());
      assertEquals(original.isCompatibilityModeEnabled(), copy.isCompatibilityModeEnabled());
      assertEquals(original.getCompatibilityModeEnv(), restored.getCompatibilityModeEnv());
      assertEquals(original.getCompatibilityModeEnv(), copy.getCompatibilityModeEnv());
    }
  }
}
