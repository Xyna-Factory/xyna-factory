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
package com.gip.xyna.xnwh.sharedresources;

import java.util.HashMap;
import java.util.Map;

import com.gip.xyna.xnwh.sharedresources.CapacitySerializationFixtures.Capacity;
import com.gip.xyna.xnwh.sharedresources.CapacitySerializationFixtures.Order;
import com.gip.xyna.xnwh.sharedresources.CapacitySerializationFixtures.RenamedCapacity;

import junit.framework.TestCase;

public class KryoCapacityClassCompatibilityTest extends TestCase {

  private static final SharedResourceDefinition<Capacity> ORIGINAL = definition(Capacity.class);
  private static final SharedResourceDefinition<RenamedCapacity> RENAMED = definition(RenamedCapacity.class);
  private static final SharedResourceDefinition<com.gip.xyna.xnwh.sharedresources.relocated.CapacitySerializationFixtures.Capacity>
      RELOCATED = definition(com.gip.xyna.xnwh.sharedresources.relocated.CapacitySerializationFixtures.Capacity.class);


  public void testClassRenameIsCompatibleInBothDirections() {
    Capacity original = capacity();
    RenamedCapacity renamed = RENAMED.deserialize(ORIGINAL.serialize(original, (byte) 0), "id", 1L, (byte) 0).getValue();
    assertCapacity(renamed.cardinality, renamed.inuse, renamed.stateString, renamed.orders);

    Capacity restored = ORIGINAL.deserialize(RENAMED.serialize(renamed, (byte) 0), "id", 1L, (byte) 0).getValue();
    assertCapacity(restored.cardinality, restored.inuse, restored.stateString, restored.orders);
  }


  public void testPackageChangeIsCompatibleInBothDirections() {
    Capacity original = capacity();
    com.gip.xyna.xnwh.sharedresources.relocated.CapacitySerializationFixtures.Capacity relocated =
        RELOCATED.deserialize(ORIGINAL.serialize(original, (byte) 0), "id", 1L, (byte) 0).getValue();
    assertCapacity(relocated.cardinality, relocated.inuse, relocated.stateString, relocated.orders);

    Capacity restored = ORIGINAL.deserialize(RELOCATED.serialize(relocated, (byte) 0), "id", 1L, (byte) 0).getValue();
    assertCapacity(restored.cardinality, restored.inuse, restored.stateString, restored.orders);
  }


  private static <T> SharedResourceDefinition<T> definition(Class<T> type) {
    return new KryoSerializedSharedResourceDefinition<>("xyna.capacity", (byte) 0, type, Map.class, HashMap.class, Order.class);
  }


  private static Capacity capacity() {
    Order order = new Order();
    order.orderType = "test-order";
    order.capacityInstances = 2;
    order.transferableCapacityInstances = 1;
    order.receivedTransferableCapacityInstances = 1;
    Capacity capacity = new Capacity();
    capacity.cardinality = 7;
    capacity.inuse = 4;
    capacity.stateString = "ACTIVE";
    capacity.orders = new HashMap<>();
    capacity.orders.put(42L, order);
    return capacity;
  }


  private static void assertCapacity(int cardinality, int inuse, String stateString, Map<Long, Order> orders) {
    assertEquals(7, cardinality);
    assertEquals(4, inuse);
    assertEquals("ACTIVE", stateString);
    assertEquals(1, orders.size());
    Order order = orders.get(42L);
    assertNotNull(order);
    assertEquals("test-order", order.orderType);
    assertEquals(2, order.capacityInstances);
    assertEquals(1, order.transferableCapacityInstances);
    assertEquals(1, order.receivedTransferableCapacityInstances);
  }
}
