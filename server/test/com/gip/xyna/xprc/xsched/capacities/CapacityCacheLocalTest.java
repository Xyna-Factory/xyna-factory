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
package com.gip.xyna.xprc.xsched.capacities;

import java.util.Arrays;

import com.gip.xyna.xprc.xsched.CapacityManagement.State;
import com.gip.xyna.xprc.xsched.CapacityStorable;
import com.gip.xyna.xprc.xsched.capacities.CapacityCache.CapacityEntryInformation;

import junit.framework.TestCase;

public class CapacityCacheLocalTest extends TestCase {

  public void testLocalFlagIsLoadedCopiedAndRefreshed() {
    CapacityStorable storable = new CapacityStorable(1);
    storable.setName("capacity");
    storable.setCardinality(2);
    storable.setLocal(true);
    CapacityCache cache = new CapacityCache();
    cache.refresh(Arrays.asList(storable), 1);

    CapacityEntryInformation snapshot = cache.getCapacityEntryInformation("capacity");
    assertTrue(cache.get("capacity").getCapacityInformation().isLocal());
    assertTrue(cache.listCapacities().get("capacity").isLocal());
    assertTrue(snapshot.isLocal());
    assertTrue(snapshot.getCapacityInformation().isLocal());

    storable.setLocal(false);
    CapacityStorables storables = new CapacityStorables(1);
    storables.add(storable);
    cache.refresh(storables);
    assertFalse(cache.get("capacity").getCapacityInformation().isLocal());
    assertFalse(cache.getCapacityEntryInformation("capacity").getCapacityInformation().isLocal());
    assertTrue(snapshot.getCapacityInformation().isLocal());

    storable.setLocal(true);
    cache.refresh(storables);
    assertTrue(cache.get("capacity").getCapacityInformation().isLocal());
    assertTrue(cache.getCapacityEntryInformation("capacity").getCapacityInformation().isLocal());
  }

  public void testExplicitAndLegacyConstructors() {
    CapacityEntryInformation local = new CapacityEntryInformation("capacity", 2, 2, State.ACTIVE, 2, 0, 0, true);
    CapacityEntryInformation legacy = new CapacityEntryInformation("capacity", 2, 2, State.ACTIVE, 2, 0, 0);
    assertTrue(local.getCapacityInformation().isLocal());
    assertFalse(legacy.getCapacityInformation().isLocal());
  }
}
