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
import java.util.function.Function;



public interface SharedResourceSynchronizer {

  public String getInstanceDescription();


  public void start();


  public void stop();


  /**
   * Stores each instance using its explicit version and the definition's version-aware serializer.
   */
  public <T> SharedResourceRequestResult<T> create(SharedResourceDefinition<T> resource, List<SharedResourceInstance<T>> data);


  /**
   * Returns instances with their stored versions, using the version-aware deserializer.
   * Unsupported or corrupt versions must fail the request.
   */
  public <T> SharedResourceRequestResult<T> read(SharedResourceDefinition<T> resource, List<String> ids);


  /**
   * Reads all instances with the same version guarantees as {@link #read}.
   */
  public <T> SharedResourceRequestResult<T> readAll(SharedResourceDefinition<T> resource);


  /**
   * Supplies the stored version to the callback and writes the returned instance's explicit version.
   */
  public <T> SharedResourceRequestResult<T> update(SharedResourceDefinition<T> resource, List<String> ids,
                                                   Function<SharedResourceInstance<T>, SharedResourceInstance<T>> update);


  public <T> SharedResourceRequestResult<T> delete(SharedResourceDefinition<T> resource, List<String> ids);
}
