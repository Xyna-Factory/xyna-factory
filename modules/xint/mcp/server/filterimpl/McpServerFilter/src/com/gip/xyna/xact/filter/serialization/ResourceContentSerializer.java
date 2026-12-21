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
package com.gip.xyna.xact.filter.serialization;



import com.gip.xyna.utils.misc.JsonBuilder;
import com.gip.xyna.utils.misc.JsonSerializable;

import xint.mcp.schema.BinaryResourceContent;
import xint.mcp.schema.ResourceContent;
import xint.mcp.schema.TextResourceContent;



public class ResourceContentSerializer implements JsonSerializable {

  private final ResourceContent content;


  public ResourceContentSerializer(ResourceContent content) {
    this.content = content;
  }


  @Override
  public void toJson(JsonBuilder jb) {
    jb.addStringAttribute("uri", content.getUri());
    jb.addOptionalStringAttribute("mimeType", content.getMimeType());
    if (content instanceof BinaryResourceContent) {
      jb.addStringAttribute("blob", ((BinaryResourceContent) content).getBlob());
    } else if (content instanceof TextResourceContent) {
      jb.addStringAttribute("text", ((TextResourceContent) content).getText());
    }
  }

}
