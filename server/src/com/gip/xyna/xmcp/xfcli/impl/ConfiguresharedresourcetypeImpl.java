/*
 * - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - - -
 * Copyright 2022 Xyna GmbH, Germany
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
package com.gip.xyna.xmcp.xfcli.impl;



import java.io.OutputStream;

import com.gip.xyna.XynaFactory;
import com.gip.xyna.utils.exceptions.XynaException;
import com.gip.xyna.xmcp.xfcli.ReturnCode;
import com.gip.xyna.xmcp.xfcli.XynaCommandImplementation;
import com.gip.xyna.xmcp.xfcli.generated.Configuresharedresourcetype;
import com.gip.xyna.xnwh.sharedresources.SharedResourceManagement;
import com.gip.xyna.xnwh.sharedresources.SharedResourceTypeStorable;



public class ConfiguresharedresourcetypeImpl extends XynaCommandImplementation<Configuresharedresourcetype> {

  public void execute(OutputStream statusOutputStream, Configuresharedresourcetype payload) throws XynaException {
    String resourceType = payload.getResourceType();
    String synchronizerInstanceName = payload.getDelete() ? null : payload.getSynchronizerInstanceName();

    try {
      String modeValue = payload.getCompatibilityMode();
      String environment = payload.getCompatibilityModeEnv();
      boolean changesMode = modeValue != null || environment != null;
      if (modeValue != null && environment != null) {
        throw new IllegalArgumentException("Use either -compatibilityMode or -compatibilityModeEnv, not both.");
      }
      if (payload.getDelete() && changesMode) {
        throw new IllegalArgumentException("Compatibility options cannot be combined with -delete.");
      }
      Boolean mode = null;
      if (modeValue != null) {
        if (!"on".equals(modeValue) && !"off".equals(modeValue)) {
          throw new IllegalArgumentException("Compatibility mode must be 'on' or 'off'.");
        }
        mode = "on".equals(modeValue);
      }
      SharedResourceManagement management = getSharedResourceManagement();
      if (!payload.getDelete() && synchronizerInstanceName == null) {
        if (!changesMode || payload.getCopy()) {
          throw new IllegalArgumentException("Synchronizer instance name must be provided unless only changing compatibility mode.");
        }
        management.configureSharedResourceCompatibilityMode(resourceType, mode, environment);
      } else {
        management.configureSharedResourceType(resourceType, synchronizerInstanceName, payload.getCopy(), mode, environment);
      }
      if (payload.getDelete()) {
        writeLineToCommandLine(statusOutputStream,
                               String.format("Successfully deleted configuration of shared resource type %s", resourceType));
      } else {
        for (SharedResourceTypeStorable type : management.listSharedResourceTypes()) {
          if (resourceType.equals(type.getSharedResourceTypeIdentifier())) {
            writeLineToCommandLine(statusOutputStream, "Configured shared resource type '", resourceType,
                                   "' on the current factory with synchronizer '", type.getSynchronizerInstanceIdentifier(),
                                   "', compatibility mode: ", type.isCompatibilityModeEnabled() ? "on" : "off",
                                   type.getCompatibilityModeEnv() == null ? "" : " (environment: " + type.getCompatibilityModeEnv() + ")");
          }
        }
        if (changesMode) {
          writeLineToCommandLine(statusOutputStream,
              "All participating factories must support the current format before allowing current-format writes. This setting affects this factory only.");
        }
      }
      writeEndToCommandLine(statusOutputStream, ReturnCode.SUCCESS);
    } catch (RuntimeException e) {
      writeLineToCommandLine(statusOutputStream, "Error configuring shared resource type: " + e.getMessage());
      writeEndToCommandLine(statusOutputStream, ReturnCode.GENERAL_ERROR);
    }
  }

  protected SharedResourceManagement getSharedResourceManagement() {
    return XynaFactory.getInstance().getXynaNetworkWarehouse().getSharedResourceManagement();
  }

}
