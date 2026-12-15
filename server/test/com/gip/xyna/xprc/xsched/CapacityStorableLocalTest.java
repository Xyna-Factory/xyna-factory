/*
 * - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - -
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
package com.gip.xyna.xprc.xsched;

import java.lang.reflect.Proxy;
import java.sql.ResultSet;
import java.util.Arrays;

import junit.framework.TestCase;

public class CapacityStorableLocalTest extends TestCase {

  public void testReaderAndCopyPreserveLocalIncludingLegacyNull() throws Exception {
    for (Boolean local : Arrays.asList(null, Boolean.FALSE, Boolean.TRUE)) {
      ResultSet resultSet = (ResultSet) Proxy.newProxyInstance(ResultSet.class.getClassLoader(), new Class<?>[] { ResultSet.class },
          (proxy, method, args) -> {
            switch (method.getName()) {
              case "getBoolean":
                assertEquals(CapacityStorable.COL_LOCAL, args[0]);
                return Boolean.TRUE.equals(local);
              case "getInt":
                return 0;
              case "getLong":
                return 1L;
              case "getString":
                return args[0].equals(CapacityStorable.COL_STATE) ? "ACTIVE" : "capacity";
              default:
                throw new UnsupportedOperationException(method.getName());
            }
          });
      CapacityStorable restored = CapacityStorable.reader.read(resultSet);
      CapacityStorable copy = new CapacityStorable();
      copy.setAllFieldsFromData(restored);
      assertEquals(Boolean.TRUE.equals(local), restored.isLocal());
      assertEquals(restored.isLocal(), copy.isLocal());
    }
  }
}
