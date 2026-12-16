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

package com.eviware.soapui.impl.actions;

import com.eviware.soapui.SoapUIExtensionClassLoader;
import com.eviware.soapui.SoapUIExtensionClassLoader.SoapUIClassLoaderState;
import com.eviware.soapui.analytics.Analytics;
import com.eviware.soapui.analytics.SoapUIActions;
import com.eviware.soapui.impl.WorkspaceImpl;
import com.eviware.soapui.impl.wsdl.WsdlProject;
import com.eviware.soapui.support.MessageSupport;
import com.eviware.soapui.support.UISupport;
import com.eviware.soapui.support.action.support.AbstractSoapUIAction;

import java.io.File;
import java.util.List;

/**
 * Actions for importing existing SoapUI project files into the current
 * workspace
 *
 * @author Ole.Matzura
 */

public class ImportWsdlProjectAction extends AbstractSoapUIAction<WorkspaceImpl> {
    public static final String SOAPUI_ACTION_ID = "ImportWsdlProjectAction";
    public static final MessageSupport messages = MessageSupport.getMessages(ImportWsdlProjectAction.class);

    public ImportWsdlProjectAction() {
        super(messages.get("title"), messages.get("description"));
    }

    public void perform(WorkspaceImpl workspace, Object param) {
        if (param == null || param instanceof SoapUIActions) {
            List<File> files = UISupport.getFileDialogs().openXMLFiles(this, messages.get("prompt.title"));
            if (!files.isEmpty() && new ProjectFilesImporter(workspace).importAndReport(files) > 0) {
                Analytics.trackAction(param == null ? SoapUIActions.IMPORT_PROJECT : (SoapUIActions) param);
            }
            return;
        }

        File file = new File(param.toString());
        String fileName = file.getAbsolutePath();
        if (fileName == null) {
            return;
        }

        SoapUIClassLoaderState state = SoapUIExtensionClassLoader.ensure();
        try {
            WsdlProject project = (WsdlProject) workspace.importProject(fileName);
            if (project != null) {
                UISupport.select(project);
            }
            Analytics.trackAction(SoapUIActions.IMPORT_PROJECT);
        } catch (Exception ex) {
            UISupport.showErrorMessage(ex);
        } finally {
            state.restore();
        }
    }
}
