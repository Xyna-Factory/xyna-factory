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

package com.gip.xyna.xprc.xsched;



import java.security.AccessController;
import java.security.PrivilegedAction;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

import com.gip.xyna.xfmg.Constants;



public class XynaDaemonFactory implements ThreadFactory {

  private static AtomicInteger count = new AtomicInteger(0);


  public XynaDaemonFactory() {
  }


  //TODO: Remove AccessController wrapper once the java version baseline moves to JAVA 25 
  @SuppressWarnings("removal")
  public Thread newThread(final Runnable r) {
    // Keep the creating thread's AccessControlContext from being retained on pre-JDK-24 runtimes.
    return AccessController.doPrivileged(new PrivilegedAction<Thread>() {

      public Thread run() {
        Thread t = new Thread(r);

        if (t.getPriority() != Constants.DEFAULT_THREAD_PRIORITY) {
          t.setPriority(Constants.DEFAULT_THREAD_PRIORITY);
        }

        t.setDaemon(true);
        t.setName("Xyna WorkerDaemon (prio " + Constants.DEFAULT_THREAD_PRIORITY + ", count " + count.getAndIncrement()
            + ")");

        return t;
      }
    });


  }

}
