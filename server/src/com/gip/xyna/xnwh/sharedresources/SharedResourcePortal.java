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
package com.gip.xyna.xnwh.sharedresources;



import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.apache.log4j.Logger;

import com.gip.xyna.CentralFactoryLogging;



/**
 * Applies compatibility write policy to versioned definitions. Compatibility mode creates previous-format
 * records and preserves each record's format on updates; otherwise both operations write the current format.
 */
public class SharedResourcePortal {

  private static final Logger logger = CentralFactoryLogging.getLogger(SharedResourcePortal.class);

  private final ResourceConfiguration defaultConfiguration;
  private final Map<String, ResourceConfiguration> configurations;
  private final SharedResourceRequestRecorderFactory recorderFactory;


  public SharedResourcePortal(SharedResourceRequestRecorderFactory recorderFactory) {
    defaultConfiguration = new ResourceConfiguration(new NoSynchronizerConfiguredSharedResourceSynchronizer(), true);
    configurations = new ConcurrentHashMap<>();
    this.recorderFactory = recorderFactory;
  }


  public void configureSharedResource(String type, SharedResourceSynchronizer synchronizer, boolean compatibilityMode) {
    if (synchronizer != null) {
      configurations.put(type, new ResourceConfiguration(synchronizer, compatibilityMode));
      if (logger.isInfoEnabled()) {
        logger.info("Configured " + type + " to " + synchronizer.getInstanceDescription());
      }
    } else {
      ResourceConfiguration oldConfiguration = configurations.remove(type);
      if (logger.isInfoEnabled()) {
        if (oldConfiguration != null) {
          logger.info("Deleted configuration of " + type + " from synchronizer " + oldConfiguration.synchronizer.getInstanceDescription());
        } else {
          logger.info("Deleted configuration of " + type + ". There was no synchronizer configured.");
        }
      }
    }
  }


  public boolean isCompatibilityModeEnabled(String type) {
    return configurations.getOrDefault(type, defaultConfiguration).compatibilityMode;
  }


  private <T> SharedResourceRequestResult<T> makeRequest(String type, String path, RequestFunction<T> func) {
    ResourceConfiguration configuration = configurations.getOrDefault(path, defaultConfiguration);
    SharedResourceRequestRecorder recorder = recorderFactory.createRecoder();
    SharedResourceRequestResult<T> result = null;
    recorder.recordStartRequest(type, path, configuration.synchronizer.getInstanceDescription());
    try {
      result = func.apply(configuration.synchronizer, configuration.compatibilityMode);
    } catch (Exception e) {
      result = new SharedResourceRequestResult<T>(false, e, null);
    } finally {
      recorder.recordEndRequest(type, path, result);
    }
    return result;
  }


  public <T> SharedResourceRequestResult<T> create(SharedResourceDefinition<T> resource, List<SharedResourceInstance<T>> data) {
    return makeRequest("create", resource.getPath(), (s, compatibilityMode) -> {
      if (!(resource instanceof VersionedSharedResourceDefinition<?>) || data == null || data.isEmpty()) {
        return s.create(resource, data);
      }
      VersionedSharedResourceDefinition<?> versioned = (VersionedSharedResourceDefinition<?>) resource;
      byte version = compatibilityMode ? versioned.getPreviousVersion() : versioned.getCurrentVersion();
      List<SharedResourceInstance<T>> versionedData =
          data.stream().map(instance -> withVersion(instance, version)).collect(Collectors.toList());
      return s.create(resource, versionedData);
    });
  }


  public <T> SharedResourceRequestResult<T> read(SharedResourceDefinition<T> resource, List<String> ids) {
    return makeRequest("read", resource.getPath(), (s, compatibilityMode) -> s.read(resource, ids));
  }


  public <T> SharedResourceRequestResult<T> readAll(SharedResourceDefinition<T> resource) {
    return makeRequest("readAll", resource.getPath(), (s, compatibilityMode) -> s.readAll(resource));
  }


  public <T> SharedResourceRequestResult<T> update(SharedResourceDefinition<T> resource, List<String> ids,
                                                   Function<SharedResourceInstance<T>, SharedResourceInstance<T>> update) {
    return makeRequest("update", resource.getPath(), (s, compatibilityMode) -> {
      if (!(resource instanceof VersionedSharedResourceDefinition<?>)) {
        return s.update(resource, ids, update);
      }
      VersionedSharedResourceDefinition<?> versioned = (VersionedSharedResourceDefinition<?>) resource;
      return s.update(resource, ids, old -> {
        SharedResourceInstance<T> updated = update.apply(old);
        if (updated == null) {
          return null;
        }
        byte version = compatibilityMode ? old.getVersion() : versioned.getCurrentVersion();
        return withVersion(updated, version);
      });
    });
  }


  public <T> SharedResourceRequestResult<T> delete(SharedResourceDefinition<T> resource, List<String> ids) {
    return makeRequest("delete", resource.getPath(), (s, compatibilityMode) -> s.delete(resource, ids));
  }


  private static <T> SharedResourceInstance<T> withVersion(SharedResourceInstance<T> instance, byte version) {
    return new SharedResourceInstance<>(instance.getId(), instance.getCreated(), instance.getValue(), version);
  }


  private static class ResourceConfiguration {

    private final SharedResourceSynchronizer synchronizer;
    private final boolean compatibilityMode;


    private ResourceConfiguration(SharedResourceSynchronizer synchronizer, boolean compatibilityMode) {
      this.synchronizer = synchronizer;
      this.compatibilityMode = compatibilityMode;
    }
  }


  private interface RequestFunction<T> {

    SharedResourceRequestResult<T> apply(SharedResourceSynchronizer synchronizer, boolean compatibilityMode);
  }
}
