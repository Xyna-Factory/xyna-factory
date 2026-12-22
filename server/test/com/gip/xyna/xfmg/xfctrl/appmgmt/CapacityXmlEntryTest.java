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

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

import javax.xml.parsers.SAXParserFactory;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.xml.sax.SAXException;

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

  public void testExportAndImportLocalAndGlobalCapacities() throws Exception {
    ApplicationXmlEntry application = new ApplicationXmlEntry("application", "1", null);
    application.getCapacities().add(new CapacityXmlEntry(false, "global", 2, State.ACTIVE, false));
    application.getCapacities().add(new CapacityXmlEntry(false, "local", 3, State.DISABLED, true));

    Document document = application.buildXmlDocument();
    Element global = (Element) document.getElementsByTagName("Capacity").item(0);
    Element local = (Element) document.getElementsByTagName("Capacity").item(1);
    assertEquals("false", global.getElementsByTagName("Local").item(0).getTextContent());
    assertEquals("true", local.getElementsByTagName("Local").item(0).getTextContent());

    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    TransformerFactory.newInstance().newTransformer().transform(new DOMSource(document), new StreamResult(bytes));
    ApplicationXmlEntry parsed = parse(bytes.toByteArray());
    assertEquals(application.getCapacities(), parsed.getCapacities());
  }

  public void testMissingLocalFlagDefaultsToGlobal() throws Exception {
    ApplicationXmlEntry parsed = parse(applicationWithLocalElement(""));
    assertFalse(parsed.getCapacities().get(0).isLocal());
  }

  public void testInvalidLocalFlagIsRejected() throws Exception {
    try {
      parse(applicationWithLocalElement("<Local>invalid</Local>"));
      fail("Invalid local flag should fail import");
    } catch (SAXException e) {
      assertTrue(e.getMessage().contains("capacity local flag"));
    }
  }

  private byte[] applicationWithLocalElement(String localElement) {
    String xml = "<Application applicationName=\"application\" versionName=\"1\" xmlVersion=\"1.1\">"
        + "<Capacities><Capacity><Name>capacity</Name><Cardinality>2</Cardinality>"
        + localElement + "</Capacity></Capacities></Application>";
    return xml.getBytes(StandardCharsets.UTF_8);
  }

  private ApplicationXmlEntry parse(byte[] xml) throws Exception {
    ApplicationXmlHandler handler = new ApplicationXmlHandler();
    SAXParserFactory.newInstance().newSAXParser().parse(new ByteArrayInputStream(xml), handler);
    return handler.getApplicationXmlEntry();
  }
}
