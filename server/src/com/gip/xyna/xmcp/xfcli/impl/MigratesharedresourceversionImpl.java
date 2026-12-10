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
package com.gip.xyna.xmcp.xfcli.impl;

import java.io.OutputStream;
import java.util.Map;

import com.gip.xyna.XynaFactory;
import com.gip.xyna.utils.exceptions.XynaException;
import com.gip.xyna.xmcp.xfcli.ReturnCode;
import com.gip.xyna.xmcp.xfcli.XynaCommandImplementation;
import com.gip.xyna.xmcp.xfcli.generated.Migratesharedresourceversion;
import com.gip.xyna.xnwh.sharedresources.SharedResourceManagement;
import com.gip.xyna.xnwh.sharedresources.SharedResourceVersionMigrationResult;



public class MigratesharedresourceversionImpl extends XynaCommandImplementation<Migratesharedresourceversion> {

  public void execute(OutputStream statusOutputStream, Migratesharedresourceversion payload) throws XynaException {
    String resourceType = payload.getResourceType();
    writeLineToCommandLine(statusOutputStream, "Prerequisite: all participating factories must support the current format.");
    writeLineToCommandLine(statusOutputStream, "Migration writes the current format regardless of local compatibility mode.");
    SharedResourceVersionMigrationResult result;
    try {
      result = getSharedResourceManagement().migrateSharedResourceVersion(resourceType);
    } catch (RuntimeException e) {
      writeLineToCommandLine(statusOutputStream, "Error migrating shared resource type '", resourceType, "': ", e);
      if (e.getCause() != null) {
        writeLineToCommandLine(statusOutputStream, "Caused by: ", e.getCause());
      }
      writeEndToCommandLine(statusOutputStream, ReturnCode.GENERAL_ERROR);
      return;
    }
    writeLineToCommandLine(statusOutputStream, "Migration pass for '", resourceType, "' on synchronizer '",
                           result.getSynchronizerIdentifier(), "':");
    writeLineToCommandLine(statusOutputStream, "Migrated: ", result.getMigrated(), ", already-current: ", result.getAlreadyCurrent(),
                           ", skipped (deleted): ", result.getSkipped(), ", failed: ", result.getFailures().size());
    for (Map.Entry<String, Exception> failure : result.getFailures().entrySet()) {
      writeLineToCommandLine(statusOutputStream, "Failed record '", failure.getKey(), "': ", failure.getValue());
    }
    if (result.getVerificationFailure() != null) {
      writeLineToCommandLine(statusOutputStream, "Snapshot verification failed: ", result.getVerificationFailure());
      if (result.getVerificationFailure().getCause() != null) {
        writeLineToCommandLine(statusOutputStream, "Caused by: ", result.getVerificationFailure().getCause());
      }
    } else {
      writeLineToCommandLine(statusOutputStream, "Final snapshot: ", result.getVerifiedCurrent(), " current-format records; ",
                             result.getRemainingPrevious(), " previous-format records remaining.");
    }
    writeLineToCommandLine(statusOutputStream,
                           "This pass does not certify cluster-wide completion; concurrent writers may create previous-format records.");
    writeLineToCommandLine(statusOutputStream, result.isSuccess() ? "Migration pass verified." : "Migration pass incomplete; rerun after resolving errors.");
    writeEndToCommandLine(statusOutputStream, result.isSuccess() ? ReturnCode.SUCCESS : ReturnCode.GENERAL_ERROR);
  }


  protected SharedResourceManagement getSharedResourceManagement() {
    return XynaFactory.getInstance().getXynaNetworkWarehouse().getSharedResourceManagement();
  }

}
