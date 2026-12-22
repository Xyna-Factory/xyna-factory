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
package com.gip.xyna.xprc.xsched;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.Base64;

import com.gip.xyna.xprc.xsched.CapacityManagement.State;

import junit.framework.TestCase;

public class CapacityInformationTest extends TestCase {

  public void testScopeParticipatesInEqualityAndCanBeChanged() {
    CapacityInformation legacy = new CapacityInformation("capacity", 5, 2, State.ACTIVE, false);
    CapacityInformation local = new CapacityInformation("capacity", 5, 2, State.ACTIVE, true);

    assertFalse(legacy.isLocal());
    assertFalse(legacy.equals(local));
    local.hashCode();
    local.setLocal(false);
    assertEquals(legacy, local);
    assertEquals(legacy.hashCode(), local.hashCode());
    local.setLocal(true);
    assertTrue(local.isLocal());
  }

  public void testSerializationPreservesLocalFlag() throws Exception {
    CapacityInformation information = new CapacityInformation("capacity", 5, 2, State.ACTIVE, true);
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (ObjectOutputStream output = new ObjectOutputStream(bytes)) {
      output.writeObject(information);
    }

    try (ObjectInputStream input = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
      CapacityInformation restored = (CapacityInformation) input.readObject();
      assertTrue(restored.isLocal());
      assertEquals(information, restored);
    }
  }

  public void testLegacySerializationDefaultsToGlobal() throws Exception {
    byte[] bytes = Base64.getDecoder().decode(
        "rO0ABXNyACxjb20uZ2lwLnh5bmEueHByYy54c2NoZWQuQ2FwYWNpdHlJbmZvcm1hdGlvbgQLxTNyZC7kAgAFSQAHYmluZGluZ0kAC2NhcmRpbmFsaXR5"
        + "SQAFaW51c2VMAARuYW1ldAASTGphdmEvbGFuZy9TdHJpbmc7TAAFc3RhdGV0ADNMY29tL2dpcC94eW5hL3hwcmMveHNjaGVkL0NhcGFjaXR5"
        + "TWFuYWdlbWVudCRTdGF0ZTt4cAAAAAAAAAAFAAAAAnQACGNhcGFjaXR5fnIAMWNvbS5naXAueHluYS54cHJjLnhzY2hlZC5DYXBhY2l0eU1h"
        + "bmFnZW1lbnQkU3RhdGUAAAAAAAAAABIAAHhyAA5qYXZhLmxhbmcuRW51bQAAAAAAAAAAEgAAeHB0AAZBQ1RJVkU=");
    try (ObjectInputStream input = new ObjectInputStream(new ByteArrayInputStream(bytes))) {
      CapacityInformation restored = (CapacityInformation) input.readObject();
      assertFalse(restored.isLocal());
      assertEquals(new CapacityInformation("capacity", 5, 2, State.ACTIVE, false), restored);
    }
  }
}
