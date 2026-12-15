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
 * - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - -
 */
package com.gip.xyna.xprc.xsched.capacities;



import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.stream.Collectors;

import org.apache.log4j.Logger;

import com.gip.xyna.CentralFactoryLogging;
import com.gip.xyna.xfmg.xods.configuration.DocumentationLanguage;
import com.gip.xyna.xfmg.xods.configuration.XynaProperty;
import com.gip.xyna.xfmg.xods.configuration.XynaPropertyUtils.XynaPropertyDuration;
import com.gip.xyna.XynaFactory;
import com.gip.xyna.utils.exceptions.XynaException;
import com.gip.xyna.xnwh.exceptions.XNWH_SharedResourceInstanceAlreadyExists;
import com.gip.xyna.xnwh.exceptions.XNWH_SharedResourceInstanceDoesNotExist;
import com.gip.xyna.xnwh.sharedresources.ConvertingSharedResourceDefinition;
import com.gip.xyna.xnwh.sharedresources.KryoSerializedSharedResourceDefinition;
import com.gip.xyna.xnwh.sharedresources.SharedResourceDefinition;
import com.gip.xyna.xnwh.sharedresources.SharedResourceInstance;
import com.gip.xyna.xnwh.sharedresources.SharedResourceManagement;
import com.gip.xyna.xnwh.sharedresources.SharedResourceRequestResult;
import com.gip.xyna.xnwh.sharedresources.SharedResourceSynchronizer;
import com.gip.xyna.xnwh.sharedresources.VersionedSharedResourceDefinition;
import com.gip.xyna.xprc.XynaOrderServerExtension;
import com.gip.xyna.xprc.exceptions.XPRC_CAPACITY_ALREADY_DEFINED;
import com.gip.xyna.xprc.exceptions.XPRC_ChangeCapacityCardinalityFailedTooManyInuse_TryAgain;
import com.gip.xyna.xprc.exceptions.XPRC_ChangeCapacityCardinalityFailedTooManyInuse_TryChangeState;
import com.gip.xyna.xprc.exceptions.XPRC_Scheduler_CapacityMissingException;
import com.gip.xyna.xprc.exceptions.XPRC_Scheduler_TooHighCapacityCardinalityException;
import com.gip.xyna.xprc.xpce.planning.Capacity;
import com.gip.xyna.xprc.xsched.CapacityInformation;
import com.gip.xyna.xprc.xsched.CapacityManagement;
import com.gip.xyna.xprc.xsched.CapacityManagement.CapacityProblemReaction;
import com.gip.xyna.xprc.xsched.CapacityManagement.State;
import com.gip.xyna.xprc.xsched.capacities.SharedResourceFreeCapacitiesRequest.CapacityMethod;
import com.gip.xyna.xprc.xsched.ExtendedCapacityUsageInformation;
import com.gip.xyna.xprc.xsched.SchedulingData;
import com.gip.xyna.xprc.xsched.scheduling.CapacityReservation;
import com.gip.xyna.xprc.xsched.scheduling.OrderInformation;



public class CMSharedResource implements CapacityManagementInterface {

  private static final byte CAPACITY_V0_VERSION = SharedResourceInstance.LEGACY_VERSION;
  private static final byte CAPACITY_V1_VERSION = 1;
  private static final SharedResourceDefinition<SharedResourceCapacity> CAPACITY_V0_DEFINITION =
      new ConvertingSharedResourceDefinition<>(
          new KryoSerializedSharedResourceDefinition<>(CapacityManagement.XYNA_CAPACITY_SR, CAPACITY_V0_VERSION,
                                                       SharedResourceCapacityV0.class, Map.class, HashMap.class, Order.class),
          CMSharedResource::fromV0, CMSharedResource::toV0);
  private static final SharedResourceDefinition<SharedResourceCapacity> CAPACITY_V1_DEFINITION =
      new KryoSerializedSharedResourceDefinition<>(CapacityManagement.XYNA_CAPACITY_SR, CAPACITY_V1_VERSION,
                                                   SharedResourceCapacity.class, Map.class, HashMap.class, Order.class);

  private static final VersionedSharedResourceDefinition<SharedResourceCapacity> VERSIONED_CAPACITY_DEFINITION =
      new VersionedSharedResourceDefinition<>(CAPACITY_V0_VERSION, CAPACITY_V0_DEFINITION, CAPACITY_V1_VERSION, CAPACITY_V1_DEFINITION);
  public static final SharedResourceDefinition<SharedResourceCapacity> XYNA_CAP_SR_DEF = VERSIONED_CAPACITY_DEFINITION;

  private static final Logger logger = CentralFactoryLogging.getLogger(CMSharedResource.class);
  static final XynaPropertyDuration KNOWN_STATES_MAX_AGE =
      new XynaPropertyDuration("xprc.xsched.capacities.sharedresource.knownStatesMaxAge", "1 s", TimeUnit.MILLISECONDS)
          .setDefaultDocumentation(DocumentationLanguage.EN,
                                   "Maximum age of capacity states remembered by the SharedResource capacity management. "
                                       + "They are used to check whether the capacities of an order are available before its vetos are "
                                       + "allocated. The capacities are then allocated atomically right before the order is started. "
                                       + "Changes on this node invalidate the remembered states immediately, changes on other nodes "
                                       + "are noticed after this time at the latest. 0 disables remembering.")
          .setDefaultDocumentation(DocumentationLanguage.DE,
                                   "Maximales Alter von gemerkten Capacity Zustaenden des SharedResource CapacityManagements. "
                                       + "Mit ihnen wird geprueft, ob die Capacities eines Auftrags verfuegbar sind, bevor seine Vetos "
                                       + "alloziert werden. Die Capacities werden dann atomar direkt vor dem Start des Auftrags alloziert. "
                                       + "Aenderungen von diesem Knoten werden sofort erkannt, Aenderungen von anderen Knoten "
                                       + "spaetestens nach dieser Zeitspanne. 0 deaktiviert das Merken.");

  private final CapacityStore store;
  private final LongSupplier knownStatesMaxAge;
  private final LongSupplier clock;

  private final Set<Long> skipUndoSet = new HashSet<>();
  /** orders whose capacity allocation was checked by prepareCapacityAllocation, but not yet committed */
  private final Set<Long> preparedOrders = ConcurrentHashMap.newKeySet();
  private final CMSharedResourceConsistencyManagement consistencyMgmt;

  private final Object knownStatesLock = new Object();
  /** guarded by knownStatesLock. A null capacity means that the capacity did not exist. */
  private final Map<String, KnownCapacityState> knownStates = new HashMap<>();
  /** guarded by knownStatesLock. Incremented on each invalidation so that concurrent reads do not publish outdated states */
  private long knownStatesGeneration;


  public CMSharedResource() {
    this(new SrmCapacityStore(XynaFactory.getInstance().getXynaNetworkWarehouse().getSharedResourceManagement()),
         KNOWN_STATES_MAX_AGE::getMillis, System::currentTimeMillis);
  }


  CMSharedResource(CapacityStore store, LongSupplier knownStatesMaxAge, LongSupplier clock) {
    this.store = store;
    this.knownStatesMaxAge = knownStatesMaxAge;
    this.clock = clock;
    consistencyMgmt = new CMSharedResourceConsistencyManagement(this::processFreecapacityRequest);
  }

  public static SharedResourceRequestResult<SharedResourceCapacity> copyCapacitiesTo(
      SharedResourceSynchronizer synchronizer, List<CapacityInformation> capacities, boolean compatibilityMode) {
    List<SharedResourceInstance<SharedResourceCapacity>> data = new ArrayList<>();
    long now = System.currentTimeMillis();
    byte version = VERSIONED_CAPACITY_DEFINITION.getWriteVersion(compatibilityMode);
    for (CapacityInformation info : capacities) {
      SharedResourceCapacity value = new SharedResourceCapacity(info.getCardinality(), info.getState().toString());
      data.add(new SharedResourceInstance<>(info.getName(), now, value, version));
    }
    return synchronizer.create(XYNA_CAP_SR_DEF, data);
  }


  /**
   * Only checks the capacities against remembered (at most {@link #KNOWN_STATES_MAX_AGE} old) capacity states without
   * allocating them, so that orders waiting for other resources do not write to the shared resource.
   * The allocation is done by {@link #commitCapacityAllocation(OrderInformation, SchedulingData)}.
   */
  @Override
  public CapacityAllocationResult prepareCapacityAllocation(OrderInformation orderInformation, SchedulingData schedulingData) {
    if (schedulingData == null) {
      throw new IllegalArgumentException("SchedulingData may not be null when allocating capacity");
    }
    if (!schedulingData.needsCapacities()) {
      return allocateCapacities(orderInformation, schedulingData);
    }
    AllocateCapacitiesInformationContainer allocInfo =
        AllocateCapacitiesInformationContainer.createAllocateCapacitiesInformationContainer(orderInformation, schedulingData);
    preparedOrders.add(allocInfo.orderId);
    Map<String, SharedResourceCapacity> states = getKnownStates(allocInfo.ids);
    if (states == null) {
      //commit decides
      return CapacityAllocationResult.SUCCESS;
    }
    for (String id : allocInfo.ids) {
      SharedResourceCapacity capacity = states.get(id);
      if (capacity == null) {
        switch (XynaProperty.SCHEDULER_UNDEFINED_CAPACITY_REACTION.get()) {
          case Schedule :
            continue;
          case Wait :
            return new CapacityAllocationResult(id, allocInfo.totalCapacityMap.getOrDefault(id, 0), 0, true);
          case Fail :
          default :
            //commit decides
            return CapacityAllocationResult.SUCCESS;
        }
      }
      SharedResourceInstance<SharedResourceCapacity> instance = new SharedResourceInstance<>(id, 0L, capacity);
      allocInfo.reset();
      if (capacityDisabled(instance, allocInfo)) {
        return new CapacityAllocationResult(allocInfo.capNameOfDisabled, allocInfo.capDemandDisabled, 0, true);
      }
      if (capacityInsufficient(instance, allocInfo)) {
        CapacityAllocationResult result = createCapacityAllocationResultInsufficient(allocInfo);
        if (result.getXynaException() != null) {
          //remembered state may be outdated, only commit may fail the order
          return CapacityAllocationResult.SUCCESS;
        }
        return result;
      }
    }
    return CapacityAllocationResult.SUCCESS;
  }


  @Override
  public CapacityAllocationResult commitCapacityAllocation(OrderInformation orderInformation, SchedulingData schedulingData) {
    if (!preparedOrders.remove(orderInformation.getOrderId())) {
      //nothing deferred
      return CapacityAllocationResult.SUCCESS;
    }
    return allocateCapacities(orderInformation, schedulingData);
  }


  private Map<String, SharedResourceCapacity> getKnownStates(List<String> ids) {
    long maxAge = knownStatesMaxAge.getAsLong();
    long now = clock.getAsLong();
    Map<String, SharedResourceCapacity> result = new HashMap<>();
    List<String> idsToRead = new ArrayList<>();
    long generation;
    synchronized (knownStatesLock) {
      generation = knownStatesGeneration;
      for (String id : ids) {
        KnownCapacityState known = knownStates.get(id);
        if (known != null && maxAge > 0 && now - known.observedAt < maxAge) {
          result.put(id, known.capacity);
        } else {
          idsToRead.add(id);
        }
      }
    }
    if (idsToRead.isEmpty()) {
      return result;
    }
    SharedResourceRequestResult<SharedResourceCapacity> readResult = store.read(idsToRead);
    if (!readResult.isSuccess() || readResult.getResources() == null) {
      logger.warn("could not read capacities " + idsToRead, readResult.getException());
      return null;
    }
    Map<String, SharedResourceCapacity> readStates = new HashMap<>();
    for (String id : idsToRead) {
      readStates.put(id, null);
    }
    for (SharedResourceInstance<SharedResourceCapacity> instance : readResult.getResources()) {
      readStates.put(instance.getId(), copy(instance.getValue()));
    }
    result.putAll(readStates);
    if (maxAge > 0) {
      synchronized (knownStatesLock) {
        if (generation == knownStatesGeneration) {
          for (Entry<String, SharedResourceCapacity> entry : readStates.entrySet()) {
            knownStates.put(entry.getKey(), new KnownCapacityState(entry.getValue(), now));
          }
        }
      }
    }
    return result;
  }


  private void invalidateKnownStates() {
    synchronized (knownStatesLock) {
      knownStatesGeneration++;
      knownStates.clear();
    }
  }


  private SharedResourceRequestResult<SharedResourceCapacity> update(List<String> ids,
                                                                     Function<SharedResourceInstance<SharedResourceCapacity>, SharedResourceInstance<SharedResourceCapacity>> update) {
    try {
      return store.update(ids, update);
    } finally {
      invalidateKnownStates();
    }
  }


  private SharedResourceRequestResult<SharedResourceCapacity> create(List<SharedResourceInstance<SharedResourceCapacity>> data) {
    try {
      return store.create(data);
    } finally {
      invalidateKnownStates();
    }
  }


  private SharedResourceRequestResult<SharedResourceCapacity> delete(List<String> ids) {
    try {
      return store.delete(ids);
    } finally {
      invalidateKnownStates();
    }
  }


  static SharedResourceCapacity copy(SharedResourceCapacity value) {
    if (value == null) {
      return null;
    }
    SharedResourceCapacity copy = new SharedResourceCapacity(value.cardinality, value.stateString);
    copy.inuse = value.inuse;
    copy.local = value.local;
    if (value.orders != null) {
      for (Entry<Long, Order> entry : value.orders.entrySet()) {
        copy.orders.put(entry.getKey(), entry.getValue() == null ? null : entry.getValue().copy());
      }
    }
    return copy;
  }


  @Override
  public CapacityAllocationResult allocateCapacities(OrderInformation orderInformation, SchedulingData schedulingData) {
    if (schedulingData == null) {
      throw new IllegalArgumentException("SchedulingData may not be null when allocating capacity");
    }

    if (schedulingData.isHasAcquiredCapacities() && schedulingData.mustAcquireCapacitiesOnlyOnce()) {
      logger.warn(CMAbstract.TRIED_TO_AQUIRE_TWICE_EXCEPTION_MESSAGE + orderInformation);
    }

    if (!schedulingData.needsCapacities()) {
      schedulingData.setHasAcquiredCapacities(true);
      return CapacityAllocationResult.SUCCESS;
    }
    Long now = System.currentTimeMillis();
    AllocateCapacitiesInformationContainer allocInfo;
    allocInfo = AllocateCapacitiesInformationContainer.createAllocateCapacitiesInformationContainer(orderInformation, schedulingData);
    Function<SharedResourceInstance<SharedResourceCapacity>, SharedResourceInstance<SharedResourceCapacity>> update;
    update = (currentResource) -> {
      allocInfo.reset();
      if (capacityDisabled(currentResource, allocInfo) || capacityInsufficient(currentResource, allocInfo)) {
        return null;
      }

      allocRegularCapacities(currentResource, allocInfo);
      return new SharedResourceInstance<>(currentResource.getId(), now, currentResource.getValue());
    };
    SharedResourceRequestResult<SharedResourceCapacity> result = update(allocInfo.ids, update);
    if (!result.isSuccess() && result.getException() instanceof XNWH_SharedResourceInstanceDoesNotExist
        && XynaProperty.SCHEDULER_UNDEFINED_CAPACITY_REACTION.get() == CapacityProblemReaction.Schedule) {
      XNWH_SharedResourceInstanceDoesNotExist ex = (XNWH_SharedResourceInstanceDoesNotExist) result.getException();
      allocInfo.ids.removeAll(ex.getIds());
      if(allocInfo.ids.isEmpty()) {
        result = new SharedResourceRequestResult<>(true, null, null);
      } else {
        result = update(allocInfo.ids, update);
      }
    }
    if (!result.isSuccess()) { 
      return handleFailedAllocation(result, allocInfo);
    }
    if (!allocInfo.ids.isEmpty() && schedulingData.getMultiAllocationCapacities() != null) {
      return handleMultiAllocationCapacities(allocInfo, schedulingData);
    }
    schedulingData.setHasAcquiredCapacities(true);
    return CapacityAllocationResult.SUCCESS;
  }


  private CapacityAllocationResult handleMultiAllocationCapacities(AllocateCapacitiesInformationContainer allocInfo,
                                                                   SchedulingData schedulingData) {
    AllocationContainer allocationContainer = new AllocationContainer();
    int minAllocs = schedulingData.getMultiAllocationCapacities().getMinAllocation();
    allocationContainer.allocations = minAllocs;
    Function<SharedResourceInstance<SharedResourceCapacity>, SharedResourceInstance<SharedResourceCapacity>> update;
    if (schedulingData.getMultiAllocationCapacities().getCapacities().size() == 1) {
      boolean transferable = schedulingData.getMultiAllocationCapacities().isTransferable();
      int cardinality = schedulingData.getMultiAllocationCapacities().getCapacities().get(0).getCardinality();
      int maxWantAllocations = schedulingData.getMultiAllocationCapacities().getMaxAllocation() - minAllocs;
      //only one capacity to allocate
      update = (currentResource) -> {
        allocInfo.reset();
        int free = currentResource.getValue().cardinality - currentResource.getValue().inuse;
        int maxPosAllocations = free / cardinality;
        int maxAllocations = Math.min(maxWantAllocations, maxPosAllocations) * cardinality;
        currentResource.getValue().inuse += maxAllocations;
        currentResource.getValue().orders.get(allocInfo.orderId).capacityInstances += transferable ? 0 : maxAllocations;
        currentResource.getValue().orders.get(allocInfo.orderId).transferableCapacityInstances += transferable ? maxAllocations : 0;
        if (logger.isDebugEnabled()) {
          logger.debug("allocated " + maxAllocations + " multi capacities for order " + allocInfo.orderId);
        }
        allocationContainer.allocations = Math.max(minAllocs, maxAllocations + minAllocs);
        return currentResource;
      };
      update(allocInfo.ids, update);
    } else {
      executeMultiAllocation(allocInfo, schedulingData, allocationContainer);
    }
    
    schedulingData.getMultiAllocationCapacities().setAllocations(allocationContainer.allocations);
    schedulingData.setHasAcquiredCapacities(true);
    return CapacityAllocationResult.SUCCESS;
  }


  private SharedResourceRequestResult<SharedResourceCapacity> executeMultiAllocation(AllocateCapacitiesInformationContainer allocInfo,
                                                                                     SchedulingData schedulingData,
                                                                                     AllocationContainer allocationContainer) {

    SharedResourceRequestResult<SharedResourceCapacity> lastSuccess = null;
    Function<SharedResourceInstance<SharedResourceCapacity>, SharedResourceInstance<SharedResourceCapacity>> update;
    MultiAllocationCapacities multiAlloc = schedulingData.getMultiAllocationCapacities();
    Map<String, Integer> allocMap = new HashMap<>();
    for (Capacity cap : multiAlloc.getCapacities()) {
      allocMap.put(cap.getCapName(), cap.getCardinality());
    }
    update = (currentResource) -> {
      allocInfo.reset();
      int cardinality = allocMap.get(currentResource.getId());
      int free = currentResource.getValue().cardinality - currentResource.getValue().inuse;
      if (free / cardinality <= 0) {
        return null;
      }
      boolean transferable = multiAlloc.isTransferable();
      currentResource.getValue().inuse += cardinality;
      currentResource.getValue().orders.get(allocInfo.orderId).capacityInstances += transferable ? 0 : cardinality;
      currentResource.getValue().orders.get(allocInfo.orderId).transferableCapacityInstances += transferable ? cardinality : 0;
      return currentResource;
    };
    for (int i = multiAlloc.getMinAllocation(); i < multiAlloc.getMaxAllocation(); i++) {
      SharedResourceRequestResult<SharedResourceCapacity> result = update(allocInfo.ids, update);
      if (!result.isSuccess()) {
        return lastSuccess;
      }
      lastSuccess = result;
      allocationContainer.allocations++;
    }
    return lastSuccess;
  }


  private CapacityAllocationResult handleFailedAllocation(SharedResourceRequestResult<SharedResourceCapacity> result,
                                                          AllocateCapacitiesInformationContainer allocInfo) {
    skipUndoSet.add(allocInfo.orderId);
    if (result.getException() != null && result.getException() instanceof XNWH_SharedResourceInstanceDoesNotExist) {
      return createCapacityAllocationResultMissingCap(allocInfo);
    }
    if (allocInfo.capNameOfDisabled != null) {
      return new CapacityAllocationResult(allocInfo.capNameOfDisabled, allocInfo.capDemandDisabled, 0, true);
    }
    if (allocInfo.capNameInsufficent != null) {
      return createCapacityAllocationResultInsufficient(allocInfo);
    }
    if (logger.isWarnEnabled()) {
      logger.warn("Capacity allocation failed, but could not determine reason. Result: " + result + ", allocInfo: " + allocInfo);
    }
    Exception orgEx = result.getException();
    XynaException ex = orgEx != null && orgEx instanceof XynaException ? (XynaException)orgEx : null;
    return new CapacityAllocationResult(allocInfo.totalCapacityMap.keySet().stream().findFirst().orElse("<UNKNOWN>"), ex);
  }


  private void allocRegularCapacities(SharedResourceInstance<SharedResourceCapacity> instance,
                                      AllocateCapacitiesInformationContainer allocInfo) {
    Order order = instance.getValue().orders.computeIfAbsent(allocInfo.orderId, (x) -> new Order());
    int regularCapacityInstances = allocInfo.regularCapacityMap.getOrDefault(instance.getId(), 0);
    int transferCapacityInstances = allocInfo.transferCapacityMap.getOrDefault(instance.getId(), 0);
    int transferReceivedCapacityInstances = order.receivedTransferableCapacityInstances;
    int newAllocations = regularCapacityInstances + transferCapacityInstances - transferReceivedCapacityInstances;
    if (logger.isDebugEnabled()) {
      logger.debug("Allocating regular capacities for " + allocInfo.orderId + " - " + instance.getId() //
          + ". inuse: " + instance.getValue().inuse //
          + ", order.capacityInstances: " + order.capacityInstances //
          + ", order.transferableCapacityInstances: " + order.transferableCapacityInstances // 
          + ", order.receivedTransferableCapacityInstances: " + transferReceivedCapacityInstances //
          + ", NewAllocations: " + newAllocations + "(" + regularCapacityInstances + "+" + transferCapacityInstances + "-"
          + transferReceivedCapacityInstances + ")"); //
    }
    order.orderType = allocInfo.orderType;
    order.capacityInstances += regularCapacityInstances;
    order.transferableCapacityInstances += transferCapacityInstances;
    int remainingTransferRecieved = transferReceivedCapacityInstances - regularCapacityInstances - transferCapacityInstances;
    order.receivedTransferableCapacityInstances = Math.max(0, remainingTransferRecieved);
    instance.getValue().inuse += newAllocations;
    if (logger.isDebugEnabled()) {
      logger.debug("Allocated  regular capacities for " + allocInfo.orderId + " - " + instance.getId() //
          + ". inuse: " + instance.getValue().inuse //
          + ", order.capacityInstances: " + order.capacityInstances //
          + ", order.transferableCapacityInstances: " + order.transferableCapacityInstances //
          + ", order.receivedTransferableCapacityInstances: " + order.receivedTransferableCapacityInstances);//
    }
  }


  private boolean capacityInsufficient(SharedResourceInstance<SharedResourceCapacity> x, AllocateCapacitiesInformationContainer allocInfo) {
    String capName = x.getId();
    int inUse = x.getValue().inuse;
    int cardinality = x.getValue().cardinality;
    int free = cardinality - inUse;
    Order order = x.getValue().orders.getOrDefault(allocInfo.orderId, new Order());
    int transfered = order.receivedTransferableCapacityInstances;
    int demand = allocInfo.totalCapacityMap.getOrDefault(capName, 0) - transfered;
    if (free < demand) {
      allocInfo.capNameInsufficent = capName;
      allocInfo.maxCardinalityInsufficient = cardinality;
      allocInfo.capFreeInsufficent = free;
      allocInfo.capDemandInsufficient = demand;
      if (logger.isDebugEnabled()) {
        logger.debug("Insufficient capacities for " + allocInfo.orderId + " - " + capName //
            + ". f/d/t: " + free + "/" + demand + "/" + transfered + " map: " + allocInfo.totalCapacityMap.getOrDefault(capName, 0));
      }
      return true;
    }
    return false;
  }


  private boolean capacityDisabled(SharedResourceInstance<SharedResourceCapacity> x, AllocateCapacitiesInformationContainer allocInfo) {
    String state = x.getValue().stateString;
    if (State.DISABLED.toString().equals(state)) {
      allocInfo.capNameOfDisabled = x.getId();
      allocInfo.capDemandDisabled = allocInfo.totalCapacityMap.get(x.getId());
      return true;
    }
    return false;
  }


  private CapacityAllocationResult createCapacityAllocationResultMissingCap(AllocateCapacitiesInformationContainer allocInfo) {
    String capName = allocInfo.capNameOfMissing;
    int demand = allocInfo.capDemandDisabled;
    switch (XynaProperty.SCHEDULER_UNDEFINED_CAPACITY_REACTION.get()) {
      case Schedule :
        return CapacityAllocationResult.SUCCESS;
      case Wait :
        return new CapacityAllocationResult(capName, demand, 0, true);
      case Fail :
      default :
        return new CapacityAllocationResult(capName, new XPRC_Scheduler_CapacityMissingException(capName));
    }
  }


  private CapacityAllocationResult createCapacityAllocationResultInsufficient(AllocateCapacitiesInformationContainer allocInfo) {
    String capName = allocInfo.capNameInsufficent;
    int numFree = allocInfo.capFreeInsufficent;
    int demand = allocInfo.capDemandInsufficient;

    if (allocInfo.maxCardinalityInsufficient >= demand) {
      return new CapacityAllocationResult(capName, demand, numFree, false);
    }

    switch (XynaProperty.SCHEDULER_UNSUFFICIENT_CAPACITY_REACTION.get()) {
      case Schedule :
        return new CapacityAllocationResult(capName, demand, numFree, false);
      case Wait :
        return new CapacityAllocationResult(capName, 0, numFree, true);
      case Fail :
      default :
        return new CapacityAllocationResult(capName, new XPRC_Scheduler_TooHighCapacityCardinalityException(capName, demand));
    }
  }


  @Override
  public void undoAllocation(OrderInformation orderInformation, SchedulingData schedulingData) {
    if (preparedOrders.remove(orderInformation.getOrderId())) {
      skipUndoSet.remove(orderInformation.getOrderId());
      if (logger.isDebugEnabled()) {
        logger.debug("Skipping undo of capacity allocation for order " + orderInformation.getOrderId()
            + " because capacities were only prepared");
      }
      return;
    }
    if (skipUndoSet.contains(orderInformation.getOrderId())) {
      skipUndoSet.remove(orderInformation.getOrderId());
      if (logger.isDebugEnabled()) {
        logger.debug("Skipping undo of capacity allocation for order " + orderInformation.getOrderId()
            + " because allocation was not fully successful");
      }
      return;
    }
    SharedResourceRequestResult<SharedResourceCapacity> readResult = store.readAll();
    if (!readResult.isSuccess() || readResult.getResources() == null) {
      logger.error("could not read capacities.", readResult.getException());
      return;
    }
    Long now = System.currentTimeMillis();
    Long orderId = orderInformation.getOrderId();
    List<String> ids = getIds(readResult.getResources(), orderId);
    Function<SharedResourceInstance<SharedResourceCapacity>, SharedResourceInstance<SharedResourceCapacity>> update;
    update = (currentResoruce) -> {
      Order order = currentResoruce.getValue().orders.get(orderId);
      currentResoruce.getValue().inuse -= order.capacityInstances + order.transferableCapacityInstances;
      currentResoruce.getValue().orders.remove(orderId);
      return new SharedResourceInstance<>(currentResoruce.getId(), now, currentResoruce.getValue());
    };
    SharedResourceRequestResult<SharedResourceCapacity> updateResult = update(ids, update);
    if (!updateResult.isSuccess()) {
      logger.error("could not undo capacity allocation.");
    } else {
      schedulingData.setHasAcquiredCapacities(false);
    }
  }


  @Override
  public boolean freeTransferableCapacities(XynaOrderServerExtension xo) {
    return freeTransferableCapaictiesInternal(xo.getId(), true);
  }


  private boolean freeTransferableCapaictiesInternal(long orderId, boolean queueOnError) {
    SharedResourceRequestResult<SharedResourceCapacity> readResult = store.readAll();
    if (!readResult.isSuccess() || readResult.getResources() == null) {
      logger.error("could not read capacities.", readResult.getException());
      if (queueOnError) {
        consistencyMgmt.queueRequest(new SharedResourceFreeCapacitiesRequest(CapacityMethod.transferable, orderId));
      }
      return false;
    }

    Long now = System.currentTimeMillis();
    List<String> ids = getIds(readResult.getResources(), orderId);

    Function<SharedResourceInstance<SharedResourceCapacity>, SharedResourceInstance<SharedResourceCapacity>> update;
    update = (currentResource) -> {
      Order order = currentResource.getValue().orders.get(orderId);
      currentResource.getValue().inuse -= order.transferableCapacityInstances;
      order.transferableCapacityInstances = 0;
      if (order.capacityInstances == 0 && order.receivedTransferableCapacityInstances == 0) {
        currentResource.getValue().orders.remove(orderId);
      }
      return new SharedResourceInstance<>(currentResource.getId(), now, currentResource.getValue());
    };
    SharedResourceRequestResult<SharedResourceCapacity> updateResult = update(ids, update);
    if (!updateResult.isSuccess() && queueOnError) {
      consistencyMgmt.queueRequest(new SharedResourceFreeCapacitiesRequest(CapacityMethod.transferable, orderId));
    }
    return updateResult.isSuccess();
  }


  @Override
  public boolean freeCapacities(XynaOrderServerExtension xo) {
    return freeCapacitiesInternal(xo.getId(), true);
  }

  private boolean freeCapacitiesInternal(long orderId, boolean queueOnError) {
    preparedOrders.remove(orderId);
    SharedResourceRequestResult<SharedResourceCapacity> readResult = store.readAll();
    if (!readResult.isSuccess() || readResult.getResources() == null) {
      logger.error("could not read capacities.", readResult.getException());
      if (queueOnError) {
        consistencyMgmt.queueRequest(new SharedResourceFreeCapacitiesRequest(CapacityMethod.free, orderId));
      }
      return false;
    }

    Long now = System.currentTimeMillis();
    List<String> ids = getIds(readResult.getResources(), orderId);

    Function<SharedResourceInstance<SharedResourceCapacity>, SharedResourceInstance<SharedResourceCapacity>> update;
    update = (currentResource) -> {
      Order order = currentResource.getValue().orders.get(orderId);
      currentResource.getValue().inuse -= order.capacityInstances;
      order.capacityInstances = 0;
      if (order.transferableCapacityInstances == 0 && order.receivedTransferableCapacityInstances == 0) {
        currentResource.getValue().orders.remove(orderId);
      }
      return new SharedResourceInstance<>(currentResource.getId(), now, currentResource.getValue());
    };
    SharedResourceRequestResult<SharedResourceCapacity> updateResult = update(ids, update);
    if (!updateResult.isSuccess() && queueOnError) {
      consistencyMgmt.queueRequest(new SharedResourceFreeCapacitiesRequest(CapacityMethod.force, orderId));
    }
    return updateResult.isSuccess();
  }

  @Override
  public boolean transferCapacities(XynaOrderServerExtension xo, TransferCapacities transferCapacities) {
    Map<String, Integer> capacitiesToTransferMap = new HashMap<>();
    for (Capacity cap : transferCapacities.getCapacities()) {
      capacitiesToTransferMap.put(cap.getCapName(), cap.getCardinality());
    }
    Long now = System.currentTimeMillis();
    Long fromOrderId = transferCapacities.getFromOrderId();
    List<String> ids = transferCapacities.getCapacities().stream().map(x -> x.getCapName()).collect(Collectors.toList());
    Function<SharedResourceInstance<SharedResourceCapacity>, SharedResourceInstance<SharedResourceCapacity>> update;
    update = (currentResource) -> {
      Order oldOrder = currentResource.getValue().orders.get(fromOrderId);
      if (oldOrder == null) {
        if (logger.isDebugEnabled()) {
          logger.debug("Could not transfer capacities from " + fromOrderId + " to " + xo.getId() + " because " + fromOrderId
              + " does not hold any capacities of type " + currentResource.getId());
        }
        return null;
      }
      if (oldOrder.transferableCapacityInstances < capacitiesToTransferMap.get(currentResource.getId())) {
        if (logger.isDebugEnabled()) {
          logger.debug("Could not transfer capacities from " + fromOrderId + " to " + xo.getId() + " because " + fromOrderId
              + " does not hold enough capacities of type " + currentResource.getId() 
              + " (" + capacitiesToTransferMap.get(currentResource.getId())
              + " are required, but only " + oldOrder.transferableCapacityInstances + " are held");
        }
        return null;
      }
      oldOrder.transferableCapacityInstances -= capacitiesToTransferMap.get(currentResource.getId());
      Order newOrder = currentResource.getValue().orders.computeIfAbsent(xo.getId(), (y) -> new Order());
      newOrder.receivedTransferableCapacityInstances = capacitiesToTransferMap.get(currentResource.getId());
      newOrder.orderType = xo.getDestinationKey().getOrderType();

      return new SharedResourceInstance<>(currentResource.getId(), now, currentResource.getValue());
    };

    SharedResourceRequestResult<SharedResourceCapacity> updateResult = update(ids, update);
    return updateResult.isSuccess();
  }


  @Override
  public boolean forceFreeCapacities(long orderId) {
    return forceFreeCapacitiesInternal(orderId, true);
  }

  private boolean forceFreeCapacitiesInternal(long orderId, boolean queueOnError) {
    preparedOrders.remove(orderId);
    SharedResourceRequestResult<SharedResourceCapacity> readResult = store.readAll();
    if (!readResult.isSuccess() && queueOnError) {
      consistencyMgmt.queueRequest(new SharedResourceFreeCapacitiesRequest(CapacityMethod.force, orderId));
      return false;
    }
    List<SharedResourceInstance<SharedResourceCapacity>> resources = readResult.getResources();
    if (resources == null || resources.isEmpty()) {
      return true;
    }

    resources.removeIf(x -> !x.getValue().orders.containsKey(orderId));
    if (resources.isEmpty()) {
      return true;
    }
    List<String> ids = resources.stream().map(x -> x.getId()).collect(Collectors.toList());
    OrderMissingContainer container = new OrderMissingContainer();
    Long now = System.currentTimeMillis();
    Function<SharedResourceInstance<SharedResourceCapacity>, SharedResourceInstance<SharedResourceCapacity>> update;
    update = (currentResoruce) -> {
      Order order = currentResoruce.getValue().orders.get(orderId);
      if (order == null) {
        container.missing = true;
        return null;
      }
      currentResoruce.getValue().inuse -= order.capacityInstances + order.transferableCapacityInstances + order.receivedTransferableCapacityInstances;
      currentResoruce.getValue().orders.remove(orderId);

      return new SharedResourceInstance<CMSharedResource.SharedResourceCapacity>(currentResoruce.getId(), now, currentResoruce.getValue());
    };

    SharedResourceRequestResult<SharedResourceCapacity> updateResult = update(ids, update);
    //if capacities could not be freed, and it is not because of a missing Order
    //an order might be missing, if it was freed from another factory
    if (!updateResult.isSuccess() && !container.missing && queueOnError) {
      consistencyMgmt.queueRequest(new SharedResourceFreeCapacitiesRequest(CapacityMethod.force, orderId));
    }
    return updateResult.isSuccess();
  }


  @Override
  public boolean addCapacity(String name, int cardinality, State state, boolean local) throws XPRC_CAPACITY_ALREADY_DEFINED {
    assertCapacityName(name);
    assertCapacityCardinality(cardinality);

    Long now = System.currentTimeMillis();
    SharedResourceCapacity value = new SharedResourceCapacity();
    value.cardinality = cardinality;
    value.inuse = 0;
    value.orders = new HashMap<>();
    value.stateString = state.toString();
    value.local = local;
    SharedResourceInstance<SharedResourceCapacity> instance = new SharedResourceInstance<>(name, now, value);
    SharedResourceRequestResult<SharedResourceCapacity> createResult = create(List.of(instance));
    if (!createResult.isSuccess() && createResult.getException() instanceof XNWH_SharedResourceInstanceAlreadyExists) {
      throw new XPRC_CAPACITY_ALREADY_DEFINED(name);
    }
    return createResult.isSuccess();
  }


  @Override
  public boolean changeCapacityName(String oldName, String newName) {
    assertCapacityName(oldName);
    assertCapacityName(newName);

    if (newName.equals(oldName)) {
      return true;
    }

    Long now = System.currentTimeMillis();
    SharedResourceCapacity newValue = new SharedResourceCapacity();
    SharedResourceInstance<SharedResourceCapacity> newInstance = new SharedResourceInstance<>(newName, now, newValue);
    //disable old capacity -> no changes allowed - but remember old value -> to recreate correct state
    Function<SharedResourceInstance<SharedResourceCapacity>, SharedResourceInstance<SharedResourceCapacity>> update;
    update = (currentResource) -> {
      if (currentResource.getValue().inuse != 0) {
        logger.info("Tried to rename a capacity that is in use - oldName: " + oldName);
        return null;
      }
      newInstance.getValue().cardinality = currentResource.getValue().cardinality;
      newInstance.getValue().inuse = currentResource.getValue().inuse;
      newInstance.getValue().orders = currentResource.getValue().orders;
      newInstance.getValue().stateString = currentResource.getValue().stateString;
      newInstance.getValue().local = currentResource.getValue().local;
      currentResource.getValue().stateString = State.DISABLED.toString();
      return new SharedResourceInstance<SharedResourceCapacity>(currentResource.getId(), currentResource.getCreated(), currentResource.getValue());
    };

    SharedResourceRequestResult<SharedResourceCapacity> updateResult = update(List.of(oldName), update);
    if (!updateResult.isSuccess()) {
      return false;
    }

    SharedResourceRequestResult<SharedResourceCapacity> createResult = create(List.of(newInstance));
    if (!createResult.isSuccess()) {
      if (!newValue.stateString.equals(State.DISABLED.toString())) {
        if (!changeState(oldName, State.valueOf(newValue.stateString))) {
          logger.error("Rename of Capacity " + oldName + " failed. It is now in state " + State.DISABLED.toString());
        }
        return false;
      }
    }

    SharedResourceRequestResult<SharedResourceCapacity> deleteResult = delete(List.of(oldName));
    if (!deleteResult.isSuccess()) {
      logger.error("Rename of Capacity " + oldName + " succeeded, but old capacity could not be deleted. It is now in state "
          + State.DISABLED.toString());
    }

    return true;
  }


  @Override
  public boolean changeCardinality(String capName, int newOverallCardinality)
      throws XPRC_ChangeCapacityCardinalityFailedTooManyInuse_TryChangeState, XPRC_ChangeCapacityCardinalityFailedTooManyInuse_TryAgain {
    assertCapacityCardinality(newOverallCardinality);
    Function<SharedResourceInstance<SharedResourceCapacity>, SharedResourceInstance<SharedResourceCapacity>> update;
    ChangeCardinalityExceptionContainer container = new ChangeCardinalityExceptionContainer();
    update = (currentResource) -> {
      container.exShangeState = null;
      container.exTooMany = null;
      if (currentResource.getValue().inuse > newOverallCardinality) {
        String state = currentResource.getValue().stateString;
        String active = State.ACTIVE.toString();
        String disabled = State.DISABLED.toString();
        container.exShangeState = active.equals(state) ? new XPRC_ChangeCapacityCardinalityFailedTooManyInuse_TryChangeState() : null;
        container.exTooMany = disabled.equals(state) ? new XPRC_ChangeCapacityCardinalityFailedTooManyInuse_TryAgain() : null;
        logger.info("Can not change cardinality to the desired value, too many capacities in use");
        return null; //abort update
      }
      currentResource.getValue().cardinality = newOverallCardinality;
      return new SharedResourceInstance<SharedResourceCapacity>(currentResource.getId(), currentResource.getCreated(), currentResource.getValue());
    };

    SharedResourceRequestResult<SharedResourceCapacity> updateResult = update(List.of(capName), update);

    if (container.exShangeState != null) {
      throw container.exShangeState;
    }
    if (container.exTooMany != null) {
      throw container.exTooMany;
    }

    return updateResult.isSuccess();
  }


  @Override
  public boolean changeState(String capName, State newState) {
    Function<SharedResourceInstance<SharedResourceCapacity>, SharedResourceInstance<SharedResourceCapacity>> update;
    Long now = System.currentTimeMillis();
    update = (currentResource) -> {
      currentResource.getValue().stateString = newState.toString();
      return new SharedResourceInstance<SharedResourceCapacity>(currentResource.getId(), now, currentResource.getValue());
    };

    SharedResourceRequestResult<SharedResourceCapacity> updateResult = update(List.of(capName), update);
    return updateResult.isSuccess();
  }


  @Override
  public boolean removeCapacity(String capName) {
    SharedResourceRequestResult<SharedResourceCapacity> deleteResult = delete(List.of(capName));
    return deleteResult.isSuccess();
  }


  @Override
  public void removeAllCapacities() {
    SharedResourceRequestResult<SharedResourceCapacity> readResult = store.readAll();
    if (!readResult.isSuccess() || readResult.getResources() == null) {
      logger.error("could not read capacities.", readResult.getException());
      return;
    }
    List<String> ids = readResult.getResources().stream().map(x -> x.getId()).collect(Collectors.toList());
    SharedResourceRequestResult<SharedResourceCapacity> deleteResult = delete(ids);
    if (!deleteResult.isSuccess()) {
      logger.error("could not delete capacities.", deleteResult.getException());
    }
  }


  @Override
  public CapacityInformation getCapacityInformation(String capName) {
    SharedResourceRequestResult<SharedResourceCapacity> readResult = store.read(List.of(capName));
    if (!readResult.isSuccess()) {
      throw new RuntimeException("Could not read capacity", readResult.getException());
    }
    if (readResult.getResources() == null || readResult.getResources().isEmpty()) {
      throw new IllegalArgumentException("Unknown capacity: <" + capName + ">");
    }

    SharedResourceCapacity instance = readResult.getResources().get(0).getValue();
    int cardinality = instance.cardinality;
    int inuse = instance.inuse;
    State state = State.valueOf(instance.stateString);
    return new CapacityInformation(capName, cardinality, inuse, state, instance.local);
  }


  @Override
  public ExtendedCapacityUsageInformation getExtendedCapacityUsageInformation() {
    SharedResourceRequestResult<SharedResourceCapacity> readResult = store.readAll();
    if (!readResult.isSuccess() || readResult.getResources() == null) {
      logger.error("could not read capacities.", readResult.getException());
      return new ExtendedCapacityUsageInformation();
    }
    int privateCapacityIndex = 0;
    ExtendedCapacityUsageInformation ecui = new ExtendedCapacityUsageInformation();
    for (SharedResourceInstance<SharedResourceCapacity> entry : readResult.getResources()) {
      List<CapacityUsageSlotInformation> cusiList = convert(entry, privateCapacityIndex);
      for (CapacityUsageSlotInformation cusi : cusiList) {
        ecui.addSlotInformation(privateCapacityIndex, cusi);
      }
      ++privateCapacityIndex;
    }
    return ecui;
  }


  private List<CapacityUsageSlotInformation> convert(SharedResourceInstance<SharedResourceCapacity> entry, int idx) {
    List<CapacityUsageSlotInformation> result = new ArrayList<>();
    String name = entry.getId();
    int slotIdx = 0;
    int maxSlotIdx = entry.getValue().cardinality - 1;
    int emptySlots = entry.getValue().cardinality - entry.getValue().inuse;
    for (Entry<Long, Order> order : entry.getValue().orders.entrySet()) {
      String orderType = order.getValue().orderType;
      Long orderId = order.getKey();
      for (int i = 0; i < order.getValue().capacityInstances; i++) {
        result.add(new CapacityUsageSlotInformation(name, idx, true, orderType, orderId, false, 0, slotIdx++, maxSlotIdx));
      }
      for (int i = 0; i < order.getValue().transferableCapacityInstances; i++) {
        result.add(new CapacityUsageSlotInformation(name, idx, true, orderType, orderId, true, 0, slotIdx++, maxSlotIdx));
      }
      for (int i = 0; i < order.getValue().receivedTransferableCapacityInstances; i++) {
        result.add(new CapacityUsageSlotInformation(name, idx, true, orderType, orderId, false, 0, slotIdx++, maxSlotIdx));
      }
    }
    for (int i = 0; i < emptySlots; i++) {
      result.add(new CapacityUsageSlotInformation(name, idx, false, null, ExtendedCapacityUsageInformation.ORDER_ID_FOR_UNOCCUPIED_CAPACITY,
                                                  false, 0, slotIdx++, maxSlotIdx));
    }


    return result;
  }


  @Override
  public List<CapacityInformation> listCapacities() {
    SharedResourceRequestResult<SharedResourceCapacity> readResult = store.readAll();
    if (!readResult.isSuccess() || readResult.getResources() == null) {
      logger.error("could not read capacities.", readResult.getException());
    }
    List<CapacityInformation> result = new ArrayList<>();
    for (SharedResourceInstance<SharedResourceCapacity> entry : readResult.getResources()) {
      String name = entry.getId();
      int inuse = entry.getValue().inuse;
      int cardinality = entry.getValue().cardinality;
      State state = State.valueOf(entry.getValue().stateString);
      result.add(new CapacityInformation(name, cardinality, inuse, state, entry.getValue().local));
    }
    return result;
  }


  @Override
  public void close() {
    consistencyMgmt.stop();
  }


  @Override
  public CapacityReservation getCapacityReservation() {
    return null;
  }


  private List<String> getIds(List<SharedResourceInstance<SharedResourceCapacity>> resources, Long orderId) {
    return resources.stream().filter(x -> x.getValue().orders.containsKey(orderId)).map(x -> x.getId()).collect(Collectors.toList());
  }


  private void assertCapacityName(String name) {
    if (name == null) {
      throw new IllegalArgumentException("New capacity name may not be null");
    }

    if (name.length() == 0) {
      throw new IllegalArgumentException("Empty string is not allowed as capacity name");
    }
  }


  private void assertCapacityCardinality(int cardinality) {
    if (cardinality < 0) {
      throw new IllegalArgumentException("Cardinality may not be negative");
    }
  }
  
  private boolean processFreecapacityRequest(SharedResourceFreeCapacitiesRequest request) {
    switch(request.getMethod()) {
      case force: return forceFreeCapacitiesInternal(request.getOrderId(), false);
      case free: return freeCapacitiesInternal(request.getOrderId(), false);
      case transferable: return freeTransferableCapaictiesInternal(request.getOrderId(), false);
      default: return false;
    }
  }

  private static class OrderMissingContainer {
    
    boolean missing;
  }

  private static class AllocationContainer {

    int allocations;
  }

  private static SharedResourceCapacity fromV0(SharedResourceCapacityV0 value) {
    if (value == null) {
      return null;
    }
    SharedResourceCapacity converted = new SharedResourceCapacity();
    converted.cardinality = value.cardinality;
    converted.inuse = value.inuse;
    converted.stateString = value.stateString;
    converted.orders = value.orders;
    return converted;
  }


  private static SharedResourceCapacityV0 toV0(SharedResourceCapacity value) {
    if (value == null) {
      return null;
    }
    if (value.local) {
      throw new IllegalArgumentException("Version 0 cannot represent a local capacity");
    }
    SharedResourceCapacityV0 converted = new SharedResourceCapacityV0();
    converted.cardinality = value.cardinality;
    converted.inuse = value.inuse;
    converted.stateString = value.stateString;
    converted.orders = value.orders;
    return converted;
  }


  public static class SharedResourceCapacityV0 {

    public int cardinality;
    public int inuse;
    public String stateString;
    public Map<Long, Order> orders;

    public SharedResourceCapacityV0() {
      orders = new HashMap<>();
    }
  }


  public static class SharedResourceCapacity {

    public int cardinality;
    public int inuse;
    public String stateString;
    public Map<Long, Order> orders;
    public boolean local;

    public SharedResourceCapacity() {
      orders = new HashMap<>();
    }

    public SharedResourceCapacity(int cardinality, String stateString) {
      this.cardinality = cardinality;
      this.stateString = stateString;
      orders = new HashMap<>();
    }
  }

  private static class Order {

    public String orderType;
    public int capacityInstances;
    public int transferableCapacityInstances;
    public int receivedTransferableCapacityInstances;


    private Order copy() {
      Order copy = new Order();
      copy.orderType = orderType;
      copy.capacityInstances = capacityInstances;
      copy.transferableCapacityInstances = transferableCapacityInstances;
      copy.receivedTransferableCapacityInstances = receivedTransferableCapacityInstances;
      return copy;
    }
  }

  private static class KnownCapacityState {

    private final SharedResourceCapacity capacity;
    private final long observedAt;


    private KnownCapacityState(SharedResourceCapacity capacity, long observedAt) {
      this.capacity = capacity;
      this.observedAt = observedAt;
    }
  }

  /**
   * Access to the capacity shared resource {@link #XYNA_CAP_SR_DEF}.
   */
  interface CapacityStore {

    SharedResourceRequestResult<SharedResourceCapacity> create(List<SharedResourceInstance<SharedResourceCapacity>> data);

    SharedResourceRequestResult<SharedResourceCapacity> read(List<String> ids);

    SharedResourceRequestResult<SharedResourceCapacity> readAll();

    SharedResourceRequestResult<SharedResourceCapacity> update(List<String> ids,
                                                               Function<SharedResourceInstance<SharedResourceCapacity>, SharedResourceInstance<SharedResourceCapacity>> update);

    SharedResourceRequestResult<SharedResourceCapacity> delete(List<String> ids);
  }

  private static class SrmCapacityStore implements CapacityStore {

    private final SharedResourceManagement srm;


    private SrmCapacityStore(SharedResourceManagement srm) {
      this.srm = srm;
    }


    public SharedResourceRequestResult<SharedResourceCapacity> create(List<SharedResourceInstance<SharedResourceCapacity>> data) {
      return srm.create(XYNA_CAP_SR_DEF, data);
    }


    public SharedResourceRequestResult<SharedResourceCapacity> read(List<String> ids) {
      return srm.read(XYNA_CAP_SR_DEF, ids);
    }


    public SharedResourceRequestResult<SharedResourceCapacity> readAll() {
      return srm.readAll(XYNA_CAP_SR_DEF);
    }


    public SharedResourceRequestResult<SharedResourceCapacity> update(List<String> ids,
                                                                      Function<SharedResourceInstance<SharedResourceCapacity>, SharedResourceInstance<SharedResourceCapacity>> update) {
      return srm.update(XYNA_CAP_SR_DEF, ids, update);
    }


    public SharedResourceRequestResult<SharedResourceCapacity> delete(List<String> ids) {
      return srm.delete(XYNA_CAP_SR_DEF, ids);
    }
  }

  private static class ChangeCardinalityExceptionContainer {

    public XPRC_ChangeCapacityCardinalityFailedTooManyInuse_TryChangeState exShangeState;
    public XPRC_ChangeCapacityCardinalityFailedTooManyInuse_TryAgain exTooMany;
  }

  private static class AllocateCapacitiesInformationContainer {

    //input
    public Map<String, Integer> totalCapacityMap;
    public Map<String, Integer> regularCapacityMap;
    public Map<String, Integer> transferCapacityMap;
    public Long orderId;
    public String orderType;
    public List<String> ids;

    //capacity missing
    public String capNameOfMissing;

    //capacity disabled
    public String capNameOfDisabled;
    public int capDemandDisabled;

    //insufficient free capacities
    public String capNameInsufficent;
    public int maxCardinalityInsufficient;
    public int capFreeInsufficent;
    public int capDemandInsufficient;


    public void reset() {
      capNameOfMissing = null;
      capNameOfDisabled = null;
      capDemandDisabled = 0;
      capNameInsufficent = null;
      maxCardinalityInsufficient = 0;
      capFreeInsufficent = 0;
      capDemandInsufficient = 0;
    }


    public static AllocateCapacitiesInformationContainer createAllocateCapacitiesInformationContainer(OrderInformation orderInformation,
                                                                                                      SchedulingData schedulingData) {
      Long orderId = orderInformation.getOrderId();
      String orderType = orderInformation.getOrderType();

      List<Capacity> transferableCapacities = new ArrayList<>();
      if (schedulingData.getTransferCapacities() != null && schedulingData.getTransferCapacities().getCapacities() != null) {
        transferableCapacities.addAll(schedulingData.getTransferCapacities().getCapacities());
      }

      List<Capacity> regularCapacities = new ArrayList<>();
      if (schedulingData.getCapacities() != null) {
        regularCapacities.addAll(schedulingData.getCapacities());
      }

      boolean multiAlloCaps = schedulingData.getMultiAllocationCapacities() != null;
      if (multiAlloCaps) {
        MultiAllocationCapacities caps = schedulingData.getMultiAllocationCapacities();
        boolean transferable = schedulingData.getMultiAllocationCapacities().isTransferable();
        List<Capacity> listToAddTo = transferable ? transferableCapacities : regularCapacities;
        List<Capacity> capsToAdd = new ArrayList<>();
        for (Capacity cap : caps.getCapacities()) {
          Capacity multipliedCapacity = new Capacity(cap.getCapName(), cap.getCardinality() * caps.getMinAllocation());
          capsToAdd.add(multipliedCapacity);
        }
        listToAddTo.addAll(capsToAdd);
      }
      Set<String> uniqueIds = new LinkedHashSet<>();
      transferableCapacities.forEach(x -> uniqueIds.add(x.getCapName()));
      regularCapacities.forEach(x -> uniqueIds.add(x.getCapName()));
      List<String> ids = new ArrayList<>(uniqueIds);

      Map<String, Integer> totalCapacityMap = new HashMap<>();
      Map<String, Integer> regularCapacityMap = new HashMap<>();
      Map<String, Integer> transferableCapacityMap = new HashMap<>();
      for (Capacity capacity : transferableCapacities) {
        totalCapacityMap.merge(capacity.getCapName(), capacity.getCardinality(), Integer::sum);
        transferableCapacityMap.merge(capacity.getCapName(), capacity.getCardinality(), Integer::sum);
      }

      for (Capacity capacity : regularCapacities) {
        totalCapacityMap.merge(capacity.getCapName(), capacity.getCardinality(), Integer::sum);
        regularCapacityMap.merge(capacity.getCapName(), capacity.getCardinality(), Integer::sum);
      }

      AllocateCapacitiesInformationContainer allocInfo = new AllocateCapacitiesInformationContainer();
      allocInfo.totalCapacityMap = totalCapacityMap;
      allocInfo.regularCapacityMap = regularCapacityMap;
      allocInfo.transferCapacityMap = transferableCapacityMap;
      allocInfo.orderId = orderId;
      allocInfo.orderType = orderType;
      allocInfo.ids = ids;
      return allocInfo;
    }


    @Override
    public String toString() {
      return "AllocateCapacitiesInformationContainer{" //
          + "totalCapacityMap=" + totalCapacityMap //
          + ", regularCapacityMap=" + regularCapacityMap //
          + ", transferCapacityMap=" + transferCapacityMap //
          + ", orderId=" + orderId //
          + ", orderType=" + orderType //
          + ", ids=" + ids + ", capNameOfMissing='" + capNameOfMissing //
          + "', capNameOfDisabled='" + capNameOfDisabled //
          + "', capNameInsufficent='" + capNameInsufficent //
          + '}';
    }
  }

}
