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



public abstract class SharedResourceDefinition<T> {

  private final String path;


  public SharedResourceDefinition(String path) {
    this.path = path;
  }


  public abstract byte[] serialize(T value);


  public abstract SharedResourceInstance<T> deserialize(byte[] value, String id, Long created);


  /**
   * Legacy definitions support only version 0. Versioned definitions override this method
   * and the version-aware deserializer, rejecting formats they cannot represent.
   */
  public byte[] serialize(T value, byte version) {
    requireLegacyVersion(version);
    return serialize(value);
  }


  /**
   * The returned instance must retain the supplied version for subsequent updates.
   */
  public SharedResourceInstance<T> deserialize(byte[] value, String id, Long created, byte version) {
    requireLegacyVersion(version);
    return deserialize(value, id, created);
  }


  private void requireLegacyVersion(byte version) {
    if (version != SharedResourceInstance.LEGACY_VERSION) {
      throw new IllegalArgumentException("Unsupported shared resource version " + version + " for " + path);
    }
  }


  public String getPath() {
    return path;
  }
}
