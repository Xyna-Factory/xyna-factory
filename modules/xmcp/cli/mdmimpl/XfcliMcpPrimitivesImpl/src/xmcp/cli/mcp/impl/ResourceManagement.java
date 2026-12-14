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
package xmcp.cli.mcp.impl;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import xact.templates.Document;

public final class ResourceManagement {

  private ResourceManagement() {
  }

  public static Document loadResource(String path) {
    try (InputStream input = ResourceManagement.class.getClassLoader().getResourceAsStream("resources/" + path)) {
      if (input == null) {
        throw new IllegalStateException("MCP resource not found: " + path);
      }
      return new Document.Builder().text(new String(input.readAllBytes(), StandardCharsets.UTF_8)).instance();
    } catch (IOException e) {
      throw new IllegalStateException("Could not load MCP resource: " + path, e);
    }
  }
}
