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
package com.gip.xyna.xfmg.xfctrl.appmgmt;

import com.gip.xyna.xfmg.xfctrl.appmgmt.ApplicationXmlEntry.CapacityXmlEntry;
import com.gip.xyna.xprc.xsched.CapacityManagement.State;

import junit.framework.TestCase;

public class CapacityXmlEntryTest extends TestCase {

  public void testLocalFlagParticipatesInEqualityAndHashCode() {
    CapacityXmlEntry global = new CapacityXmlEntry(false, "capacity", 2, State.ACTIVE, false);
    CapacityXmlEntry local = new CapacityXmlEntry(false, "capacity", 2, State.ACTIVE, true);
    CapacityXmlEntry localCopy = new CapacityXmlEntry(false, "capacity", 2, State.ACTIVE, true);

    assertFalse(global.equals(local));
    assertFalse(local.equals(global));
    assertEquals(local, localCopy);
    assertEquals(local.hashCode(), localCopy.hashCode());
    assertFalse(global.hashCode() == local.hashCode());
  }
}
