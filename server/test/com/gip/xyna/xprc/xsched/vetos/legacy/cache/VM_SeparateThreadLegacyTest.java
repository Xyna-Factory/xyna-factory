/*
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
 */
package com.gip.xyna.xprc.xsched.vetos.legacy.cache;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.gip.xyna.xprc.xsched.VetoInformationStorable;
import com.gip.xyna.xprc.xsched.scheduling.OrderInformation;
import com.gip.xyna.xprc.xsched.scheduling.XynaSchedulerCustomisationVetos;
import com.gip.xyna.xprc.xsched.selectvetos.VetoSearchResult;
import com.gip.xyna.xprc.xsched.selectvetos.VetoSelectImpl;
import com.gip.xyna.xprc.xsched.vetos.VetoAllocationResult;
import com.gip.xyna.xprc.xsched.vetos.VetoManagementAlgorithmType;
import com.gip.xyna.xprc.xsched.vetos.legacy.VM_SeparateThread;
import com.gip.xyna.xprc.xsched.vetos.legacy.cache.VetoCache.State;

import junit.framework.TestCase;

public class VM_SeparateThreadLegacyTest extends TestCase {

  public void testSharedNamesAreExclusiveAndPersisted() {
    Harness h = new Harness(0);
    OrderInformation first = order(1);
    OrderInformation second = order(2);
    List<String> exclusive = Arrays.asList("exclusive", "overlap");
    List<String> shared = Arrays.asList("shared", "overlap", "shared");

    h.hooks.beginScheduling(1);
    assertTrue(h.vm.allocateVetos(first, exclusive, shared, 10).isAllocated());
    assertEquals(3, h.cache.size());
    h.vm.finalizeAllocation(first, exclusive, shared);
    h.processor.exec();
    assertEquals(3, h.persistence.stored.size());
    VetoInformationStorable stored = h.persistence.stored.get("shared");
    assertEquals(Long.valueOf(1), stored.getUsingOrderId());
    assertTrue(stored.getSharedOrderIds().isEmpty());
    assertNull(stored.getPendingExclusiveOrderId());
    assertEquals(State.Used, h.cache.get("shared").getState());
    assertFalse(h.vm.allocateVetos(second, Collections.emptyList(), shared, 20).isAllocated());
    h.hooks.endScheduling();

    assertTrue(h.vm.freeVetos(first));
    h.processor.exec();
    assertTrue(h.persistence.stored.isEmpty());
    h.hooks.beginScheduling(2);
    assertTrue(h.vm.allocateVetos(second, Collections.emptyList(), shared, 20).isAllocated());
  }

  public void testUndoAndForcedFreeIncludeConvertedSharedNames() {
    Harness h = new Harness(0);
    List<String> names = Collections.singletonList("shared");
    h.hooks.beginScheduling(1);
    assertTrue(h.vm.allocateVetos(order(1), Collections.emptyList(), names, 10).isAllocated());
    h.vm.undoAllocation(order(1), Collections.emptyList(), names);
    assertEquals(State.Usable, h.cache.get("shared").getState());
    assertTrue(h.vm.allocateVetos(order(2), Collections.emptyList(), names, 20).isAllocated());
    h.vm.finalizeAllocation(order(2), Collections.emptyList(), names);
    h.processor.exec();
    assertTrue(h.vm.freeVetosForced(2));
    h.processor.exec();
    assertTrue(h.persistence.stored.isEmpty());
    assertNull(h.cache.get("shared"));
  }

  public void testSchedulerHooksReachOnlySelectedCache() {
    Harness h = new Harness(0);
    VetoCacheEntry entry = new VetoCacheEntry("unused", State.Local, 10);
    h.cache.addVetoIfAbsent(entry);
    com.gip.xyna.xprc.xsched.vetos.cache.VetoCache current =
        new com.gip.xyna.xprc.xsched.vetos.cache.VetoCache();
    current.init(0);
    current.setVetoCacheProcessor(new com.gip.xyna.xprc.xsched.vetos.cache.VCP_Local(current, null), false);
    h.hooks.setVetoCache(current);
    h.hooks.beginScheduling(3);
    assertEquals(State.Local, entry.getState());
    h.hooks.setLegacyVetoCache(h.cache);
    h.hooks.beginScheduling(4);
    assertEquals(State.Usable, entry.getState());
    h.hooks.endScheduling();
    assertEquals(State.Compare, entry.getState());
  }

  public void testUnsupportedModeSwitchesToLocal() {
    Harness h = new Harness(1);
    VCP_Unsupported unsupported = new VCP_Unsupported(h.cache, h.persistence);
    unsupported.setSchedulerNotification(() -> {});
    h.cache.setVetoCacheProcessor(unsupported, false);
    assertSame(VetoAllocationResult.UNSUPPORTED,
               h.vm.allocateVetos(order(1), Collections.singletonList("V"), 10));
    try {
      VetoManagementAlgorithmType.separateThread_legacy.switchClusteredLocal(
          h.vm, null, VetoManagementAlgorithmType.ClusterMode.Local);
      assertTrue(h.cache.getVetoCacheProcessor() instanceof VCP_Local);
      assertEquals(-1, h.persistence.initializedBinding);
      h.cache.getVetoCacheProcessor().setSchedulerNotification(() -> {});
      assertTrue(h.vm.allocateVetos(order(1), Collections.singletonList("V"), 10).isAllocated());
    } finally {
      h.cache.stopVetoCacheProcessor();
    }
  }

  public void testFailedInitializationKeepsUnsupportedMode() {
    Harness h = new Harness(1);
    VCP_Unsupported unsupported = new VCP_Unsupported(h.cache, h.persistence);
    unsupported.setSchedulerNotification(() -> {});
    h.cache.setVetoCacheProcessor(unsupported, false);
    h.persistence.initializationSucceeds = false;

    VetoManagementAlgorithmType.separateThread_legacy.switchClusteredLocal(
        h.vm, null, VetoManagementAlgorithmType.ClusterMode.Local);

    assertSame(unsupported, h.cache.getVetoCacheProcessor());
    assertEquals(-1, h.persistence.initializedBinding);
    assertSame(VetoAllocationResult.UNSUPPORTED,
               h.vm.allocateVetos(order(1), Collections.singletonList("V"), 10));
  }

  public void testClusteredConvertedSharedVetoIsExclusiveAcrossNodes() {
    Harness first = new Harness(1);
    Harness second = new Harness(2);
    VCP_Clustered firstProcessor = clusteredProcessor(first);
    VCP_Clustered secondProcessor = clusteredProcessor(second);
    firstProcessor.setRemoteImpl(secondProcessor.getLocal());
    secondProcessor.setRemoteImpl(firstProcessor.getLocal());
    first.cache.setVetoCacheProcessor(firstProcessor, false);
    second.cache.setVetoCacheProcessor(secondProcessor, false);
    List<String> shared = Collections.singletonList("V");

    first.hooks.beginScheduling(1);
    assertFalse(first.vm.allocateVetos(order(1), Collections.emptyList(), shared, 10).isAllocated());
    firstProcessor.exec();
    assertEquals(State.Local, first.cache.get("V").getState());
    assertEquals(State.Remote, second.cache.get("V").getState());
    first.hooks.beginScheduling(2);
    assertTrue(first.vm.allocateVetos(order(1), Collections.emptyList(), shared, 10).isAllocated());
    first.vm.finalizeAllocation(order(1), Collections.emptyList(), shared);
    firstProcessor.exec();
    secondProcessor.exec();
    assertEquals(Long.valueOf(1), second.cache.get("V").getVetoInformation().getUsingOrderId());
    second.hooks.beginScheduling(2);
    assertFalse(second.vm.allocateVetos(order(2), Collections.emptyList(), shared, 20).isAllocated());
    assertTrue(first.vm.freeVetos(order(1)));
    firstProcessor.exec();
    secondProcessor.exec();
    assertTrue(first.persistence.stored.isEmpty());
    assertTrue(second.persistence.stored.isEmpty());
  }

  private static VCP_Clustered clusteredProcessor(Harness h) {
    VCP_Clustered processor = new VCP_Clustered(h.cache, h.persistence, h.cache.getOwnBinding()) {
      @Override
      protected void startBatch() {
        // These synchronous peers are connected directly, without RMI startup replication.
      }

      @Override
      public boolean canAllocate() {
        return true;
      }
    };
    processor.setSchedulerNotification(() -> {});
    return processor;
  }

  private static OrderInformation order(long id) {
    return new OrderInformation(id, id, "legacy-test");
  }

  private static class Harness {
    final VetoCache cache = new VetoCache();
    final MemoryPersistence persistence = new MemoryPersistence();
    final VCP_Local processor;
    final VM_SeparateThread vm;
    final XynaSchedulerCustomisationVetos hooks = new XynaSchedulerCustomisationVetos();

    Harness(int binding) {
      cache.init(binding);
      processor = new VCP_Local(cache, persistence);
      processor.setSchedulerNotification(() -> {});
      cache.setVetoCacheProcessor(processor, false);
      vm = new VM_SeparateThread(cache);
      hooks.setLegacyVetoCache(cache);
    }
  }

  private static class MemoryPersistence implements VetoCachePersistence {
    final Map<String, VetoInformationStorable> stored = new HashMap<>();
    int initializedBinding;
    boolean initializationSucceeds = true;

    public void init() {}

    public int getOwnBinding() {
      return 1;
    }

    public boolean initVetoCache(int binding) {
      initializedBinding = binding;
      return initializationSucceeds;
    }

    public List<VetoCacheEntry> persist(List<VetoCacheEntry> toPersist, List<VetoCacheEntry> toDelete) {
      for (VetoCacheEntry entry : toDelete) {
        stored.remove(entry.getName());
      }
      for (VetoCacheEntry entry : toPersist) {
        stored.put(entry.getName(), VetoInformationStorable.fromVetoInformation.transform(entry.getVetoInformation()));
      }
      return Collections.emptyList();
    }

    public void cleanupVetoCache() {}

    public VetoSearchResult searchVetos(VetoSelectImpl select, int maxRows) {
      throw new UnsupportedOperationException("Search is not used by this test persistence");
    }

    public void appendInformation(StringBuilder sb) {
      sb.append("test persistence");
    }
  }
}
