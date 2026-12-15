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
package com.gip.xyna.xmcp.xfcli.impl;

import java.io.ByteArrayOutputStream;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

import org.apache.commons.cli.GnuParser;

import com.gip.xyna.XynaFactory;
import com.gip.xyna.XynaFactoryBase;
import com.gip.xyna.xmcp.Channel;
import com.gip.xyna.xmcp.xfcli.generated.Addcapacity;
import com.gip.xyna.xprc.xsched.CapacityManagement.State;

import junit.framework.TestCase;

public class AddcapacityImplTest extends TestCase {

  @SuppressWarnings("deprecation")
  public void testLegacyPortalOverloadDefaultsToGlobal() throws Exception {
    List<Boolean> flags = new ArrayList<>();
    Channel portal = (Channel) Proxy.newProxyInstance(Channel.class.getClassLoader(), new Class<?>[] { Channel.class },
        (proxy, method, args) -> {
          if (method.isDefault()) {
            return MethodHandles.privateLookupIn(method.getDeclaringClass(), MethodHandles.lookup())
                .unreflectSpecial(method, method.getDeclaringClass()).bindTo(proxy).invokeWithArguments(args);
          }
          if (method.getName().equals("addCapacity") && args.length == 4) {
            flags.add((Boolean) args[3]);
            return true;
          }
          throw new UnsupportedOperationException(method.getName());
        });

    assertTrue(portal.addCapacity("old", 2, State.ACTIVE));
    assertTrue(portal.addCapacity("new", 3, State.ACTIVE, true));
    assertEquals(List.of(false, true), flags);
  }

  public void testLocalOptionIsForwarded() throws Exception {
    XynaFactoryBase original = XynaFactory.getInstance();
    List<Boolean> localValues = new ArrayList<>();
    Channel portal = (Channel) Proxy.newProxyInstance(Channel.class.getClassLoader(), new Class<?>[] { Channel.class },
        (proxy, method, args) -> {
          if (method.getName().equals("addCapacity") && args.length == 4) {
            assertEquals("capacity", args[0]);
            assertEquals(5, args[1]);
            assertEquals(State.ACTIVE, args[2]);
            localValues.add((Boolean) args[3]);
            return true;
          }
          throw new UnsupportedOperationException(method.getName());
        });
    XynaFactoryBase factory = (XynaFactoryBase) Proxy.newProxyInstance(XynaFactoryBase.class.getClassLoader(),
        new Class<?>[] { XynaFactoryBase.class }, (proxy, method, args) -> {
          if (method.getName().equals("getXynaMultiChannelPortalPortal")) {
            return portal;
          }
          throw new UnsupportedOperationException(method.getName());
        });
    XynaFactory.setInstance(factory);
    try {
      AddcapacityImpl command = new AddcapacityImpl();
      for (String[] args : new String[][] {
          { "-name", "capacity", "-cardinality", "5" },
          { "-name", "capacity", "-cardinality", "5", "-l" },
          { "-name", "capacity", "-cardinality", "5", "--local" } }) {
        ParsedAddcapacity payload = new ParsedAddcapacity();
        payload.parse(args);
        command.execute(new ByteArrayOutputStream(), payload);
      }
      assertEquals(List.of(false, true, true), localValues);
    } finally {
      XynaFactory.setInstance(original);
    }
  }

  private static class ParsedAddcapacity extends Addcapacity {
    private void parse(String[] args) throws Exception {
      setFieldsByParsedOptions(new GnuParser().parse(getAllOptions(), args).getOptions());
    }
  }
}
