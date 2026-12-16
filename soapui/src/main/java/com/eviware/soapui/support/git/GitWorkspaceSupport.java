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
import com.eviware.soapui.impl.wsdl.WsdlProject;
import com.eviware.soapui.model.project.Project;
import com.eviware.soapui.model.workspace.Workspace;
import com.eviware.soapui.support.UISupport;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JCheckBox;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Git integration for workspaces and projects that live inside git repositories:
 * <ul>
 * <li>offers a pull when a workspace is loaded and the remote has new commits</li>
 * <li>offers commit / commit &amp; push after saving, if the content of the files has changed</li>
 * <li>offers commit / commit &amp; push (or push) on exit when changes are still pending</li>
 * <li>provides the current branch for the workspace node in the navigator</li>
 * </ul>
 * The operations of the Git menu are in {@link GitMenu}.
 * Uses the git command line so that the user's normal credential helpers work for pull/push.
 * Can be disabled with the system property <code>soapui.git.disabled=true</code>.
 */
public class GitWorkspaceSupport {
    public static final String DISABLED_PROPERTY = "soapui.git.disabled";

    private static final Logger log = LogManager.getLogger(GitWorkspaceSupport.class);
    static final long GIT_TIMEOUT_SECONDS = 300;
    private static final long AUTOMATIC_FETCH_TIMEOUT_SECONDS = 60;
    private static final int MAX_LISTED_FILES = 20;
    private static final GitWorkspaceSupport instance = new GitWorkspaceSupport();

    private Boolean gitAvailable;
    private final Map<String, File> repoRootCache = Collections.synchronizedMap(new HashMap<String, File>());
    private final Set<File> pendingSavedRepos = new LinkedHashSet<>();
    private final Set<File> snoozedRepos = new HashSet<>();
    private Timer afterSaveTimer;
    private boolean prompting;
    private boolean exiting;
    private boolean operationRunning;
    private String branchLabel;
    private boolean branchRefreshRunning;
    private boolean branchRefreshRequested;

    public static GitWorkspaceSupport getInstance() {
        return instance;
    }

    private static final String COMMIT = "Commit";
    private static final String COMMIT_AND_PUSH = "Commit & Push";
    private static final String NOT_NOW = "Not now";
    private static final String CANCEL = "Cancel";

    enum CommitChoice {
        COMMIT, COMMIT_AND_PUSH, SKIP, CANCEL, FAILED
    }

    enum CommitMode {
        AFTER_SAVE("Git Commit", "SoapUI changes saved in ", NOT_NOW),
        MENU("Git Commit", "Uncommitted SoapUI changes in ", CANCEL),
        BEFORE_OPERATION("Git - uncommitted changes", "These changes have to be committed first in ", CANCEL),
        EXIT("Git - uncommitted changes", "There are uncommitted SoapUI changes in ", "Exit without committing", CANCEL);

        final String title;
        final String message;
        private final List<String> otherOptions;

        CommitMode(String title, String message, String... otherOptions) {
            this.title = title;
            this.message = message;
            this.otherOptions = Arrays.asList(otherOptions);
        }

        List<String> getOptions(boolean canPush) {
            List<String> options = new ArrayList<>();
            options.add(COMMIT);
            if (canPush) {
                options.add(COMMIT_AND_PUSH);
            }
            options.addAll(otherOptions);
            return options;
        }
    }

    // ------------------------------------------------------------------------------------------------
    // public hooks
    // ------------------------------------------------------------------------------------------------

    public boolean isEnabled() {
        if (Boolean.getBoolean(DISABLED_PROPERTY) || !SoapUI.isStandalone() || SoapUI.isCommandLine()
                || GraphicsEnvironment.isHeadless()) {
            return false;
        }
        if (gitAvailable == null) {
            GitResult result = git(new File(System.getProperty("user.home")), "--version");
            gitAvailable = result.isSuccess();
            if (gitAvailable) {
                log.info("Git integration enabled (" + result.output.trim() + ")");
            } else {
                log.info("Git integration disabled - git executable not found");
            }
        }
        return gitAvailable;
    }

    /**
     * Called while a workspace is loaded, before its projects are loaded. If the workspace file or any of the
     * project files are inside git repositories with new commits on the remote, asks the user whether to pull first.
     *
     * @param files the workspace file and the project files
     * @return true if at least one repository was pulled successfully (the files should be re-read)
     */
    public boolean offerPullOnLoad(List<File> files) {
        // the Git menu reloads the workspace after changing the files itself
        if (operationRunning) {
            return false;
        }
        // the workspace has no projects yet, so it must not be auto-saved while the question is open
        operationRunning = true;
        try {
            if (!isEnabled()) {
                return false;
            }

            Map<File, List<File>> repos = groupByRepository(files);
            log.debug("Workspace files in git repositories: " + repos.keySet());
            if (repos.isEmpty()) {
                return false;
            }

            fetchForQuestion(new ArrayList<>(repos.keySet()));

            List<File> outdated = new ArrayList<>();
            StringBuilder message = new StringBuilder("There are new changes on the remote:\n\n");
            for (File repo : repos.keySet()) {
                int behind = GitBranches.getBehindCount(repo);
                if (behind == 0 || GitBranches.isMergeInProgress(repo)) {
                    continue;
                }
                outdated.add(repo);
                int ahead = GitBranches.getUnpushedCount(repo);
                message.append("   ").append(repo.getAbsolutePath()).append("   [")
                        .append(GitBranches.describeHead(repo)).append("]: ").append(commits(behind));
                if (ahead > 0) {
                    message.append(", to be merged with ").append(commits(ahead)).append(" not pushed yet");
                }
                message.append("\n");
            }
            if (outdated.isEmpty()) {
                log.info("No new commits to pull in " + repos.keySet());
                return false;
            }
            message.append("\nPull them before loading the workspace?");

            // JOptionPane directly - UISupport dialogs may still be console dialogs while the workspace loads
            if (JOptionPane.showConfirmDialog(UISupport.getMainFrame(), message.toString(), "Git Pull",
                    JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE) != JOptionPane.YES_OPTION) {
                log.info("git pull skipped by user");
                return false;
            }

            boolean pulled = false;
            for (final File repo : outdated) {
                restoreFilesWithoutRealChanges(repo, repos.get(repo));
                GitResult result = mergeUpstream(repo);
                if (result.isSuccess()) {
                    log.info("git pull in [" + repo + "]: " + result.output.trim());
                    pulled = true;
                } else {
                    showGitError("Git pull failed in " + repo.getAbsolutePath(), result);
                }
            }
            return pulled;
        } catch (RuntimeException e) {
            SoapUI.logError(e);
            return false;
        } finally {
            operationRunning = false;
        }
    }

    /**
     * Called after a workspace or project file has been saved. Saves are collected for a moment so that
     * "Save All" results in a single question per repository.
     */
    public void fileSaved(final File file) {
        if (file == null || operationRunning || !isEnabled()) {
            return;
        }

        SwingUtilities.invokeLater(new Runnable() {
            public void run() {
                if (exiting) {
                    return;
                }
                File repo = findRepositoryRoot(file);
                refreshBranchLabel();
                if (repo == null || snoozedRepos.contains(repo)) {
                    return;
                }
                pendingSavedRepos.add(repo);
                getAfterSaveTimer().restart();
            }
        });
    }

    /**
     * Called when SoapUI exits, after the workspace has been saved.
     *
     * @return false if the user cancelled the exit
     */
    public boolean onExit() {
        exiting = true;
        if (afterSaveTimer != null) {
            afterSaveTimer.stop();
        }
        pendingSavedRepos.clear();

        try {
            if (!isEnabled()) {
                return true;
            }

            Map<File, List<File>> repos = groupByRepository(getSoapUIFiles());
            for (Map.Entry<File, List<File>> entry : repos.entrySet()) {
                File repo = entry.getKey();
                List<GitChange> changes = getChanges(repo, entry.getValue());
                if (changes.isEmpty() && GitBranches.getUnpushedCount(repo) == 0) {
                    continue;
                }
                fetchForQuestion(Collections.singletonList(repo));

                if (!changes.isEmpty()) {
                    CommitChoice choice = askCommit(repo, changes, CommitMode.EXIT);
                    if (choice == CommitChoice.CANCEL) {
                        exiting = false;
                        return false;
                    }
                    if (choice != CommitChoice.SKIP) {
                        continue;
                    }
                }

                int ahead = GitBranches.getUnpushedCount(repo);
                if (ahead > 0) {
                    String[] options = {"Push", "Exit without pushing", "Cancel"};
                    int result = JOptionPane.showOptionDialog(UISupport.getMainFrame(),
                            commits(ahead) + " not pushed yet in\n"
                                    + repo.getAbsolutePath() + "   [" + GitBranches.describeHead(repo) + "]\n\nPush now?",
                            "Git Push", JOptionPane.DEFAULT_OPTION, JOptionPane.QUESTION_MESSAGE, null, options,
                            options[0]);
                    if (result == 2 || result == JOptionPane.CLOSED_OPTION) {
                        exiting = false;
                        return false;
                    }
                    if (result == 0) {
                        push(repo);
                    }
                }
            }
        } catch (RuntimeException e) {
            SoapUI.logError(e);
        }
        return true;
    }

    // ------------------------------------------------------------------------------------------------
    // after save
    // ------------------------------------------------------------------------------------------------

    private Timer getAfterSaveTimer() {
        if (afterSaveTimer == null) {
            afterSaveTimer = new Timer(600, new ActionListener() {
                public void actionPerformed(ActionEvent e) {
                    promptAfterSave();
                }
            });
            afterSaveTimer.setRepeats(false);
        }
        return afterSaveTimer;
    }

    private void promptAfterSave() {
        if (operationRunning) {
            getAfterSaveTimer().restart();
            return;
        }
        if (prompting || exiting || pendingSavedRepos.isEmpty()) {
            return;
        }

        prompting = true;
        final List<File> repos = new ArrayList<>();
        try {
            Map<File, List<File>> filesByRepo = groupByRepository(getSoapUIFiles());
            for (File repo : pendingSavedRepos) {
                List<File> files = filesByRepo.get(repo);
                if (files != null && !snoozedRepos.contains(repo) && !getChanges(repo, files).isEmpty()) {
                    repos.add(repo);
                }
            }
        } catch (RuntimeException e) {
            SoapUI.logError(e);
        }
        pendingSavedRepos.clear();
        if (repos.isEmpty()) {
            prompting = false;
            return;
        }

        // the user can go on working while the remote is checked
        Thread worker = new Thread(new Runnable() {
            public void run() {
                for (File repo : repos) {
                    fetchQuietly(repo);
                }
                SwingUtilities.invokeLater(new Runnable() {
                    public void run() {
                        askCommitAfterSave(repos);
                    }
                });
            }
        }, "SoapUI git fetch");
        worker.setDaemon(true);
        worker.start();
    }

    private void askCommitAfterSave(List<File> repos) {
        try {
            if (exiting) {
                return;
            }
            if (operationRunning) {
                pendingSavedRepos.addAll(repos);
                return;
            }
            // files that were saved during the check are included in the question
            pendingSavedRepos.removeAll(repos);
            for (File repo : repos) {
                List<GitChange> changes = getChanges(repo, getSoapUIFiles(repo));
                if (!changes.isEmpty()) {
                    askCommit(repo, changes, CommitMode.AFTER_SAVE);
                }
            }
        } catch (RuntimeException e) {
            SoapUI.logError(e);
        } finally {
            prompting = false;
            if (!exiting && !pendingSavedRepos.isEmpty()) {
                getAfterSaveTimer().restart();
            }
        }
    }

    // ------------------------------------------------------------------------------------------------
    // commit / push
    // ------------------------------------------------------------------------------------------------

    /**
     * The remote should have been fetched, as the question also tells whether it has new commits
     */
    CommitChoice askCommit(File repo, List<GitChange> changes, CommitMode mode) {
        int behind = GitBranches.getBehindCount(repo);
        // a push would be rejected before the operation (e.g. a pull) has brought in the new commits
        boolean canPush = GitBranches.getRemote(repo) != null && (mode != CommitMode.BEFORE_OPERATION || behind == 0);

        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));

        addLeft(panel, new JLabel(mode.message + repo.getAbsolutePath() + "   [" + GitBranches.describeHead(repo) + "]"));
        panel.add(Box.createVerticalStrut(8));

        StringBuilder listing = new StringBuilder();
        for (int i = 0; i < changes.size() && i < MAX_LISTED_FILES; i++) {
            listing.append(changes.get(i)).append('\n');
        }
        if (changes.size() > MAX_LISTED_FILES) {
            listing.append("... and ").append(changes.size() - MAX_LISTED_FILES).append(" more\n");
        }
        JTextArea changesArea = new JTextArea(listing.toString().trim());
        changesArea.setEditable(false);
        changesArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, changesArea.getFont().getSize()));
        JScrollPane scrollPane = new JScrollPane(changesArea);
        scrollPane.setPreferredSize(new Dimension(560, Math.min(160, 22 + 18 * Math.min(changes.size(), 8))));
        addLeft(panel, scrollPane);
        panel.add(Box.createVerticalStrut(8));

        addLeft(panel, new JLabel("Commit message:"));
        JTextField messageField = new JTextField(createDefaultCommitMessage(changes));
        addLeft(panel, messageField);

        if (behind > 0 && canPush) {
            panel.add(Box.createVerticalStrut(8));
            addLeft(panel, new JLabel("The remote has " + commits(behind) + " that you do not have. "
                    + COMMIT_AND_PUSH + " merges them first."));
        }

        JCheckBox dontAskAgain = null;
        if (mode == CommitMode.AFTER_SAVE) {
            panel.add(Box.createVerticalStrut(8));
            dontAskAgain = new JCheckBox("Don't ask again after saving in this session (you will still be asked on exit)");
            addLeft(panel, dontAskAgain);
        }

        List<String> options = mode.getOptions(canPush);
        int result = JOptionPane.showOptionDialog(UISupport.getMainFrame(), panel, mode.title,
                JOptionPane.DEFAULT_OPTION, JOptionPane.QUESTION_MESSAGE, null, options.toArray(),
                canPush ? COMMIT_AND_PUSH : COMMIT);
        String option = result == JOptionPane.CLOSED_OPTION ? CANCEL : options.get(result);

        if (dontAskAgain != null && dontAskAgain.isSelected()) {
            snoozedRepos.add(repo);
        }

        CommitChoice choice;
        if (option.equals(COMMIT)) {
            choice = CommitChoice.COMMIT;
        } else if (option.equals(COMMIT_AND_PUSH)) {
            choice = CommitChoice.COMMIT_AND_PUSH;
        } else if (option.equals(CANCEL)) {
            return CommitChoice.CANCEL;
        } else {
            return CommitChoice.SKIP;
        }

        String message = messageField.getText().trim();
        if (message.isEmpty()) {
            message = createDefaultCommitMessage(changes);
        }

        if (!commit(repo, changes, message)) {
            return CommitChoice.FAILED;
        }
        if (choice == CommitChoice.COMMIT_AND_PUSH) {
            push(repo);
        }
        return choice;
    }

    private static void addLeft(JPanel panel, Component component) {
        if (component instanceof javax.swing.JComponent) {
            ((javax.swing.JComponent) component).setAlignmentX(Component.LEFT_ALIGNMENT);
        }
        panel.add(component);
    }

    private boolean commit(final File repo, final List<GitChange> changes, final String message) {
        GitResult result = runWithProgress("Committing...", new Callable<GitResult>() {
            public GitResult call() {
                // only the changed SoapUI files are committed - anything else in the repository is left alone
                List<String> addArgs = new ArrayList<>(Arrays.asList("add", "-A", "--"));
                List<String> commitArgs = new ArrayList<>(Arrays.asList("commit", "-m", message, "--"));
                for (GitChange change : changes) {
                    for (String path : change.getPaths()) {
                        addArgs.add(path);
                        commitArgs.add(path);
                    }
                }
                GitResult add = git(repo, addArgs.toArray(new String[0]));
                if (!add.isSuccess()) {
                    return add;
                }
                return git(repo, commitArgs.toArray(new String[0]));
            }
        });

        if (result.isSuccess()) {
            log.info("git commit in [" + repo + "]: " + result.output.trim());
            return true;
        }
        showGitError("Git commit failed in " + repo.getAbsolutePath(), result);
        return false;
    }

    /**
     * Pushes the current branch. If the remote has new commits, they are merged first.
     */
    boolean push(final File repo) {
        GitResult fetch = runWithProgress("Checking the remote...", new Callable<GitResult>() {
            public GitResult call() {
                return GitBranches.fetch(repo);
            }
        });
        if (!fetch.isSuccess()) {
            showGitError("Git push failed in " + repo.getAbsolutePath(), fetch);
            return false;
        }
        int behind = GitBranches.getBehindCount(repo);
        if (behind > 0 && !mergeBeforePush(repo, behind)) {
            return false;
        }

        GitResult result = runWithProgress("Pushing " + repo.getName() + "...", new Callable<GitResult>() {
            public GitResult call() {
                return GitBranches.push(repo);
            }
        });

        if (result.isSuccess()) {
            log.info("git push in [" + repo + "]: " + result.output.trim());
            return true;
        }
        showGitError("Git push failed in " + repo.getAbsolutePath(), result);
        return false;
    }

    private boolean mergeBeforePush(File repo, int behind) {
        if (GitBranches.isMergeInProgress(repo)) {
            UISupport.showErrorMessage("A merge is in progress in " + repo.getAbsolutePath()
                    + ".\nFinish or abort it with a git tool first.");
            return false;
        }

        String description = "The remote has " + commits(behind) + ", to be merged before pushing.";
        if (exiting) {
            // nothing to reload any more
            if (JOptionPane.showConfirmDialog(UISupport.getMainFrame(), description + "\n\nMerge and push?", "Git Push",
                    JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE) != JOptionPane.YES_OPTION) {
                return false;
            }
            restoreFilesWithoutRealChanges(repo, getSoapUIFiles(repo));
            GitResult merge = mergeUpstream(repo);
            if (!merge.isSuccess()) {
                showGitError("Git merge failed in " + repo.getAbsolutePath(), merge);
            }
            return merge.isSuccess();
        }

        boolean wasRunning = operationRunning;
        operationRunning = true;
        try {
            GitFileOperation operation = new GitFileOperation(this, repo);
            return operation.prepare("Git Push", description) && operation.finish("Git merge", mergeUpstream(repo));
        } finally {
            operationRunning = wasRunning;
        }
    }

    GitResult mergeUpstream(final File repo) {
        return runWithProgress("Pulling " + repo.getName() + "...", new Callable<GitResult>() {
            public GitResult call() {
                return GitBranches.merge(repo, "@{u}");
            }
        });
    }

    /**
     * Fetches before a question, so that it is based on the latest state of the remote. If that is not possible
     * (e.g. offline), the last known state is used.
     */
    void fetchForQuestion(final List<File> repos) {
        runWithProgress("Checking the remote...", new Callable<Void>() {
            public Void call() {
                for (File repo : repos) {
                    fetchQuietly(repo);
                }
                return null;
            }
        });
    }

    private static void fetchQuietly(File repo) {
        GitResult result = GitBranches.fetch(repo, AUTOMATIC_FETCH_TIMEOUT_SECONDS);
        if (!result.isSuccess()) {
            log.warn("git fetch failed in [" + repo + "]: " + result.output.trim());
        }
    }

    static String commits(int count) {
        return count + (count == 1 ? " commit" : " commits");
    }

    private static String createDefaultCommitMessage(List<GitChange> changes) {
        List<String> names = new ArrayList<>();
        for (GitChange change : changes) {
            String path = change.path;
            String name = path.substring(Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\')) + 1);
            name = name.replace("-soapui-project.xml", "").replace(".xml", "");
            if (!names.contains(name)) {
                names.add(name);
            }
        }

        StringBuilder message = new StringBuilder("SoapUI: update ");
        for (int i = 0; i < names.size() && i < 5; i++) {
            if (i > 0) {
                message.append(", ");
            }
            message.append(names.get(i));
        }
        if (names.size() > 5) {
            message.append(" and ").append(names.size() - 5).append(" more");
        }
        return message.toString();
    }

    // ------------------------------------------------------------------------------------------------
    // Git menu and branch label
    // ------------------------------------------------------------------------------------------------

    /**
     * @return true while the Git menu changes files; projects must not be saved by timers in the meantime
     */
    public boolean isOperationRunning() {
        return operationRunning;
    }

    void setOperationRunning(boolean operationRunning) {
        this.operationRunning = operationRunning;
    }

    /**
     * @param recheck also look again for repositories in folders that were not in a repository before
     */
    List<File> getWorkspaceRepositories(boolean recheck) {
        if (!isEnabled()) {
            return new ArrayList<>();
        }
        if (recheck) {
            repoRootCache.values().removeAll(Collections.singleton(null));
        }
        return new ArrayList<>(groupByRepository(getSoapUIFiles()).keySet());
    }

    List<File> getSoapUIFiles(File repo) {
        List<File> files = groupByRepository(getSoapUIFiles()).get(repo);
        return files == null ? new ArrayList<File>() : files;
    }

    /**
     * @return the current branch to show after the workspace name, or null if the workspace is not in a repository
     */
    public String getBranchLabel() {
        return branchLabel;
    }

    /**
     * Reads the current branch in the background and updates the workspace node in the navigator if it has changed.
     * Has to be called on the event dispatch thread.
     */
    public void refreshBranchLabel() {
        if (!isEnabled()) {
            return;
        }
        if (branchRefreshRunning) {
            branchRefreshRequested = true;
            return;
        }
        branchRefreshRunning = true;
        final List<File> files = getSoapUIFiles();
        Thread worker = new Thread(new Runnable() {
            public void run() {
                String label = branchLabel;
                try {
                    label = createBranchLabel(new ArrayList<>(groupByRepository(files).keySet()));
                } catch (RuntimeException e) {
                    log.warn("Failed to read the current git branch", e);
                }
                final String newLabel = label;
                SwingUtilities.invokeLater(new Runnable() {
                    public void run() {
                        branchRefreshRunning = false;
                        setBranchLabel(newLabel);
                        if (branchRefreshRequested) {
                            branchRefreshRequested = false;
                            refreshBranchLabel();
                        }
                    }
                });
            }
        }, "SoapUI git branch");
        worker.setDaemon(true);
        worker.start();
    }

    private void setBranchLabel(String label) {
        if (label == null ? branchLabel != null : !label.equals(branchLabel)) {
            branchLabel = label;
            if (SoapUI.getNavigator() != null) {
                SoapUI.getNavigator().updateWorkspaceNode();
            }
        }
    }

    /**
     * @return "main", or "repo1: main, repo2: test" if the repositories are on different branches
     */
    static String createBranchLabel(List<File> repos) {
        Set<String> branches = new LinkedHashSet<>();
        List<String> labels = new ArrayList<>();
        for (File repo : repos) {
            String branch = GitBranches.describeHead(repo);
            branches.add(branch);
            labels.add(repo.getName() + ": " + branch);
        }
        if (branches.isEmpty()) {
            return null;
        }
        return branches.size() == 1 ? branches.iterator().next() : String.join(", ", labels);
    }

    // ------------------------------------------------------------------------------------------------
    // git queries
    // ------------------------------------------------------------------------------------------------

    /**
     * @return the workspace file and the files of all projects of the current workspace
     */
    private List<File> getSoapUIFiles() {
        List<File> files = new ArrayList<>();
        Workspace workspace = SoapUI.getWorkspace();
        if (workspace == null) {
            return files;
        }
        if (workspace.getPath() != null) {
            files.add(new File(workspace.getPath()));
        }
        for (Project project : workspace.getProjectList()) {
            if (project instanceof WsdlProject) {
                WsdlProject wsdlProject = (WsdlProject) project;
                if (wsdlProject.getPath() != null && !wsdlProject.isRemote()) {
                    files.add(new File(wsdlProject.getPath()));
                }
            }
        }
        return files;
    }

    private Map<File, List<File>> groupByRepository(List<File> files) {
        Map<File, List<File>> repos = new LinkedHashMap<>();
        for (File file : files) {
            if (file == null) {
                continue;
            }
            File repo = findRepositoryRoot(file);
            if (repo != null) {
                List<File> repoFiles = repos.get(repo);
                if (repoFiles == null) {
                    repoFiles = new ArrayList<>();
                    repos.put(repo, repoFiles);
                }
                repoFiles.add(canonical(file));
            }
        }
        return repos;
    }

    /**
     * @return the root folder of the git working tree containing the file, or null
     */
    File findRepositoryRoot(File file) {
        File dir = file.isDirectory() ? file : file.getAbsoluteFile().getParentFile();
        while (dir != null && !dir.exists()) {
            dir = dir.getParentFile();
        }
        if (dir == null) {
            return null;
        }

        String key = dir.getAbsolutePath();
        if (repoRootCache.containsKey(key)) {
            return repoRootCache.get(key);
        }

        File root = null;
        GitResult result = git(dir, "rev-parse", "--show-toplevel");
        if (result.isSuccess() && !result.output.trim().isEmpty()) {
            try {
                root = new File(result.output.trim()).getCanonicalFile();
            } catch (IOException e) {
                root = new File(result.output.trim()).getAbsoluteFile();
            }
        }
        repoRootCache.put(key, root);
        return root;
    }

    /**
     * @return the uncommitted changes of the given SoapUI files (composite projects are folders), without files whose
     * content is the same as in the last commit
     */
    List<GitChange> getChanges(File repo, List<File> files) {
        List<GitChange> changes = getStatus(repo, files);
        changes.removeIf(change -> hasNoRealChange(repo, change));
        return changes;
    }

    /**
     * Restores files that differ from the last commit only by how they were saved, as git would refuse to change them
     */
    void restoreFilesWithoutRealChanges(File repo, List<File> files) {
        for (GitChange change : getStatus(repo, files)) {
            if (hasNoRealChange(repo, change)) {
                GitResult result = git(repo, "checkout", "HEAD", "--", change.path);
                if (!result.isSuccess()) {
                    log.warn("Could not restore [" + change.path + "]: " + result.output.trim());
                }
            }
        }
    }

    private static boolean hasNoRealChange(File repo, GitChange change) {
        if (!change.code.trim().matches("M+") || !change.path.toLowerCase(Locale.ROOT).endsWith(".xml")) {
            return false;
        }
        GitResult committed = git(repo, "show", "HEAD:" + change.path);
        if (!committed.isSuccess()) {
            return false;
        }
        try (Reader file = Files.newBufferedReader(new File(repo, change.path).toPath(), StandardCharsets.UTF_8)) {
            return XmlContentComparator.hasSameContent(new StringReader(committed.output), file);
        } catch (IOException e) {
            return false;
        }
    }

    private List<GitChange> getStatus(File repo, List<File> files) {
        List<GitChange> changes = new ArrayList<>();
        GitResult result = git(repo, "status", "--porcelain", "-z", "--untracked-files=all");
        if (!result.isSuccess()) {
            return changes;
        }

        List<String> soapUIPaths = new ArrayList<>();
        for (File file : files) {
            soapUIPaths.add(normalize(file.getPath()));
        }

        String[] entries = result.output.split("\0");
        for (int i = 0; i < entries.length; i++) {
            String entry = entries[i];
            if (entry.length() < 4) {
                continue;
            }
            String code = entry.substring(0, 2);
            String path = entry.substring(3);
            String origPath = null;
            if (code.indexOf('R') != -1 || code.indexOf('C') != -1) {
                // renames/copies are followed by the original path
                origPath = i + 1 < entries.length ? entries[++i] : null;
            }

            if (isSoapUIPath(repo, path, soapUIPaths) || (origPath != null && isSoapUIPath(repo, origPath, soapUIPaths))) {
                changes.add(new GitChange(code, path, origPath));
            }
        }
        return changes;
    }

    private static boolean isSoapUIPath(File repo, String relativePath, List<String> soapUIPaths) {
        String path = normalize(new File(repo, relativePath).getPath());
        for (String soapUIPath : soapUIPaths) {
            if (path.equals(soapUIPath) || path.startsWith(soapUIPath + "/")) {
                return true;
            }
        }
        return false;
    }

    private static String normalize(String path) {
        String result = path.replace('\\', '/');
        while (result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        return File.separatorChar == '\\' ? result.toLowerCase(Locale.ROOT) : result;
    }

    private static File canonical(File file) {
        try {
            return file.getCanonicalFile();
        } catch (IOException e) {
            return file.getAbsoluteFile();
        }
    }

    // ------------------------------------------------------------------------------------------------
    // infrastructure
    // ------------------------------------------------------------------------------------------------

    void showGitError(String title, GitResult result) {
        log.error(title + ": " + result.output);
        JTextArea area = new JTextArea(result.output.trim().isEmpty() ? "git exited with code " + result.exitCode
                : result.output.trim());
        area.setEditable(false);
        area.setFont(new Font(Font.MONOSPACED, Font.PLAIN, area.getFont().getSize()));
        JScrollPane scrollPane = new JScrollPane(area);
        scrollPane.setPreferredSize(new Dimension(600, 200));
        JOptionPane.showMessageDialog(UISupport.getMainFrame(), scrollPane, title, JOptionPane.ERROR_MESSAGE);
    }

    /**
     * runs the task in a background thread while showing a modal progress dialog (keeps the UI responsive)
     */
    <T> T runWithProgress(String title, final Callable<T> task) {
        if (!SwingUtilities.isEventDispatchThread()) {
            try {
                return task.call();
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        }

        final JDialog dialog = new JDialog(UISupport.getMainFrame(), "Git", true);
        dialog.setDefaultCloseOperation(JDialog.DO_NOTHING_ON_CLOSE);
        JPanel panel = new JPanel(new BorderLayout(0, 8));
        panel.setBorder(BorderFactory.createEmptyBorder(12, 16, 12, 16));
        panel.add(new JLabel(title), BorderLayout.NORTH);
        JProgressBar progressBar = new JProgressBar();
        progressBar.setIndeterminate(true);
        progressBar.setPreferredSize(new Dimension(320, 16));
        panel.add(progressBar, BorderLayout.CENTER);
        dialog.setContentPane(panel);
        dialog.pack();
        dialog.setLocationRelativeTo(UISupport.getMainFrame());

        final AtomicReference<T> result = new AtomicReference<>();
        final AtomicReference<Exception> error = new AtomicReference<>();
        Thread worker = new Thread(new Runnable() {
            public void run() {
                try {
                    result.set(task.call());
                } catch (Exception e) {
                    error.set(e);
                } finally {
                    SwingUtilities.invokeLater(new Runnable() {
                        public void run() {
                            dialog.dispose();
                        }
                    });
                }
            }
        }, "SoapUI git");
        worker.setDaemon(true);
        worker.start();
        dialog.setVisible(true);

        if (error.get() != null) {
            throw new RuntimeException(error.get());
        }
        return result.get();
    }

    static GitResult git(File dir, String... args) {
        return git(dir, GIT_TIMEOUT_SECONDS, args);
    }

    static GitResult git(File dir, long timeoutSeconds, String... args) {
        List<String> command = new ArrayList<>();
        command.add("git");
        command.add("-c");
        command.add("core.quotepath=off");
        command.addAll(Arrays.asList(args));

        ProcessBuilder builder = new ProcessBuilder(command);
        builder.directory(dir);
        builder.redirectErrorStream(true);
        builder.environment().put("GIT_TERMINAL_PROMPT", "0");

        try {
            final Process process = builder.start();
            process.getOutputStream().close();
            final ByteArrayOutputStream output = new ByteArrayOutputStream();
            Thread reader = new Thread(new Runnable() {
                public void run() {
                    try (InputStream in = process.getInputStream()) {
                        byte[] buffer = new byte[4096];
                        int read;
                        while ((read = in.read(buffer)) != -1) {
                            synchronized (output) {
                                output.write(buffer, 0, read);
                            }
                        }
                    } catch (IOException e) {
                        // process ended
                    }
                }
            }, "SoapUI git output");
            reader.setDaemon(true);
            reader.start();

            if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return new GitResult(-1, "git " + String.join(" ", args) + " timed out");
            }
            reader.join(5000);
            synchronized (output) {
                return new GitResult(process.exitValue(), new String(output.toByteArray(), StandardCharsets.UTF_8));
            }
        } catch (IOException e) {
            return new GitResult(-1, e.getMessage() == null ? e.toString() : e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new GitResult(-1, "interrupted");
        }
    }

    static class GitChange {
        final String code;
        final String path;
        final String origPath;

        GitChange(String code, String path, String origPath) {
            this.code = code;
            this.path = path;
            this.origPath = origPath;
        }

        List<String> getPaths() {
            return origPath == null ? Arrays.asList(path) : Arrays.asList(path, origPath);
        }

        @Override
        public String toString() {
            return code + " " + (origPath == null ? path : origPath + " -> " + path);
        }
    }

    static class GitResult {
        final int exitCode;
        final String output;

        GitResult(int exitCode, String output) {
            this.exitCode = exitCode;
            this.output = output == null ? "" : output;
        }

        boolean isSuccess() {
            return exitCode == 0;
        }
    }
}
