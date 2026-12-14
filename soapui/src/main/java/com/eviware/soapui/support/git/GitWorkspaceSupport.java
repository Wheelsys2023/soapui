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
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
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
 * <li>offers a pull when a workspace is loaded</li>
 * <li>offers commit / commit &amp; push after saving</li>
 * <li>offers commit / commit &amp; push (or push) on exit when changes are still pending</li>
 * </ul>
 * Uses the git command line so that the user's normal credential helpers work for pull/push.
 * Can be disabled with the system property <code>soapui.git.disabled=true</code>.
 */
public class GitWorkspaceSupport {
    public static final String DISABLED_PROPERTY = "soapui.git.disabled";

    private static final Logger log = LogManager.getLogger(GitWorkspaceSupport.class);
    private static final long GIT_TIMEOUT_SECONDS = 300;
    private static final int MAX_LISTED_FILES = 20;
    private static final GitWorkspaceSupport instance = new GitWorkspaceSupport();

    private Boolean gitAvailable;
    private final Map<String, File> repoRootCache = new HashMap<>();
    private final Set<File> pendingSavedRepos = new LinkedHashSet<>();
    private final Set<File> snoozedRepos = new HashSet<>();
    private Timer afterSaveTimer;
    private boolean prompting;
    private boolean exiting;

    public static GitWorkspaceSupport getInstance() {
        return instance;
    }

    private enum CommitChoice {
        COMMIT, COMMIT_AND_PUSH, SKIP, CANCEL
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
     * project files are inside git repositories, asks the user whether to pull them first.
     *
     * @param files the workspace file and the project files
     * @return true if at least one repository was pulled successfully (the files should be re-read)
     */
    public boolean offerPullOnLoad(List<File> files) {
        try {
            if (!isEnabled()) {
                return false;
            }

            Map<File, List<File>> repos = groupByRepository(files);
            log.debug("Workspace files in git repositories: " + repos.keySet());
            if (repos.isEmpty()) {
                return false;
            }

            StringBuilder message = new StringBuilder();
            message.append(repos.size() == 1 ? "The workspace is loaded from a git repository:\n\n"
                    : "The workspace is loaded from git repositories:\n\n");
            for (File repo : repos.keySet()) {
                message.append("   ").append(repo.getAbsolutePath()).append("   [").append(getBranch(repo)).append("]\n");
            }
            message.append("\nPull the latest changes before loading?");

            // JOptionPane directly - UISupport dialogs may still be console dialogs while the workspace loads
            if (JOptionPane.showConfirmDialog(UISupport.getMainFrame(), message.toString(), "Git Pull",
                    JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE) != JOptionPane.YES_OPTION) {
                log.info("git pull skipped by user");
                return false;
            }

            boolean pulled = false;
            for (final File repo : repos.keySet()) {
                GitResult result = runWithProgress("Pulling " + repo.getName() + "...", new Callable<GitResult>() {
                    public GitResult call() {
                        return git(repo, "pull", "--ff-only");
                    }
                });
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
        }
    }

    /**
     * Called after a workspace or project file has been saved. Saves are collected for a moment so that
     * "Save All" results in a single question per repository.
     */
    public void fileSaved(final File file) {
        if (file == null || !isEnabled()) {
            return;
        }

        SwingUtilities.invokeLater(new Runnable() {
            public void run() {
                if (exiting) {
                    return;
                }
                File repo = findRepositoryRoot(file);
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

                if (!changes.isEmpty()) {
                    CommitChoice choice = askCommit(repo, entry.getValue(), changes, true);
                    if (choice == CommitChoice.CANCEL) {
                        exiting = false;
                        return false;
                    }
                    if (choice == CommitChoice.COMMIT || choice == CommitChoice.COMMIT_AND_PUSH) {
                        continue;
                    }
                }

                int ahead = getAheadCount(repo);
                if (ahead > 0) {
                    String[] options = {"Push", "Exit without pushing", "Cancel"};
                    int result = JOptionPane.showOptionDialog(UISupport.getMainFrame(),
                            ahead + " local commit" + (ahead == 1 ? " has" : "s have") + " not been pushed in\n"
                                    + repo.getAbsolutePath() + "   [" + getBranch(repo) + "]\n\nPush now?",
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
        if (prompting || exiting || pendingSavedRepos.isEmpty()) {
            return;
        }

        prompting = true;
        try {
            Set<File> repos = new LinkedHashSet<>(pendingSavedRepos);
            pendingSavedRepos.clear();

            Map<File, List<File>> filesByRepo = groupByRepository(getSoapUIFiles());
            for (File repo : repos) {
                List<File> files = filesByRepo.get(repo);
                if (files == null || snoozedRepos.contains(repo)) {
                    continue;
                }
                List<GitChange> changes = getChanges(repo, files);
                if (!changes.isEmpty()) {
                    askCommit(repo, files, changes, false);
                }
            }
        } catch (RuntimeException e) {
            SoapUI.logError(e);
        } finally {
            prompting = false;
        }
    }

    // ------------------------------------------------------------------------------------------------
    // commit / push
    // ------------------------------------------------------------------------------------------------

    private CommitChoice askCommit(File repo, List<File> files, List<GitChange> changes, boolean onExit) {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));

        addLeft(panel, new JLabel((onExit ? "There are uncommitted SoapUI changes in " : "SoapUI changes saved in ")
                + repo.getAbsolutePath() + "   [" + getBranch(repo) + "]"));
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

        JCheckBox dontAskAgain = null;
        if (!onExit) {
            panel.add(Box.createVerticalStrut(8));
            dontAskAgain = new JCheckBox("Don't ask again after saving in this session (you will still be asked on exit)");
            addLeft(panel, dontAskAgain);
        }

        String[] options = onExit
                ? new String[]{"Commit", "Commit & Push", "Exit without committing", "Cancel"}
                : new String[]{"Commit", "Commit & Push", "Not now"};

        int result = JOptionPane.showOptionDialog(UISupport.getMainFrame(), panel,
                onExit ? "Git - uncommitted changes" : "Git Commit", JOptionPane.DEFAULT_OPTION,
                JOptionPane.QUESTION_MESSAGE, null, options, options[1]);

        if (dontAskAgain != null && dontAskAgain.isSelected()) {
            snoozedRepos.add(repo);
        }

        CommitChoice choice;
        if (result == 0) {
            choice = CommitChoice.COMMIT;
        } else if (result == 1) {
            choice = CommitChoice.COMMIT_AND_PUSH;
        } else if (onExit && (result == 3 || result == JOptionPane.CLOSED_OPTION)) {
            return CommitChoice.CANCEL;
        } else {
            return CommitChoice.SKIP;
        }

        String message = messageField.getText().trim();
        if (message.isEmpty()) {
            message = createDefaultCommitMessage(changes);
        }

        if (commit(repo, changes, message) && choice == CommitChoice.COMMIT_AND_PUSH) {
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

    private boolean push(final File repo) {
        GitResult result = runWithProgress("Pushing " + repo.getName() + "...", new Callable<GitResult>() {
            public GitResult call() {
                GitResult push = git(repo, "push");
                if (!push.isSuccess() && push.output.contains("has no upstream branch")) {
                    String branch = getBranch(repo);
                    push = git(repo, "push", "-u", "origin", branch);
                }
                return push;
            }
        });

        if (result.isSuccess()) {
            log.info("git push in [" + repo + "]: " + result.output.trim());
            return true;
        }
        showGitError("Git push failed in " + repo.getAbsolutePath(), result);
        return false;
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
    private File findRepositoryRoot(File file) {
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
     * @return the uncommitted changes of the given SoapUI files (composite projects are folders)
     */
    private List<GitChange> getChanges(File repo, List<File> files) {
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

    private int getAheadCount(File repo) {
        GitResult result = git(repo, "rev-list", "--count", "@{u}..HEAD");
        if (result.isSuccess()) {
            try {
                return Integer.parseInt(result.output.trim());
            } catch (NumberFormatException e) {
                return 0;
            }
        }
        return 0;
    }

    private String getBranch(File repo) {
        GitResult result = git(repo, "rev-parse", "--abbrev-ref", "HEAD");
        return result.isSuccess() ? result.output.trim() : "?";
    }

    // ------------------------------------------------------------------------------------------------
    // infrastructure
    // ------------------------------------------------------------------------------------------------

    private void showGitError(String title, GitResult result) {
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
    private <T> T runWithProgress(String title, final Callable<T> task) {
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

            if (!process.waitFor(GIT_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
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
