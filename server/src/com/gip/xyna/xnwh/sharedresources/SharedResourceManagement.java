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



import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Map.Entry;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

import com.gip.xyna.FileUtils;
import com.gip.xyna.FutureExecution;
import com.gip.xyna.Section;
import com.gip.xyna.XynaFactory;
import com.gip.xyna.utils.exceptions.XynaException;
import com.gip.xyna.xfmg.Constants;
import com.gip.xyna.xfmg.xfctrl.classloading.SharedResourceSynchronizerFactoryClassLoader;
import com.gip.xyna.xmcp.PluginDescription;
import com.gip.xyna.xnwh.persistence.ODSImpl.PersistenceLayerInstances;
import com.gip.xyna.xnwh.persistence.PersistenceLayerException;
import com.gip.xyna.xnwh.exceptions.XNWH_SharedResourceInstanceDoesNotExist;
import com.gip.xyna.xnwh.sharedresources.SharedResourceSynchronizerInstance.Status;



public class SharedResourceManagement extends Section {

  public static final String DEFAULT_NAME = "SharedResourceManagement";
  public static final int FUTURE_EXECUTION_ID = XynaFactory.getInstance().getFutureExecution().nextId();
  private final SharedResourcePortal sharedResourcePortal;
  private final SharedResourceSynchronizerInstanceStorage sharedResourceSynchronizerStorage;
  private final SharedResourceTypeStorage sharedResourceTypeStorage;
  private final Map<String, SharedResourceDefinition<?>> sharedResourceDefinitions;
  private final Map<String, String> compatibilityModeEnvironments = new HashMap<>();

  /**
   * maps from synchronizerTypeName to factory
   */
  private final Map<String, SharedResourceSynchronizerFactory> synchronizerFactories;

  /**
   * maps from synchronizerInstanceIdentifier to synchronizerInstance
   */
  private final Map<String, SharedResourceSynchronizer> synchronizerInstances;

  /**
   * maps from sharedResourceType to synchronizerInstanceIdentifier. 
   * Includes all known sharedResourceTypes including entries with no synchronizer configured
   */
  private final Map<String, String> sharedResourceToSynchronizerMap;

  private final Map<String, List<SharedResourceConfigurationChangeListener>> listeners;


  private final Set<SharedResourceSynchronizerFactoryClassLoader> synchronizerFactoryClassloaders;


  public SharedResourceManagement() throws XynaException {
    super();
    sharedResourcePortal = new SharedResourcePortal(() -> new FactorySharedResourceRequestRecorder());
    sharedResourceSynchronizerStorage = new SharedResourceSynchronizerInstanceStorage();
    sharedResourceTypeStorage = new SharedResourceTypeStorage();
    sharedResourceDefinitions = new HashMap<>();
    synchronizerFactories = new HashMap<>();
    synchronizerInstances = new HashMap<>();
    sharedResourceToSynchronizerMap = new HashMap<>();
    synchronizerFactoryClassloaders = new HashSet<>();
    listeners = new HashMap<>();
  }


  @Override
  public String getDefaultName() {
    return DEFAULT_NAME;
  }


  @Override
  protected void init() throws XynaException {

    FutureExecution fExec = XynaFactory.getInstance().getFutureExecution();
    fExec.addTask("SharedResourceManagement.loadSynchronizers", "SharedResourceManagement.loadSynchronizers")
        .after(PersistenceLayerInstances.class).execAsync(this::loadSynchronizers);
    fExec.addTask("SharedResourceManagement.instantiateSynchronizers", "SharedResourceManagement.instantiateSynchronizers")
        .after("SharedResourceManagement.loadSynchronizers").execAsync(this::instantiateSynchronizers);
    fExec.addTask(FUTURE_EXECUTION_ID, "configureSharedResourceTypes").after("SharedResourceManagement.instantiateSynchronizers")
        .execAsync(this::configureSRTypes);
  }


  @Override
  protected void shutdown() throws XynaException {
    super.shutdown();
    try {
      SharedResourceSynchronizerInstanceStorage.shutdown();
      SharedResourceTypeStorage.shutdown();
    } catch (PersistenceLayerException e) {
      throw new RuntimeException(String.format("Could not shutdown SharedResourceStorage: %s", e.getMessage()), e);
    }
    for (SharedResourceSynchronizerFactoryClassLoader loader : synchronizerFactoryClassloaders) {
      try {
        loader.close();
      } catch (IOException e) {
        logger.warn("Could not close shared resource synchronizer classloader", e);
      }
    }
  }


  /**
   * Loads all SharedResourceSynchronizerFactories from the configured directory.
   * The directory is expected to contain subdirectories and each subdirectory
   * contains a JAR file that starts with the name of the subdirectory.
   * The JAR file must contain a manifest attribute with the FQN of the
   * SharedResourceSynchronizerFactory implementation class.
   */
  private void loadSynchronizers() {
    this.logger.info("Initializing SharedResourceManagement...");

    Path rootDir = Paths.get(Constants.SHAREDRESOURCESYNCHRONIZERS_BASEDIR);
    if (!Files.isDirectory(rootDir)) {
      this.logger.info(String.format("Directory %s not found. No SharedResourceSynchronizers will be loaded.", rootDir));
      return;
    }

    // maps synchronizer names to their JAR paths in which the corresponding factory is defined
    Map<String, List<Path>> synchronizerJarPaths = new HashMap<>();

    try (DirectoryStream<Path> folders = Files.newDirectoryStream(rootDir)) {
      for (Path folder : folders) {
        if (Files.isDirectory(folder)) {
          String folderName = folder.getFileName().toString();

          // Find JARs that start with folder name
          try (DirectoryStream<Path> jars = Files.newDirectoryStream(folder, folderName + "*.jar")) {
            Iterator<Path> iterator = jars.iterator();
            if (iterator.hasNext()) {
              do {
                Path jarPath = iterator.next();
                String factoryFQN =
                    FileUtils.readAttributeFromJar(jarPath, Constants.SHAREDRESOURCESYNCHRONIZER_FACTORY_FQN_MANIFEST_ATTRIBUTE);

                if (factoryFQN != null) {
                  try {
                    SharedResourceSynchronizerFactoryClassLoader classLoader = new SharedResourceSynchronizerFactoryClassLoader(folderName);
                    synchronizerFactoryClassloaders.add(classLoader);
                    Class<?> clazz = classLoader.loadClass(factoryFQN);
                    if (!SharedResourceSynchronizerFactory.class.isAssignableFrom(clazz)) {
                      throw new IllegalArgumentException(String.format("Class %s in %s does not implement %s", factoryFQN, jarPath,
                                                                       SharedResourceSynchronizerFactory.class.getName()));
                    }
                    // Register the factory
                    SharedResourceSynchronizerFactory factory = (SharedResourceSynchronizerFactory) clazz.getConstructor().newInstance();
                    String synchronizerTypeName = factory.getSynchronizerName();
                    synchronizerFactories.putIfAbsent(synchronizerTypeName, factory);
                    synchronizerJarPaths.computeIfAbsent(synchronizerTypeName, k -> new ArrayList<>()).add(jarPath);
                  } catch (Exception e) {
                    throw new RuntimeException(String.format("Could not instantiate SharedResourceSynchronizerFactory \"%s\" from %s: %s",
                                                             factoryFQN, jarPath, e.getMessage()),
                                               e);
                  }
                } else {
                  // Case: JAR found but attribute or manifest is missing
                  this.logger
                      .warn(String.format("Cannot read Information from MANIFEST in SharedResourceSynchronizer-jar \"%s\"", jarPath));
                }
              } while (iterator.hasNext());
            } else {
              // Case: No matching JARs found in folder
              this.logger.warn(String.format("No SharedResourceSynchronizer-jar \"%s*.jar\" found in \"%s\"", folderName, folder));
            }
          }
        }
      }
    } catch (IOException e) {
      throw new RuntimeException(String.format("Error reading SharedResourceSynchronizer JARs from directory %s: %s", rootDir,
                                               e.getMessage()),
                                 e);
    }

    for (Map.Entry<String, List<Path>> entry : synchronizerJarPaths.entrySet()) {
      String synchronizerName = entry.getKey();
      List<Path> jarPaths = entry.getValue();

      // Case: Multiple JARs found for the same SharedResourceSynchronizer name
      if (jarPaths.size() > 1) {
        this.logger.warn(String.format("SharedResourceSynchronizer \"%s\" defined multiple times:\n\t%s", synchronizerName,
                                       String.join("\n\t", jarPaths.stream().map(Path::toString).toArray(String[]::new))));
      }

      String jarPath = jarPaths.get(0).toString();
      SharedResourceSynchronizerFactory factory = synchronizerFactories.get(synchronizerName);
      String factoryFQN = factory.getClass().getName();
      this.logger.info(String.format("Loaded SharedResourceSynchronizerFactory \"%s\" from %s", factoryFQN, jarPath));
    }
  }


  private SharedResourceSynchronizer instantiateSynchronizer(SharedResourceSynchronizerInstance instance) {
    String typeName = instance.getTypeName();
    SharedResourceSynchronizerFactory factory = synchronizerFactories.get(typeName);
    if (factory == null) {
      throw new IllegalArgumentException(String.format("No SharedResourceSynchronizerFactory for type \"%s\" found.", typeName));
    }

    String instanceName = instance.getInstanceName();
    try {
      SharedResourceSynchronizer synchronizer = factory.createSynchronizer(instance.getConfiguration());
      synchronizerInstances.put(instanceName, synchronizer);
      return synchronizer;
    } catch (Exception e) {
      throw new RuntimeException(String.format("Could not instantiate SharedResourceSynchronizer \"%s\" for type \"%s\": %s", instanceName,
                                               typeName, e.getMessage()),
                                 e);
    }
  }


  private void instantiateSynchronizers() {
    try {
      SharedResourceSynchronizerInstanceStorage.init();
    } catch (PersistenceLayerException e) {
      throw new RuntimeException(String.format("Could not initialize SharedResourceSynchronizerStorage: %s", e.getMessage()), e);
    }

    List<SharedResourceSynchronizerInstance> instances = sharedResourceSynchronizerStorage.listAllInstances();

    for (SharedResourceSynchronizerInstance instance : instances) {
      SharedResourceSynchronizer synchronizer = instantiateSynchronizer(instance);
      if (instance.getStatus() == Status.Start) {
        startSynchronizer(synchronizer);
      } else if (instance.getStatus() == Status.NextStart) {
        // do not start synchronizer yet, but mark it for next start
        instance.setStatus(Status.Start);
        sharedResourceSynchronizerStorage.storeInstance(instance);
      }
    }
  }


  private void startSynchronizer(SharedResourceSynchronizer synchronizer) {
    try {
      synchronizer.start();
    } catch (Exception e) {
      throw new RuntimeException(String.format("Could not start SharedResourceSynchronizer \"%s\": %s",
                                               synchronizer.getInstanceDescription(), e.getMessage()),
                                 e);
    }
  }


  private synchronized void configureSRTypes() {
    try {
      SharedResourceTypeStorage.init();
    } catch (PersistenceLayerException e) {
      throw new RuntimeException(String.format("Could not initialize SharedResourceTypeStorage: %s", e.getMessage()), e);
    }

    List<SharedResourceTypeStorable> types = sharedResourceTypeStorage.listAllTypes();

    for (SharedResourceTypeStorable type : types) {
      restoreSharedResourceType(type);
    }
  }

  private void restoreSharedResourceType(SharedResourceTypeStorable type) {
    String resource = type.getSharedResourceTypeIdentifier();
    String identifier = type.getSynchronizerInstanceIdentifier();
    String environment = identifier == null ? null : type.getCompatibilityModeEnv();
    boolean mode = environment == null ? type.isCompatibilityModeEnabled() : resolveCompatibilityModeEnvironment(environment);
    sharedResourceToSynchronizerMap.put(resource, identifier);
    sharedResourcePortal.configureSharedResource(resource, synchronizerInstances.get(identifier), mode);
    if (environment == null) {
      compatibilityModeEnvironments.remove(resource);
    } else {
      compatibilityModeEnvironments.put(resource, environment);
    }
  }


  public SharedResourceSynchronizer createSharedResourceSynchronizer(String typeName, String instanceName, List<String> configuration,
                                                                     Status status) {
    SharedResourceSynchronizerInstance instance = new SharedResourceSynchronizerInstance();
    instance.setInstanceName(instanceName);
    instance.setTypeName(typeName);
    instance.setConfiguration(configuration);
    instance.setStatus(status);

    SharedResourceSynchronizer synchronizer = instantiateSynchronizer(instance);

    if (status == Status.NextStart) {
      instance.setStatus(Status.Start);
    }
    sharedResourceSynchronizerStorage.storeInstance(instance);

    if (status.equals(Status.Start)) {
      startSynchronizer(synchronizer);
    }

    return synchronizer;
  }


  public List<PluginDescription> listSharedResourceSynchronizerDescriptions() {
    List<PluginDescription> result = new ArrayList<>();
    for (SharedResourceSynchronizerFactory factory : synchronizerFactories.values()) {
      result.add(factory.getDescription());
    }
    result.sort((x, y) -> x.getName().compareTo(y.getName()));
    return result;
  }


  /**
   * Registers the given type of shared resource. As a result, this type will be listed in the output
   * of listSharedResourceTypes.
   */
  public synchronized void addSharedResource(String type, SharedResourceConfigurationChangeListener changeListener) {
    sharedResourceToSynchronizerMap.putIfAbsent(type, null);
    listeners.computeIfAbsent(type, (x) -> new ArrayList<>());
    listeners.get(type).add(changeListener);
  }


  public synchronized void addSharedResource(SharedResourceDefinition<?> resource,
                                             SharedResourceConfigurationChangeListener changeListener) {
    SharedResourceDefinition<?> existing = sharedResourceDefinitions.putIfAbsent(resource.getPath(), resource);
    if (existing != null && existing != resource) {
      throw new IllegalArgumentException("A different definition is already registered for '" + resource.getPath() + "'");
    }
    addSharedResource(resource.getPath(), changeListener);
  }


  /**
   * Migrates a snapshot of a versioned type using the captured synchronizer's transactional updates,
   * independently of local compatibility mode. Operators must first upgrade all participating readers.
   * Previous-format readers must convert to the current in-memory model before the update callback.
   * Final verification is a snapshot only: other factories may still create previous-format records.
   */
  public SharedResourceVersionMigrationResult migrateSharedResourceVersion(String resource) {
    VersionedSharedResourceDefinition<?> definition;
    SharedResourceSynchronizer synchronizer;
    String synchronizerIdentifier;
    synchronized (this) {
      if (!sharedResourceToSynchronizerMap.containsKey(resource)) {
        throw new IllegalArgumentException("Unknown shared resource type '" + resource + "'");
      }
      SharedResourceDefinition<?> registered = sharedResourceDefinitions.get(resource);
      if (!(registered instanceof VersionedSharedResourceDefinition<?>)) {
        throw new IllegalArgumentException("No versioned definition registered for shared resource type '" + resource + "'");
      }
      definition = (VersionedSharedResourceDefinition<?>) registered;
      synchronizerIdentifier = sharedResourceToSynchronizerMap.get(resource);
      synchronizer = synchronizerInstances.get(synchronizerIdentifier);
      if (synchronizer == null) {
        throw new IllegalStateException("No SharedResourceSynchronizer available for '" + resource + "'");
      }
    }
    return migrateSharedResourceVersion(definition, synchronizerIdentifier, synchronizer);
  }


  private <T> SharedResourceVersionMigrationResult migrateSharedResourceVersion(VersionedSharedResourceDefinition<T> definition,
                                                                                String synchronizerIdentifier,
                                                                                SharedResourceSynchronizer synchronizer) {
    List<SharedResourceInstance<T>> snapshot = readMigrationSnapshot(definition, synchronizer);
    int migrated = 0;
    int alreadyCurrent = 0;
    int skipped = 0;
    Map<String, Exception> failures = new LinkedHashMap<>();
    for (SharedResourceInstance<T> instance : snapshot) {
      try {
        requireSupportedMigrationVersion(definition, instance.getVersion());
        if (instance.getVersion() == definition.getCurrentVersion()) {
          alreadyCurrent++;
          continue;
        }
        AtomicBoolean converted = new AtomicBoolean();
        SharedResourceRequestResult<T> result = synchronizer.update(definition, List.of(instance.getId()), current -> {
          requireSupportedMigrationVersion(definition, current.getVersion());
          converted.set(current.getVersion() != definition.getCurrentVersion());
          return new SharedResourceInstance<>(current.getId(), current.getCreated(), current.getValue(), definition.getCurrentVersion());
        });
        if (result.isSuccess()) {
          if (converted.get()) {
            migrated++;
          } else {
            alreadyCurrent++;
          }
        } else if (result.getException() instanceof XNWH_SharedResourceInstanceDoesNotExist) {
          skipped++;
        } else {
          failures.put(instance.getId(), migrationFailure(result));
        }
      } catch (RuntimeException e) {
        failures.put(instance.getId(), e);
      }
    }

    int verifiedCurrent = 0;
    int remainingPrevious = 0;
    Exception verificationFailure = null;
    try {
      synchronized (this) {
        if (!Objects.equals(sharedResourceToSynchronizerMap.get(definition.getPath()), synchronizerIdentifier)
            || synchronizerInstances.get(synchronizerIdentifier) != synchronizer) {
          throw new IllegalStateException("Shared resource configuration changed during migration; rerun the command");
        }
        for (SharedResourceInstance<T> instance : readMigrationSnapshot(definition, synchronizer)) {
          requireSupportedMigrationVersion(definition, instance.getVersion());
          if (instance.getVersion() == definition.getCurrentVersion()) {
            verifiedCurrent++;
          } else {
            remainingPrevious++;
          }
        }
      }
    } catch (RuntimeException e) {
      verificationFailure = e;
    }
    return new SharedResourceVersionMigrationResult(synchronizerIdentifier, migrated, alreadyCurrent, skipped, failures,
                                                    verifiedCurrent, remainingPrevious, verificationFailure);
  }


  private static <T> List<SharedResourceInstance<T>> readMigrationSnapshot(SharedResourceDefinition<T> definition,
                                                                         SharedResourceSynchronizer synchronizer) {
    SharedResourceRequestResult<T> result = synchronizer.readAll(definition);
    if (!result.isSuccess()) {
      throw new IllegalStateException("Could not enumerate shared resource type '" + definition.getPath() + "'", migrationFailure(result));
    }
    if (result.getResources() == null) {
      throw new IllegalStateException("Synchronizer returned no enumeration for shared resource type '" + definition.getPath() + "'");
    }
    return result.getResources();
  }


  private static Exception migrationFailure(SharedResourceRequestResult<?> result) {
    return result.getException() != null ? result.getException() : new IllegalStateException("Synchronizer failed without an exception");
  }


  private static void requireSupportedMigrationVersion(VersionedSharedResourceDefinition<?> definition, byte version) {
    if (version != definition.getPreviousVersion() && version != definition.getCurrentVersion()) {
      throw new IllegalArgumentException("Unsupported shared resource version " + version + " for " + definition.getPath());
    }
  }


  /**
   * returns a sorted list of all known SharedResourceTypes including entries that are not configured to
   * a SharedResourceSynchronizer.
   */
  public synchronized List<SharedResourceTypeStorable> listSharedResourceTypes() {
    List<SharedResourceTypeStorable> result = new ArrayList<>(sharedResourceToSynchronizerMap.size());
    for (String resource : sharedResourceToSynchronizerMap.keySet()) {
      SharedResourceTypeStorable type = new SharedResourceTypeStorable(resource, sharedResourceToSynchronizerMap.get(resource),
                                                                      sharedResourcePortal.isCompatibilityModeEnabled(resource));
      type.setCompatibilityModeEnv(compatibilityModeEnvironments.get(resource));
      result.add(type);
    }
    result.sort((x, y) -> x.getSharedResourceTypeIdentifier().compareTo(y.getSharedResourceTypeIdentifier()));
    return result;
  }


  /**
   * returns a sorted list of all synchronizer instances with their description
   */
  public List<NamedSharedResourceSynchronizerDescription> listSynchronizerInstanceDescriptions() {
    List<NamedSharedResourceSynchronizerDescription> result = new ArrayList<>();
    for (Entry<String, SharedResourceSynchronizer> entry : synchronizerInstances.entrySet()) {
      result.add(new NamedSharedResourceSynchronizerDescription(entry.getKey(), entry.getValue().getInstanceDescription()));
    }
    result.sort((x, y) -> x.getName().compareTo(y.getName()));
    return result;
  }


  /**
   * returns true if the given shared resource type has a synchronizer configured, false otherwise
   */
  public synchronized boolean hasConfiguredSynchronizer(String resourceType) {
    return sharedResourceToSynchronizerMap.get(resourceType) != null;
  }


  /**
   * Sets the configuration of the given resource. If synchronizerInstanceIdentifier is null, the
   * resource configuration is deleted.
   */
  public synchronized void configureSharedResourceType(String resource, String synchronizerInstanceIdentifier, boolean copy) {
    configureSharedResourceType(resource, synchronizerInstanceIdentifier, copy, null, null);
  }


  /**
   * Configures a synchronizer and optionally replaces its mode or environment-variable reference.
   * A null synchronizer deletes the configuration; mode-only callers must supply the existing identifier.
   */
  public synchronized void configureSharedResourceType(String resource, String synchronizerInstanceIdentifier, boolean copy,
                                                       Boolean compatibilityMode, String compatibilityModeEnv) {
    if (compatibilityMode != null && compatibilityModeEnv != null) {
      throw new IllegalArgumentException("Compatibility mode and its environment variable are mutually exclusive");
    }
    if (compatibilityMode != null || compatibilityModeEnv != null) {
      if (!sharedResourceToSynchronizerMap.containsKey(resource)) {
        throw new IllegalArgumentException("Unknown shared resource type '" + resource + "'");
      }
      if (synchronizerInstanceIdentifier == null) {
        throw new IllegalArgumentException("Compatibility mode requires a configured synchronizer");
      }
    }
    SharedResourceSynchronizer synchronizer = synchronizerInstances.get(synchronizerInstanceIdentifier);
    if (synchronizerInstanceIdentifier != null && synchronizer == null) {
      throw new IllegalArgumentException("No SharedResourceSynchronizer '" + synchronizerInstanceIdentifier + "' configured");
    }
    String environment = compatibilityModeEnvironments.get(resource);
    boolean mode = sharedResourcePortal.isCompatibilityModeEnabled(resource);
    if (synchronizerInstanceIdentifier == null) {
      environment = null;
      mode = true;
    } else if (compatibilityMode != null) {
      environment = null;
      mode = compatibilityMode;
    } else {
      if (compatibilityModeEnv != null) {
        environment = compatibilityModeEnv;
      }
      if (environment != null) {
        mode = resolveCompatibilityModeEnvironment(environment);
      }
    }
    SharedResourceSynchronizer oldSynchronizer = synchronizerInstances.get(sharedResourceToSynchronizerMap.get(resource));
    if (oldSynchronizer != synchronizer || copy || (compatibilityMode == null && compatibilityModeEnv == null)) {
      for (SharedResourceConfigurationChangeListener changeListener : listeners.getOrDefault(resource, Collections.emptyList())) {
        changeListener.configurationChanged(oldSynchronizer, synchronizer, copy, mode);
      }
    }
    sharedResourceTypeStorage.storeType(resource, synchronizerInstanceIdentifier, mode, environment);
    sharedResourcePortal.configureSharedResource(resource, synchronizer, mode);
    sharedResourceToSynchronizerMap.put(resource, synchronizerInstanceIdentifier);
    if (synchronizerInstanceIdentifier == null || environment == null) {
      compatibilityModeEnvironments.remove(resource);
    } else {
      compatibilityModeEnvironments.put(resource, environment);
    }
  }


  public synchronized SharedResourceDefinition<?> getSharedResourceDefinition(String resource) {
    if (!sharedResourceToSynchronizerMap.containsKey(resource)) {
      throw new IllegalArgumentException("Unknown shared resource type '" + resource + "'");
    }
    return sharedResourceDefinitions.get(resource);
  }


  public synchronized void configureSharedResourceCompatibilityMode(String resource, Boolean mode, String environment) {
    if (mode == null && environment == null) {
      throw new IllegalArgumentException("A compatibility mode or environment variable is required");
    }
    if (!sharedResourceToSynchronizerMap.containsKey(resource)) {
      throw new IllegalArgumentException("Unknown shared resource type '" + resource + "'");
    }
    String synchronizer = sharedResourceToSynchronizerMap.get(resource);
    if (synchronizer == null) {
      throw new IllegalStateException("No SharedResourceSynchronizer configured for '" + resource + "'");
    }
    configureSharedResourceType(resource, synchronizer, false, mode, environment);
  }


  private boolean resolveCompatibilityModeEnvironment(String name) {
    if (name.isBlank()) {
      throw new IllegalArgumentException("Compatibility mode environment variable name must not be empty");
    }
    String value = getEnvironmentVariable(name);
    if ("on".equals(value)) {
      return true;
    }
    if ("off".equals(value)) {
      return false;
    }
    throw new IllegalArgumentException("Environment variable '" + name + "' must be set to 'on' or 'off'");
  }


  protected String getEnvironmentVariable(String name) {
    return System.getenv(name);
  }


  public synchronized boolean isSharedResourceCompatibilityModeEnabled(String resource) {
    if (!sharedResourceToSynchronizerMap.containsKey(resource)) {
      throw new IllegalArgumentException("Unknown shared resource type '" + resource + "'");
    }
    return sharedResourcePortal.isCompatibilityModeEnabled(resource);
  }


  /**
   * Controls ordinary writes of versioned definitions. Unversioned definitions are unaffected.
   * Changes apply to new requests; requests already in progress retain their captured mode.
   * Operators must upgrade every participating factory before disabling compatibility mode.
   */
  public synchronized void setSharedResourceCompatibilityMode(String resource, boolean compatibilityMode) {
    if (!sharedResourceToSynchronizerMap.containsKey(resource)) {
      throw new IllegalArgumentException("Unknown shared resource type '" + resource + "'");
    }
    String synchronizerIdentifier = sharedResourceToSynchronizerMap.get(resource);
    if (synchronizerIdentifier == null) {
      throw new IllegalStateException("No SharedResourceSynchronizer configured for '" + resource + "'");
    }
    SharedResourceSynchronizer synchronizer = synchronizerInstances.get(synchronizerIdentifier);
    if (synchronizer == null) {
      throw new IllegalStateException("No SharedResourceSynchronizer '" + synchronizerIdentifier + "' available");
    }
    configureSharedResourceType(resource, synchronizerIdentifier, false, compatibilityMode, null);
    if (logger.isInfoEnabled()) {
      logger.info("Set compatibility mode for shared resource type '" + resource + "' on synchronizer '"
          + synchronizerIdentifier + "' to " + compatibilityMode);
    }
  }


  /**
   * Deletes the shared resource synchronizer instance. The instance will be stopped. Shared resource types configured to
   * this synchronizer instance will be reset.
   * @param synchronizerInstanceIdentifier which shared resource synchronizer should be deleted
   * @return  list of all shared resource types that were configured to this shared resource synchronizer instance
   */
  public synchronized List<String> deleteSharedResourceSynchronizer(String synchronizerInstanceIdentifier) {
    SharedResourceSynchronizer synchronizer = synchronizerInstances.remove(synchronizerInstanceIdentifier);
    if (synchronizer == null) {
      throw new IllegalArgumentException("Can not remove unknown synchronizer instance '" + synchronizerInstanceIdentifier + "'");
    }
    if (logger.isInfoEnabled()) {
      logger.info("Deleting shared resource synchronizer instance '" + synchronizerInstanceIdentifier + "' - " + synchronizer);
    }

    synchronizer.stop();

    List<String> result = new ArrayList<>();
    Set<Entry<String, String>> entries = new HashSet<>(sharedResourceToSynchronizerMap.entrySet());
    for (Entry<String, String> entry : entries) {
      String entrySharedResourceType = entry.getKey();
      String entrySynchronizerInstanceId = entry.getValue();
      if (Objects.equals(synchronizerInstanceIdentifier, entrySynchronizerInstanceId)) {
        sharedResourceToSynchronizerMap.put(entrySharedResourceType, null);
        sharedResourcePortal.configureSharedResource(entrySharedResourceType, null, true);
        compatibilityModeEnvironments.remove(entrySharedResourceType);
        result.add(entrySharedResourceType);
      }
    }

    sharedResourceTypeStorage.deleteTypes(result);
    sharedResourceSynchronizerStorage.deleteInstance(synchronizerInstanceIdentifier);

    return result;
  }


  public void startSharedResourceSynchronizerInstance(String synchronizerInstanceIdentifier) {
    SharedResourceSynchronizer synchronizer = synchronizerInstances.get(synchronizerInstanceIdentifier);
    if (synchronizer == null) {
      throw new IllegalArgumentException("Can not start unknown synchronizer instance '" + synchronizerInstanceIdentifier + "'");
    }
    if (logger.isInfoEnabled()) {
      logger.info("Starting shared resource synchronizer instance '" + synchronizerInstanceIdentifier + "' - " + synchronizer);
    }
    synchronizer.start();
  }


  public void stopSharedResourceSynchronizerInstance(String synchronizerInstanceIdentifier) {
    SharedResourceSynchronizer synchronizer = synchronizerInstances.get(synchronizerInstanceIdentifier);
    if (synchronizer == null) {
      throw new IllegalArgumentException("Can not stop unknown synchronizer instance '" + synchronizerInstanceIdentifier + "'");
    }
    if (logger.isInfoEnabled()) {
      logger.info("Stopping shared resource synchronizer instance '" + synchronizerInstanceIdentifier + "' - " + synchronizer);
    }
    synchronizer.stop();
  }


  /**
   * creates the given SharedResourceInstances
   * @param <T> type of the shared resource
   * @param resource definition of the shared resource
   * @param data shared resource instances to create
   * @return if creation was successful, isSuccess() returns true. If an error occurred, isSuccess() returns false and the
   * exception is accessible using getException(). getResources() will always return null.
   */
  public <T> SharedResourceRequestResult<T> create(SharedResourceDefinition<T> resource, List<SharedResourceInstance<T>> data) {
    return sharedResourcePortal.create(resource, data);
  }


  /**
   * Reads the resource instances for the given ids
   * @param <T> type of the shared resource
   * @param resource definition of the shared resource
   * @param ids which shared resource instances to read
   * @return if the read was successful, isSuccess() returns true and getResources() contains the shared resource instances. 
   * If an error occurred, isSuccess() returns false and the exception is accessible using getException(). If some or all of
   * the resources were not present, isSuccess() returns true, but getResources() returns a shorter list than ids.
   */
  public <T> SharedResourceRequestResult<T> read(SharedResourceDefinition<T> resource, List<String> ids) {
    return sharedResourcePortal.read(resource, ids);
  }


  /**
   * Reads all resource instances for the given resource type
   * @param <T> type of the shared resource
   * @param resource definition of the shared resource
   * @return if the read was successful, isSuccess() returns true and getResources() contains all shared resource instances for this type. 
   * If an error occurred, isSuccess() returns false and the exception is accessible using getException().
   */
  public <T> SharedResourceRequestResult<T> readAll(SharedResourceDefinition<T> resource) {
    return sharedResourcePortal.readAll(resource);
  }


  /**
   * Updates the resource instances identified by ids by applying the update function. First, all relevant shared resource instances are
   * loaded. If any resource instance was not found, the update fails. Afterwards, the update function is called for each resource instance.
   * Finally, the updated shared resource instances are persisted. An exception during the update will result in no changes being applyed to
   * any of the involved shared resource instances.  
   * @param <T> type of the shared resource
   * @param resource  definition of the shared resource
   * @param ids which resource instances to update
   * @param update how to update a resource instance. Will be called once for each resource instance. May return null to abort the update.
   * @return if the update was successful, isSuccess() returns true.
   * If an error occurred, isSuccess() returns false and the exception is accessible using getException().
   * If not all shared resource instances were found, the update fails.
   */
  public <T> SharedResourceRequestResult<T> update(SharedResourceDefinition<T> resource, List<String> ids,
                                                   Function<SharedResourceInstance<T>, SharedResourceInstance<T>> update) {
    return sharedResourcePortal.update(resource, ids, update);
  }


  /**
   * Deletes the resource instances identified by ids.
   * @param <T> type of the shared resource
   * @param resource  definition of the shared resource
   * @param ids which resource instances to delete
   * @return if the delete was successful, isSuccess() returns true.
   * If an error occurred, isSuccess() returns false and the exception is accessible using getException().
   * If not all shared resource instances were found, the delete still succeeds. getResources() will always return null.
   */
  public <T> SharedResourceRequestResult<T> delete(SharedResourceDefinition<T> resource, List<String> ids) {
    return sharedResourcePortal.delete(resource, ids);
  }
}
