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
import java.util.function.Function;



/**
 * Adapts a single serialized format's Java type S to the common in-memory model T.
 * Conversions are explicit, including handling of null values. The write conversion must
 * reject values that the stored format cannot represent rather than silently discarding fields.
 */
public class ConvertingSharedResourceDefinition<S, T> extends SharedResourceDefinition<T> {

  private final SharedResourceDefinition<S> storedDefinition;
  private final Function<? super S, ? extends T> fromStoredValue;
  private final Function<? super T, ? extends S> toStoredValue;


  public ConvertingSharedResourceDefinition(SharedResourceDefinition<S> storedDefinition,
                                           Function<? super S, ? extends T> fromStoredValue,
                                           Function<? super T, ? extends S> toStoredValue) {
    super(Objects.requireNonNull(storedDefinition, "storedDefinition").getPath());
    this.storedDefinition = storedDefinition;
    this.fromStoredValue = Objects.requireNonNull(fromStoredValue, "fromStoredValue");
    this.toStoredValue = Objects.requireNonNull(toStoredValue, "toStoredValue");
  }


  @Override
  public byte[] serialize(T value, byte version) {
    return storedDefinition.serialize(toStoredValue.apply(value), version);
  }


  @Override
  public SharedResourceInstance<T> deserialize(byte[] value, String id, Long created, byte version) {
    SharedResourceInstance<S> stored = storedDefinition.deserialize(value, id, created, version);
    return new SharedResourceInstance<>(stored.getId(), stored.getCreated(), fromStoredValue.apply(stored.getValue()),
                                        stored.getVersion());
  }
}
