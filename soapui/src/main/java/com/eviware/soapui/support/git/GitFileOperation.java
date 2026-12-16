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

package com.eviware.soapui.support.git;

import com.eviware.soapui.SoapUI;
import com.eviware.soapui.impl.WorkspaceImpl;
import com.eviware.soapui.model.project.SaveStatus;
import com.eviware.soapui.support.SoapUIException;
import com.eviware.soapui.support.UISupport;
import com.eviware.soapui.support.git.GitWorkspaceSupport.CommitChoice;
import com.eviware.soapui.support.git.GitWorkspaceSupport.CommitMode;
import com.eviware.soapui.support.git.GitWorkspaceSupport.GitChange;
import com.eviware.soapui.support.git.GitWorkspaceSupport.GitResult;

import javax.swing.JOptionPane;
import java.io.File;
import java.util.List;

/**
 * The steps before and after a git command that changes project files on disk: the open projects are saved (or
 * discarded) and committed before it, and the workspace is reloaded after it, so that old project content is never
 * saved over the new files.
 */
class GitFileOperation {
    private final GitWorkspaceSupport support;
    private final File repo;

    GitFileOperation(GitWorkspaceSupport support, File repo) {
        this.support = support;
        this.repo = repo;
    }

    /**
     * Closes the editors, saves the projects and has the changed SoapUI files committed.
     *
     * @return false if the operation should not continue
     */
    boolean prepare(String title, String description) {
        if (SoapUI.getTestMonitor().hasRunningTests()) {
            UISupport.showErrorMessage("This is not possible while tests are running.");
            return false;
        }
        int answer = askToSave(title, description + " The workspace will be reloaded.\n\n"
                + "Save all open projects first? Unsaved project changes are lost if you select No.");
        if (answer == JOptionPane.CANCEL_OPTION || !SoapUI.getDesktop().closeAll()) {
            return false;
        }
        // as when switching workspaces, the workspace itself (its list of projects) is always saved
        if (!save(answer == JOptionPane.NO_OPTION)) {
            return false;
        }

        List<File> files = support.getSoapUIFiles(repo);
        List<GitChange> changes = support.getChanges(repo, files);
        if (!changes.isEmpty()) {
            CommitChoice choice = support.askCommit(repo, changes, CommitMode.BEFORE_OPERATION);
            if (choice != CommitChoice.COMMIT && choice != CommitChoice.COMMIT_AND_PUSH) {
                return false;
            }
        }
        support.restoreFilesWithoutRealChanges(repo, files);
        return true;
    }

    /**
     * Reports errors and reloads the workspace - also after a failure, as files may have been rewritten.
     */
    boolean finish(String operation, GitResult result) {
        if (result.isSuccess()) {
            SoapUI.log.info(operation + " in [" + repo + "]: " + result.output.trim());
        } else {
            support.showGitError(operation + " failed in " + repo.getAbsolutePath(), result);
        }

        WorkspaceImpl workspace = (WorkspaceImpl) SoapUI.getWorkspace();
        File file = new File(workspace.getPath());
        if (file.exists()) {
            try {
                workspace.switchWorkspace(file);
                UISupport.select(workspace);
            } catch (SoapUIException e) {
                UISupport.showErrorMessage(e);
                return false;
            }
        }
        return result.isSuccess();
    }

    static int askToSave(String title, String question) {
        int answer = JOptionPane.showConfirmDialog(UISupport.getMainFrame(), question, title,
                JOptionPane.YES_NO_CANCEL_OPTION, JOptionPane.QUESTION_MESSAGE);
        return answer == JOptionPane.CLOSED_OPTION ? JOptionPane.CANCEL_OPTION : answer;
    }

    static boolean save(boolean workspaceOnly) {
        return ((WorkspaceImpl) SoapUI.getWorkspace()).save(workspaceOnly) == SaveStatus.SUCCESS;
    }
}
