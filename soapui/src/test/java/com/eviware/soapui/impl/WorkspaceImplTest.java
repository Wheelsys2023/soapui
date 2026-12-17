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

package com.eviware.soapui.impl;

import com.eviware.soapui.impl.wsdl.WsdlProject;
import com.eviware.soapui.support.SoapUIException;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.hamcrest.core.Is.is;
import static org.junit.Assert.assertThat;

public class WorkspaceImplTest {
    private static final String OUTPUT_FOLDER_PATH = WorkspaceImpl.class.getResource("/").getPath();
    private static final String TEST_WORKSPACE_FILE_PATH = OUTPUT_FOLDER_PATH + "test-workspace.xml";
    private static final String TEST_PROJECT_FILE_PATH = OUTPUT_FOLDER_PATH + "test-project.xml";
    @Rule
    public TemporaryFolder folder = new TemporaryFolder();
    private File workspaceFile;
    private File projectFile;
    private WorkspaceImpl workspace;

    @Before
    public void setUp() throws Exception {
        workspaceFile = new File(TEST_WORKSPACE_FILE_PATH);
        workspace = new WorkspaceImpl(workspaceFile.getAbsolutePath(), null);

        projectFile = new File(TEST_PROJECT_FILE_PATH);
        WsdlProject project = workspace.createProject("Test Project", null);
        project.saveAs(projectFile.getAbsolutePath());

        workspace.save(false);
    }

    @After
    public void tearDown() {
        if (workspaceFile.exists()) {
            workspaceFile.delete();
        }
        if (projectFile.exists()) {
            projectFile.delete();
        }
    }

    @Test
    public void testProjectRoot() throws Exception {
        workspace.setProjectRoot("${workspaceDir}");
        workspace.save(false);
        workspace.switchWorkspace(workspaceFile);

        assertThat(workspace.getProjectRoot(), is("${workspaceDir}"));
        assertThat(workspace.getProjectCount(), is(1));
        assertThat(workspace.getProjectAt(0).getName(), is("Test Project"));
    }

    @Test
    public void workspaceFolderCanBeMoved() throws Exception {
        File original = folder.newFolder("original", "projects").getParentFile();
        WorkspaceImpl first = new WorkspaceImpl(new File(original, "ws.xml").getPath(), null);
        first.createProject("Inside", null).saveAs(new File(original, "projects/inside.xml").getPath());
        File outside = new File(folder.getRoot(), "outside.xml");
        first.createProject("Outside", null).saveAs(outside.getPath());
        first.save(false);

        String content = new String(Files.readAllBytes(new File(original, "ws.xml").toPath()), StandardCharsets.UTF_8);
        assertThat(content.contains(">./projects/inside.xml<"), is(true));
        assertThat(content.contains(">" + outside.getPath().replace('\\', '/') + "<"), is(true));

        File moved = new File(folder.getRoot(), "moved");
        assertThat(original.renameTo(moved), is(true));
        WorkspaceImpl second = new WorkspaceImpl(new File(moved, "ws.xml").getPath(), null);
        assertThat(second.getProjectCount(), is(2));
        assertThat(path(second, 0), is(new File(moved, "projects/inside.xml")));
        assertThat(path(second, 1), is(outside));
    }

    @Test
    public void loadsRelativePathsFromWorkspaceFolder() throws Exception {
        File workspaceFolder = folder.newFolder("a", "b").getAbsoluteFile();
        String[] stored = {".\\x.xml", "./x.xml", "x.xml", "sub\\x.xml", "../x.xml", "${workspaceDir}/x.xml"};
        String[] expected = {"x.xml", "x.xml", "x.xml", "sub/x.xml", "../x.xml", "x.xml"};
        StringBuilder xml = new StringBuilder("<con:soapui-workspace name=\"W\" xmlns:con=\"http://eviware.com/soapui/config\">");
        for (String path : stored) {
            xml.append("<con:project status=\"CLOSED\" name=\"P\">").append(path).append("</con:project>");
        }
        File file = new File(workspaceFolder, "ws.xml");
        Files.write(file.toPath(), xml.append("</con:soapui-workspace>").toString().getBytes(StandardCharsets.UTF_8));

        WorkspaceImpl loaded = new WorkspaceImpl(file.getPath(), null);
        for (int i = 0; i < expected.length; i++) {
            assertThat(path(loaded, i).getCanonicalFile(), is(new File(workspaceFolder, expected[i]).getCanonicalFile()));
        }
    }

    private static File path(WorkspaceImpl workspace, int index) {
        return new File(((WsdlProject) workspace.getProjectAt(index)).getPath());
    }

    @Test
    public void doesNotRemoveExternallyModifiedProjects() throws SoapUIException {
        projectFile.setLastModified(System.currentTimeMillis());
        workspace.save(false, true);

        workspace.switchWorkspace(workspaceFile);

        assertThat(workspace.getProjectCount(), is(1));
    }
}
