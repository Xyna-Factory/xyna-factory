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

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import org.easymock.classextension.EasyMock;

import com.gip.xyna.FutureExecution;
import com.gip.xyna.XynaFactory;
import com.gip.xyna.XynaFactoryBase;
import com.gip.xyna.idgeneration.IDGenerator;
import com.gip.xyna.xnwh.persistence.ODS;
import com.gip.xyna.xnwh.persistence.ODSConnection;
import com.gip.xyna.xnwh.persistence.ODSConnectionType;
import com.gip.xyna.xnwh.xclusteringservices.lockinginterface.DatabaseLock;
import com.gip.xyna.xprc.xpce.planning.Capacity;
import com.gip.xyna.xprc.xsched.CapacityManagement.State;
import com.gip.xyna.xprc.xsched.CapacityStorable;

import junit.framework.TestCase;

public class CMLegacyLocalFlagTest extends TestCase {

  private XynaFactoryBase previousFactory;

  @Override
  protected void setUp() {
    previousFactory = XynaFactory.getInstance();
    FutureExecution future = EasyMock.createMock(FutureExecution.class);
    EasyMock.expect(future.nextId()).andReturn(1).anyTimes();
    EasyMock.replay(future);
    XynaFactoryBase factory = EasyMock.createMock(XynaFactoryBase.class);
    EasyMock.expect(factory.getFutureExecution()).andReturn(future).anyTimes();
    EasyMock.replay(factory);
    XynaFactory.setInstance(factory);

    IDGenerator generator = EasyMock.createMock(IDGenerator.class);
    AtomicLong ids = new AtomicLong();
    EasyMock.expect(generator.getUniqueId()).andAnswer(ids::incrementAndGet).anyTimes();
    EasyMock.replay(generator);
    EasyMock.reset(factory);
    EasyMock.expect(factory.getIDGenerator()).andReturn(generator).anyTimes();
    EasyMock.replay(factory);
  }

  @Override
  protected void tearDown() {
    XynaFactory.setInstance(previousFactory);
  }

  public void testCreationStoresAndReportsFlagWithoutChangingDistribution() throws Exception {
    for (boolean local : new boolean[] { false, true }) {
      List<CapacityStorable> persisted = new ArrayList<>();
      ODSConnection connection = EasyMock.createMock(ODSConnection.class);
      connection.ensurePersistenceLayerConnectivity(CapacityStorable.class);
      EasyMock.expectLastCall();
      EasyMock.expect(connection.persistObject(EasyMock.isA(CapacityStorable.class))).andAnswer(() -> {
        persisted.add((CapacityStorable) EasyMock.getCurrentArguments()[0]);
        return true;
      }).times(2);
      connection.commit();
      connection.closeConnection();
      ODS ods = EasyMock.createMock(ODS.class);
      EasyMock.expect(ods.openConnection(ODSConnectionType.DEFAULT)).andReturn(connection);
      DatabaseLock lock = EasyMock.createMock(DatabaseLock.class);
      lock.lock();
      lock.unlock();
      EasyMock.replay(connection, ods, lock);
      CapacityStorableQueries queries = new CapacityStorableQueries() {
        @Override
        public List<CapacityStorable> loadAllByName(ODSConnection con, String name) {
          return Collections.emptyList();
        }
      };
      CapacityCache cache = new CapacityCache();
      CMLocal manager = new CMLocal(ods, cache, 1, queries, lock) {
        @Override
        public boolean isClustered() {
          return true;
        }

        @Override
        protected List<Integer> getAllBindings() {
          return List.of(1, 2);
        }

        @Override
        protected void notifyScheduler() {
        }
      };
      assertTrue(manager.addCapacity("capacity", 5, State.ACTIVE, local));
      assertEquals(2, persisted.size());
      assertEquals(3, persisted.get(0).getCardinality());
      assertEquals(2, persisted.get(1).getCardinality());
      for (CapacityStorable capacity : persisted) {
        assertEquals(local, capacity.isLocal());
      }
      assertEquals(local, manager.getCapacityInformation("capacity").isLocal());
      assertEquals(local, manager.listCapacities().get(0).isLocal());
      cache.setCurrentSchedulingRun(1);
      assertTrue(cache.checkAllocationPossible(new Capacity("capacity", 3)));
      assertFalse(cache.checkAllocationPossible(new Capacity("capacity", 4)));
      EasyMock.verify(connection, ods, lock);
    }
  }

  public void testNewBindingPreservesFlagAndStartsWithZeroCardinality() throws Exception {
    List<CapacityStorable> existing = new ArrayList<>();
    for (boolean local : new boolean[] { false, true }) {
      CapacityStorable capacity = new CapacityStorable(1);
      capacity.setName(local ? "local" : "global");
      capacity.setCardinality(5);
      capacity.setState(State.DISABLED);
      capacity.setLocal(local);
      existing.add(capacity);
    }
    CapacityStorableQueries queries = new CapacityStorableQueries() {
      @Override
      public List<CapacityStorable> loadAllForUpdate(ODSConnection con) {
        return existing;
      }
    };
    ODSConnection connection = EasyMock.createMock(ODSConnection.class);
    connection.persistCollection(EasyMock.anyObject());
    connection.commit();
    EasyMock.replay(connection);
    List<CapacityStorable> added = UpdateAllCapacityStorables.addCapsForBinding(queries, 2).performUpdate(connection);
    assertEquals(2, added.size());
    for (CapacityStorable capacity : added) {
      assertEquals(capacity.getName().equals("local"), capacity.isLocal());
      assertEquals(State.DISABLED, capacity.getState());
      assertEquals(0, capacity.getCardinality());
      assertEquals(2, capacity.getBinding());
    }
    EasyMock.verify(connection);
  }
}
