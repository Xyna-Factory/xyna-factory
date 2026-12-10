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
package xfmg.tokenmanagement;

import xfmg.tokenmanagement.service.TokenManagementException.Code;
import xfmg.tokenmanagement.service.TokenManagementException;
import xfmg.tokenmanagement.service.TokenManagementService;
import xfmg.tokenmanagement.storage.OdsTokenRecordRepository;

public final class TokenManagementServiceRuntime {

  private static volatile TokenManagementService service;

  private TokenManagementServiceRuntime() {
  }

  public static synchronized void start() {
    if (service != null) {
      return;
    }
    OdsTokenRecordRepository.initializeStorage();
    service = new TokenManagementService(new OdsTokenRecordRepository());
  }

  public static synchronized void stop() {
    if (service == null) {
      return;
    }
    OdsTokenRecordRepository.shutdownStorage();
    service = null;
  }

  public static TokenManagementService getService() {
    TokenManagementService current = service;
    if (current == null) {
      throw new TokenManagementException(Code.INTERNAL, "TokenManagement service is not initialized.");
    }
    return current;
  }
}
