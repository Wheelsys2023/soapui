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
import com.eviware.soapui.impl.wsdl.WsdlProject;
import com.eviware.soapui.model.project.Project;
import com.eviware.soapui.model.project.SaveStatus;
import com.eviware.soapui.support.SoapUIException;
import com.eviware.soapui.support.UISupport;
import com.eviware.soapui.support.git.GitWorkspaceSupport.CommitChoice;
import com.eviware.soapui.support.git.GitWorkspaceSupport.CommitMode;
import com.eviware.soapui.support.git.GitWorkspaceSupport.GitChange;
import com.eviware.soapui.support.git.GitWorkspaceSupport.GitResult;

import javax.swing.AbstractAction;
import javax.swing.JMenu;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.event.MenuEvent;
import javax.swing.event.MenuListener;
import java.awt.event.ActionEvent;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;

/**
 * The Git menu: pull, commit, push and branch handling for the repository of the current workspace.
 * <p>
 * Operations that change files on disk first save (or discard) the open projects, require the SoapUI files to be
 * committed and reload the workspace afterwards, so that old project content is never saved over the new files.
 */
public class GitMenu extends JMenu {
    private final GitWorkspaceSupport support = GitWorkspaceSupport.getInstance();

    private final JMenuItem header = new JMenuItem();
    private final List<JMenuItem> items = new ArrayList<>();
    private final JMenuItem mergeFromMain;
    private final JMenuItem mergeIntoMain;

    private interface Operation {
        void perform(File repo);
    }

    public GitMenu() {
        super("Git");
        setMnemonic('G');

        header.setEnabled(false);
        add(header);
        addSeparator();
        addItem("Pull", "Gets the latest changes of the current branch from the remote", this::pull);
        addItem("Commit...", "Commits the changed SoapUI files", this::commit);
        addItem("Push", "Sends the local commits of the current branch to the remote", this::push);
        addSeparator();
        addItem("New Branch...", "Creates a branch from the current one and switches to it", this::createBranch);
        addItem("Switch Branch...", "Switches to another branch and reloads the workspace", this::switchBranch);
        addSeparator();
        mergeFromMain = addItem("Merge from main...", "Merges the main branch into the current branch",
                this::mergeFromMain);
        mergeIntoMain = addItem("Merge into main...", "Merges the current branch into the main branch",
                this::mergeIntoMain);

        addMenuListener(new MenuListener() {
            public void menuSelected(MenuEvent e) {
                updateItems();
            }

            public void menuDeselected(MenuEvent e) {
            }

            public void menuCanceled(MenuEvent e) {
            }
        });
    }

    private JMenuItem addItem(String name, String description, final Operation operation) {
        JMenuItem item = add(new AbstractAction(name) {
            public void actionPerformed(ActionEvent e) {
                perform(operation);
            }
        });
        item.setToolTipText(description);
        items.add(item);
        return item;
    }

    private void updateItems() {
        List<File> repos = support.getWorkspaceRepositories(true);
        for (JMenuItem item : items) {
            item.setEnabled(!repos.isEmpty());
        }
        mergeFromMain.setText("Merge from main...");
        mergeIntoMain.setText("Merge into main...");

        if (repos.isEmpty()) {
            header.setText(support.isEnabled() ? "The workspace is not in a git repository" : "Git is not available");
        } else if (repos.size() > 1) {
            header.setText(repos.size() + " git repositories");
        } else {
            File repo = repos.get(0);
            String current = GitBranches.getCurrentBranch(repo);
            String main = GitBranches.getMainBranch(repo);
            header.setText("Branch: " + GitBranches.describeHead(repo));
            header.setToolTipText(repo.getAbsolutePath());
            if (main != null) {
                mergeFromMain.setText("Merge from " + main + "...");
                mergeIntoMain.setText("Merge into " + main + "...");
            }
            boolean canMerge = main != null && current != null && !current.equals(main);
            mergeFromMain.setEnabled(canMerge);
            mergeIntoMain.setEnabled(canMerge);
        }
    }

    private void perform(Operation operation) {
        if (support.isOperationRunning()) {
            return;
        }
        File repo = selectRepository();
        if (repo == null) {
            return;
        }

        support.setOperationRunning(true);
        try {
            operation.perform(repo);
        } catch (RuntimeException e) {
            SoapUI.logError(e);
            UISupport.showErrorMessage(e);
        } finally {
            support.setOperationRunning(false);
            support.refreshBranchLabel();
        }
    }

    private File selectRepository() {
        List<File> repos = support.getWorkspaceRepositories(false);
        if (repos.size() < 2) {
            return repos.isEmpty() ? null : repos.get(0);
        }
        File preselected = repos.get(0);
        Project project = SoapUI.getNavigator().getCurrentProject();
        if (project instanceof WsdlProject && ((WsdlProject) project).getPath() != null) {
            File repo = support.findRepositoryRoot(new File(((WsdlProject) project).getPath()));
            if (repo != null) {
                preselected = repo;
            }
        }
        return (File) JOptionPane.showInputDialog(UISupport.getMainFrame(), "Select the git repository:", "Git",
                JOptionPane.QUESTION_MESSAGE, null, repos.toArray(), preselected);
    }

    // ------------------------------------------------------------------------------------------------
    // operations
    // ------------------------------------------------------------------------------------------------

    private void pull(final File repo) {
        if (!checkNoMergeInProgress(repo)) {
            return;
        }
        if (!GitBranches.hasUpstream(repo)) {
            info("Git Pull", "The branch " + GitBranches.describeHead(repo)
                    + " has not been pushed yet, so there is nothing to pull.");
            return;
        }
        GitResult fetch = fetch(repo);
        if (!fetch.isSuccess()) {
            support.showGitError("Git pull failed in " + repo.getAbsolutePath(), fetch);
            return;
        }
        int behind = GitBranches.countCommits(repo, "HEAD", "@{u}");
        if (behind == 0) {
            info("Git Pull", "The branch " + GitBranches.describeHead(repo) + " is already up to date.");
            return;
        }
        if (!prepareFileChanges(repo, "Git Pull", behind + " new commit(s) will be pulled.")) {
            return;
        }
        if (GitBranches.countCommits(repo, "@{u}", "HEAD") > 0 && !confirm("Git Pull",
                "The branch also has local commits that have not been pushed.\nMerge the remote changes with them?")) {
            return;
        }
        GitResult result = run("Pulling " + repo.getName() + "...", () -> GitBranches.merge(repo, "@{u}"));
        finishFileChanges("Git pull", repo, result);
    }

    private void commit(File repo) {
        int answer = askToSave("Git Commit", "Save all open projects before committing?");
        if (answer == JOptionPane.CANCEL_OPTION || (answer == JOptionPane.YES_OPTION && !save(false))) {
            return;
        }
        List<GitChange> changes = support.getChanges(repo, support.getSoapUIFiles(repo));
        if (changes.isEmpty()) {
            info("Git Commit", "There are no uncommitted changes in the SoapUI files.");
            return;
        }
        support.askCommit(repo, changes, CommitMode.MENU);
    }

    private void push(File repo) {
        int unpushed = GitBranches.getUnpushedCount(repo);
        // a new branch without commits of its own can still be published
        if (unpushed == 0 && GitBranches.hasUpstream(repo)) {
            info("Git Push", "There are no commits to push on " + GitBranches.describeHead(repo) + "."
                    + (support.getChanges(repo, support.getSoapUIFiles(repo)).isEmpty() ? ""
                    : "\nThere are uncommitted changes - commit them first."));
            return;
        }
        if (support.push(repo)) {
            info("Git Push", "Pushed " + GitBranches.describeHead(repo) + " (" + unpushed + " commit(s)).");
        }
    }

    private void createBranch(File repo) {
        String name = JOptionPane.showInputDialog(UISupport.getMainFrame(),
                "Name of the new branch (created from " + GitBranches.describeHead(repo) + "):", "New Git Branch",
                JOptionPane.QUESTION_MESSAGE);
        if (name == null || name.trim().isEmpty()) {
            return;
        }
        name = name.trim();
        if (!GitBranches.isValidBranchName(repo, name)) {
            UISupport.showErrorMessage("[" + name + "] is not a valid branch name.");
            return;
        }
        // the files stay as they are, so the projects do not have to be saved or reloaded
        GitResult result = GitBranches.createBranch(repo, name);
        if (!result.isSuccess()) {
            support.showGitError("Could not create the branch " + name, result);
        }
    }

    private void switchBranch(final File repo) {
        if (!checkNoMergeInProgress(repo)) {
            return;
        }
        GitResult fetch = fetch(repo);
        if (!fetch.isSuccess()) {
            // offline: the branches that are known locally can still be selected
            SoapUI.log.warn("git fetch failed in [" + repo + "]: " + fetch.output.trim());
        }

        final String current = GitBranches.getCurrentBranch(repo);
        List<String> branches = GitBranches.getLocalBranches(repo);
        branches.remove(current);
        branches.addAll(GitBranches.getRemoteOnlyBranches(repo));
        if (branches.isEmpty()) {
            info("Switch Git Branch", "There are no other branches.");
            return;
        }
        final String branch = (String) JOptionPane.showInputDialog(UISupport.getMainFrame(),
                "Current branch: " + GitBranches.describeHead(repo) + "\nSwitch to:", "Switch Git Branch",
                JOptionPane.QUESTION_MESSAGE, null, branches.toArray(), branches.get(0));
        if (branch == null || !prepareFileChanges(repo, "Switch Git Branch", "Switching to " + branch + ".")) {
            return;
        }

        final File workspaceFile = new File(SoapUI.getWorkspace().getPath());
        GitResult result = run("Switching to " + branch + "...", () -> {
            GitResult switched = GitBranches.switchTo(repo, branch);
            if (switched.isSuccess() && current != null && !workspaceFile.exists()) {
                GitResult back = GitBranches.switchTo(repo, current);
                return new GitResult(-1, "The workspace file does not exist in " + branch + "."
                        + (back.isSuccess() ? " Returned to " + current + "." : "\n" + back.output));
            }
            return switched;
        });
        finishFileChanges("Switching the git branch", repo, result);
    }

    private void mergeFromMain(final File repo) {
        final String main = getMainForMerge(repo);
        if (main == null) {
            return;
        }
        String current = GitBranches.getCurrentBranch(repo);
        if (!confirm("Git Merge", "Merge " + main + " into " + current + "?") || !updateMain(repo, main)) {
            return;
        }
        if (GitBranches.countCommits(repo, "HEAD", main) == 0) {
            info("Git Merge", current + " already contains all changes of " + main + ".");
            return;
        }
        if (!prepareFileChanges(repo, "Git Merge", "Merging " + main + " into " + current + ".")) {
            return;
        }
        GitResult result = run("Merging " + main + " into " + current + "...", () -> GitBranches.merge(repo, main));
        if (finishFileChanges("Git merge", repo, result)) {
            info("Git Merge", "Merged " + main + " into " + current + ".\nUse Git > Push to send it to the remote.");
        }
    }

    private void mergeIntoMain(final File repo) {
        final String main = getMainForMerge(repo);
        if (main == null) {
            return;
        }
        String current = GitBranches.getCurrentBranch(repo);
        if (!confirm("Git Merge", "Merge " + current + " into " + main + "?\n" + current
                + " stays selected afterwards.") || !updateMain(repo, main)) {
            return;
        }
        if (!prepareFileChanges(repo, "Git Merge", "Merging " + current + " into " + main + ".")) {
            return;
        }
        if (GitBranches.countCommits(repo, main, "HEAD") == 0) {
            info("Git Merge", main + " already contains all changes of " + current + ".");
            return;
        }
        GitResult result = run("Merging " + current + " into " + main + "...",
                () -> GitBranches.mergeCurrentInto(repo, main));
        if (!finishFileChanges("Git merge", repo, result)) {
            return;
        }
        if (GitBranches.getRemote(repo) == null) {
            info("Git Merge", "Merged " + current + " into " + main + ".");
        } else if (confirm("Git Merge", "Merged " + current + " into " + main + ".\n\nPush " + main + " now?")) {
            GitResult push = run("Pushing " + main + "...", () -> GitBranches.pushBranch(repo, main));
            if (!push.isSuccess()) {
                support.showGitError("Git push failed in " + repo.getAbsolutePath(), push);
            }
        }
    }

    private String getMainForMerge(File repo) {
        if (!checkNoMergeInProgress(repo)) {
            return null;
        }
        String main = GitBranches.getMainBranch(repo);
        String current = GitBranches.getCurrentBranch(repo);
        if (main == null) {
            UISupport.showErrorMessage("The repository has no main or master branch.");
        } else if (current == null) {
            UISupport.showErrorMessage("No branch is selected (detached HEAD). Switch to a branch first.");
        } else if (current.equals(main)) {
            info("Git Merge", "The current branch is already " + main + ".\nSwitch to the branch to merge first.");
        } else {
            return main;
        }
        return null;
    }

    /**
     * Fetches and brings the local main branch up to date, so that an old main is not merged by accident.
     */
    private boolean updateMain(final File repo, final String main) {
        GitResult fetch = fetch(repo);
        if (!fetch.isSuccess() && !confirm("Git Merge", "The latest changes could not be fetched from the remote:\n"
                + fetch.output.trim() + "\n\nContinue with the local version of " + main + "?")) {
            return false;
        }
        GitResult update = GitBranches.updateMainFromRemote(repo, main);
        if (!update.isSuccess()) {
            support.showGitError("Could not update " + main, update);
        }
        return update.isSuccess();
    }

    // ------------------------------------------------------------------------------------------------
    // keeping the open workspace and the files on disk in sync
    // ------------------------------------------------------------------------------------------------

    /**
     * Closes the editors, saves the projects and has the changed SoapUI files committed.
     *
     * @return false if the operation should not continue
     */
    private boolean prepareFileChanges(File repo, String title, String description) {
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

        List<GitChange> changes = support.getChanges(repo, support.getSoapUIFiles(repo));
        if (changes.isEmpty()) {
            return true;
        }
        CommitChoice choice = support.askCommit(repo, changes, CommitMode.BEFORE_OPERATION);
        return choice == CommitChoice.COMMIT || choice == CommitChoice.COMMIT_AND_PUSH;
    }

    private static int askToSave(String title, String question) {
        int answer = JOptionPane.showConfirmDialog(UISupport.getMainFrame(), question, title,
                JOptionPane.YES_NO_CANCEL_OPTION, JOptionPane.QUESTION_MESSAGE);
        return answer == JOptionPane.CLOSED_OPTION ? JOptionPane.CANCEL_OPTION : answer;
    }

    private static boolean save(boolean workspaceOnly) {
        return ((WorkspaceImpl) SoapUI.getWorkspace()).save(workspaceOnly) == SaveStatus.SUCCESS;
    }

    /**
     * Reports errors and reloads the workspace - also after a failure, as files may have been rewritten.
     */
    private boolean finishFileChanges(String operation, File repo, GitResult result) {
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

    private boolean checkNoMergeInProgress(File repo) {
        if (GitBranches.isMergeInProgress(repo)) {
            UISupport.showErrorMessage("A merge is in progress in " + repo.getAbsolutePath()
                    + ".\nFinish or abort it with a git tool first.");
            return false;
        }
        return true;
    }

    private GitResult fetch(final File repo) {
        return run("Fetching " + repo.getName() + "...", () -> GitBranches.fetch(repo));
    }

    private GitResult run(String title, Callable<GitResult> task) {
        return support.runWithProgress(title, task);
    }

    private static boolean confirm(String title, String question) {
        return JOptionPane.showConfirmDialog(UISupport.getMainFrame(), question, title, JOptionPane.YES_NO_OPTION,
                JOptionPane.QUESTION_MESSAGE) == JOptionPane.YES_OPTION;
    }

    private static void info(String title, String message) {
        JOptionPane.showMessageDialog(UISupport.getMainFrame(), message, title, JOptionPane.INFORMATION_MESSAGE);
    }
}
