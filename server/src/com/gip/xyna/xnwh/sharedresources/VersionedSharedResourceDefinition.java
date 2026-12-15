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



import java.util.Objects;



/**
 * Assigns explicit versions to two single-format definitions.
 * Both definitions expose the current in-memory model T. When the previous format uses a different
 * Java type, adapt it with {@link ConvertingSharedResourceDefinition} and explicit read/write conversions.
 * The selected single-format definition receives the same version as the wrapper.
 */
public class VersionedSharedResourceDefinition<T> extends SharedResourceDefinition<T> {

  private final byte previousVersion;
  private final SharedResourceDefinition<T> previousDefinition;
  private final byte currentVersion;
  private final SharedResourceDefinition<T> currentDefinition;


  public VersionedSharedResourceDefinition(byte previousVersion, SharedResourceDefinition<T> previousDefinition,
                                          byte currentVersion, SharedResourceDefinition<T> currentDefinition) {
    super(Objects.requireNonNull(previousDefinition, "previousDefinition").getPath());
    Objects.requireNonNull(currentDefinition, "currentDefinition");
    if (previousVersion == currentVersion) {
      throw new IllegalArgumentException("Shared resource versions must be distinct");
    }
    if (!Objects.equals(previousDefinition.getPath(), currentDefinition.getPath())) {
      throw new IllegalArgumentException("Shared resource definitions must have the same path");
    }
    this.previousVersion = previousVersion;
    this.previousDefinition = previousDefinition;
    this.currentVersion = currentVersion;
    this.currentDefinition = currentDefinition;
  }


  @Override
  public byte[] serialize(T value, byte version) {
    return definitionFor(version).serialize(value, version);
  }


  @Override
  public SharedResourceInstance<T> deserialize(byte[] value, String id, Long created, byte version) {
    SharedResourceInstance<T> instance = definitionFor(version).deserialize(value, id, created, version);
    return new SharedResourceInstance<>(instance.getId(), instance.getCreated(), instance.getValue(), version);
  }


  private SharedResourceDefinition<T> definitionFor(byte version) {
    if (version == previousVersion) {
      return previousDefinition;
    }
    if (version == currentVersion) {
      return currentDefinition;
    }
    throw new IllegalArgumentException("Unsupported shared resource version " + version + " for " + getPath());
  }


  public byte getPreviousVersion() {
    return previousVersion;
  }


  public byte getCurrentVersion() {
    return currentVersion;
  }


  /**
   * Selects the format for newly created records.
   */
  public byte getWriteVersion(boolean compatibilityMode) {
    return compatibilityMode ? previousVersion : currentVersion;
  }
}
