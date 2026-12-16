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

import com.eviware.soapui.SoapUI;
import com.eviware.soapui.SoapUIExtensionClassLoader;
import com.eviware.soapui.SoapUIExtensionClassLoader.SoapUIClassLoaderState;
import com.eviware.soapui.config.SoapuiProjectDocumentConfig;
import com.eviware.soapui.impl.WorkspaceImpl;
import com.eviware.soapui.impl.wsdl.WsdlProject;
import com.eviware.soapui.model.project.Project;
import com.eviware.soapui.support.UISupport;

import javax.xml.namespace.QName;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * Adds one or more project files to a workspace. Files that cannot be added do not stop the others, and are reported
 * together at the end.
 */
public class ProjectFilesImporter {
    private static final QName PROJECT_ELEMENT = SoapuiProjectDocumentConfig.type.getDocumentElementName();

    private final WorkspaceImpl workspace;
    private final List<String> problems = new ArrayList<>();

    public ProjectFilesImporter(WorkspaceImpl workspace) {
        this.workspace = workspace;
    }

    /**
     * Imports the files, selects the last added project and shows which files could not be added
     *
     * @return the number of added projects
     */
    public int importAndReport(List<File> files) {
        List<WsdlProject> projects = importFiles(files);
        if (!projects.isEmpty()) {
            UISupport.select(projects.get(projects.size() - 1));
        }
        if (!problems.isEmpty()) {
            UISupport.showErrorMessage((files.size() == 1 ? "The project was not added:\n\n"
                    : "Added " + projects.size() + " of " + files.size() + " projects. Not added:\n\n")
                    + String.join("\n", problems));
        }
        return projects.size();
    }

    List<WsdlProject> importFiles(List<File> files) {
        List<WsdlProject> projects = new ArrayList<>();
        SoapUIClassLoaderState state = SoapUIExtensionClassLoader.ensure();
        try {
            for (File file : files) {
                String problem = findProblem(file);
                if (problem == null) {
                    try {
                        projects.add((WsdlProject) workspace.importProject(file.getAbsolutePath()));
                    } catch (Exception e) {
                        SoapUI.logError(e);
                        problem = String.valueOf(e.getMessage());
                    }
                }
                if (problem != null) {
                    problems.add(file.getName() + ": " + problem);
                }
            }
        } finally {
            state.restore();
        }
        return projects;
    }

    List<String> getProblems() {
        return problems;
    }

    private String findProblem(File file) {
        if (!file.isFile()) {
            return file.isDirectory() ? "is a folder" : "does not exist";
        }
        if (isInWorkspace(file)) {
            return "is already in the workspace";
        }
        return isProjectFile(file) ? null : "is not a SoapUI project";
    }

    private boolean isInWorkspace(File file) {
        for (Project project : workspace.getProjectList()) {
            WsdlProject wsdlProject = (WsdlProject) project;
            if (wsdlProject.getPath() != null && !wsdlProject.isRemote()
                    && canonical(new File(wsdlProject.getPath())).equals(canonical(file))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Checks the root element, as any other XML file would be loaded as an empty project
     */
    static boolean isProjectFile(File file) {
        XMLInputFactory factory = XMLInputFactory.newInstance();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        try (InputStream in = Files.newInputStream(file.toPath())) {
            XMLStreamReader reader = factory.createXMLStreamReader(in);
            while (reader.hasNext()) {
                if (reader.next() == XMLStreamReader.START_ELEMENT) {
                    return PROJECT_ELEMENT.equals(reader.getName());
                }
            }
        } catch (XMLStreamException | IOException e) {
            SoapUI.log.warn("Could not read [" + file + "]: " + e.getMessage());
        }
        return false;
    }

    private static File canonical(File file) {
        try {
            return file.getCanonicalFile();
        } catch (IOException e) {
            return file.getAbsoluteFile();
        }
    }
}
