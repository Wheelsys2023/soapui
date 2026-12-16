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

import com.eviware.soapui.impl.WorkspaceImpl;
import com.eviware.soapui.impl.wsdl.WsdlProject;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ProjectFilesImporterTest {
    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private File workspaceFile;
    private WorkspaceImpl workspace;
    private ProjectFilesImporter importer;

    @Before
    public void setUp() throws Exception {
        workspaceFile = new File(folder.getRoot(), "workspace.xml");
        workspace = new WorkspaceImpl(workspaceFile.getAbsolutePath(), null);
        importer = new ProjectFilesImporter(workspace);
    }

    @Test
    public void importsSeveralProjects() throws Exception {
        assertEquals(2, importer.importFiles(Arrays.asList(project("One"), project("Two"))).size());
        assertTrue(importer.getProblems().isEmpty());

        WorkspaceImpl reloaded = new WorkspaceImpl(workspaceFile.getAbsolutePath(), null);
        assertEquals(2, reloaded.getProjectCount());
        assertEquals("One", reloaded.getProjectAt(0).getName());
        assertEquals("Two", reloaded.getProjectAt(1).getName());
    }

    @Test
    public void skipsFilesThatCannotBeAdded() throws Exception {
        File one = project("One");
        File same = new File(one.getParentFile(), "." + File.separator + one.getName());
        File other = file("other.xml", "<other/>");
        File text = file("notes.txt", "not xml");
        File missing = new File(folder.getRoot(), "missing.xml");

        assertEquals(2, importer.importFiles(
                Arrays.asList(one, same, other, text, folder.newFolder("dir"), missing, project("Two"))).size());
        assertEquals(Arrays.asList("One.xml: is already in the workspace", "other.xml: is not a SoapUI project",
                "notes.txt: is not a SoapUI project", "dir: is a folder", "missing.xml: does not exist"),
                importer.getProblems());
        assertEquals(2, workspace.getProjectCount());
    }

    @Test
    public void doesNotAddWorkspaceFileAsProject() throws Exception {
        workspace.save(true);
        assertFalse(ProjectFilesImporter.isProjectFile(workspaceFile));
        assertTrue(importer.importFiles(Collections.singletonList(workspaceFile)).isEmpty());
    }

    private File project(String name) throws IOException {
        File file = new File(folder.getRoot(), name + ".xml");
        WsdlProject project = new WsdlProject((String) null, (WorkspaceImpl) null);
        project.setName(name);
        project.saveAs(file.getAbsolutePath());
        return file;
    }

    private File file(String name, String content) throws IOException {
        File file = folder.newFile(name);
        Files.write(file.toPath(), content.getBytes(StandardCharsets.UTF_8));
        return file;
    }
}
