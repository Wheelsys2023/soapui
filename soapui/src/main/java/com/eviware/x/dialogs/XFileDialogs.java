/*
 * SoapUI, Copyright (C) 2004-2022 SmartBear Software
 *
 * Licensed under the EUPL, Version 1.1 or - as soon as they will be approved by the European Commission - subsequent 
 * versions of the EUPL (the "Licence"); 
 * You may not use this work except in compliance with the Licence. 
 * You may obtain a copy of the Licence at: 
 * 
 * http://ec.europa.eu/idabc/eupl 
 * 
 * Unless required by applicable law or agreed to in writing, software distributed under the Licence is 
 * distributed on an "AS IS" basis, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either 
 * express or implied. See the Licence for the specific language governing permissions and limitations 
 * under the Licence. 
 */

package com.eviware.x.dialogs;

import java.io.File;
import java.util.Collections;
import java.util.List;

/**
 * @author Lars
 */
public interface XFileDialogs {
    File saveAs(Object action, String title, String extension, String fileType, File defaultFile);

    File saveAs(Object action, String title);

    File saveAsDirectory(Object action, String title, File defaultDirectory);

    File open(Object action, String title, String extension, String fileType, String current);

    File openXML(Object action, String title);

    /**
     * Lets the user select one or more XML files
     *
     * @return the selected files, empty if cancelled
     */
    default List<File> openXMLFiles(Object action, String title) {
        File file = openXML(action, title);
        return file == null ? Collections.<File>emptyList() : Collections.singletonList(file);
    }

    File openDirectory(Object action, String string, File defaultDirectory);

    File openFileOrDirectory(Object action, String title, File defaultDirectory);
}
