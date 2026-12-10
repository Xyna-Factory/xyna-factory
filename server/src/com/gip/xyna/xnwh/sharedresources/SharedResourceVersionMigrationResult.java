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
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.gip.xyna.xnwh.sharedresources;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Results of one migration pass. Successful verification describes a snapshot, not cluster-wide completion.
 */
public class SharedResourceVersionMigrationResult {

  private final String synchronizerIdentifier;
  private final int migrated;
  private final int alreadyCurrent;
  private final int skipped;
  private final Map<String, Exception> failures;
  private final int verifiedCurrent;
  private final int remainingPrevious;
  private final Exception verificationFailure;

  SharedResourceVersionMigrationResult(String synchronizerIdentifier, int migrated, int alreadyCurrent, int skipped,
                                      Map<String, Exception> failures, int verifiedCurrent, int remainingPrevious,
                                      Exception verificationFailure) {
    this.synchronizerIdentifier = synchronizerIdentifier;
    this.migrated = migrated;
    this.alreadyCurrent = alreadyCurrent;
    this.skipped = skipped;
    this.failures = Collections.unmodifiableMap(new LinkedHashMap<>(failures));
    this.verifiedCurrent = verifiedCurrent;
    this.remainingPrevious = remainingPrevious;
    this.verificationFailure = verificationFailure;
  }

  public String getSynchronizerIdentifier() {
    return synchronizerIdentifier;
  }

  public int getMigrated() {
    return migrated;
  }

  public int getAlreadyCurrent() {
    return alreadyCurrent;
  }

  public int getSkipped() {
    return skipped;
  }

  public Map<String, Exception> getFailures() {
    return failures;
  }

  public int getVerifiedCurrent() {
    return verifiedCurrent;
  }

  public int getRemainingPrevious() {
    return remainingPrevious;
  }

  public Exception getVerificationFailure() {
    return verificationFailure;
  }

  public boolean isSuccess() {
    return failures.isEmpty() && verificationFailure == null && remainingPrevious == 0;
  }
}
