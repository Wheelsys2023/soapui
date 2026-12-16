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

import com.eviware.soapui.support.git.GitWorkspaceSupport.GitResult;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Branch operations on a git working tree. No user interaction, so that it can be tested against plain repositories.
 * A merge that cannot be completed is always aborted: project files with conflict markers could not be loaded.
 */
class GitBranches {
    private static final String HEADS = "refs/heads/";
    private static final String REMOTES = "refs/remotes/";

    private GitBranches() {
    }

    /**
     * @return the name of the current branch, or null if HEAD is detached
     */
    static String getCurrentBranch(File repo) {
        GitResult result = git(repo, "symbolic-ref", "--short", "-q", "HEAD");
        return result.isSuccess() ? result.output.trim() : null;
    }

    /**
     * @return the name of the current branch, or the short commit id if HEAD is detached
     */
    static String describeHead(File repo) {
        String branch = getCurrentBranch(repo);
        if (branch != null) {
            return branch;
        }
        GitResult result = git(repo, "rev-parse", "--short", "HEAD");
        return result.isSuccess() ? "detached at " + result.output.trim() : "?";
    }

    static List<String> getLocalBranches(File repo) {
        return getRefs(repo, HEADS);
    }

    /**
     * @return remote branches (as "origin/name") that have no local branch with the same name
     */
    static List<String> getRemoteOnlyBranches(File repo) {
        List<String> local = getLocalBranches(repo);
        List<String> result = new ArrayList<>();
        for (String branch : getRefs(repo, REMOTES)) {
            String name = getNameWithoutRemote(branch);
            if (!name.equals("HEAD") && !local.contains(name)) {
                result.add(branch);
            }
        }
        return result;
    }

    static String getNameWithoutRemote(String remoteBranch) {
        return remoteBranch.substring(remoteBranch.indexOf('/') + 1);
    }

    /**
     * @return "main" if there is such a branch, otherwise "master" or the default branch of the remote; null if unknown
     */
    static String getMainBranch(File repo) {
        String remote = getRemote(repo);
        for (String name : new String[]{"main", "master"}) {
            if (refExists(repo, HEADS + name) || (remote != null && refExists(repo, REMOTES + remote + "/" + name))) {
                return name;
            }
        }
        if (remote != null) {
            GitResult result = git(repo, "symbolic-ref", "--short", "-q", REMOTES + remote + "/HEAD");
            if (result.isSuccess()) {
                return getNameWithoutRemote(result.output.trim());
            }
        }
        return null;
    }

    /**
     * @return the remote of the current branch, otherwise "origin" or the first remote; null if there is none
     */
    static String getRemote(File repo) {
        List<String> remotes = lines(git(repo, "remote"));
        String branch = getCurrentBranch(repo);
        if (branch != null) {
            GitResult result = git(repo, "config", "--get", "branch." + branch + ".remote");
            if (result.isSuccess() && remotes.contains(result.output.trim())) {
                return result.output.trim();
            }
        }
        if (remotes.contains("origin")) {
            return "origin";
        }
        return remotes.isEmpty() ? null : remotes.get(0);
    }

    static boolean hasUpstream(File repo) {
        return git(repo, "rev-parse", "--verify", "-q", "@{u}").isSuccess();
    }

    static boolean isValidBranchName(File repo, String name) {
        return git(repo, "check-ref-format", "--branch", name).isSuccess();
    }

    static boolean branchExists(File repo, String name) {
        return refExists(repo, HEADS + name);
    }

    static boolean isMergeInProgress(File repo) {
        return git(repo, "rev-parse", "--verify", "-q", "MERGE_HEAD").isSuccess();
    }

    /**
     * @return number of commits in "to" that are not in "from"
     */
    static int countCommits(File repo, String from, String to) {
        return parseCount(git(repo, "rev-list", "--count", from + ".." + to));
    }

    /**
     * @return number of commits on the current branch that have not been pushed
     */
    static int getUnpushedCount(File repo) {
        if (hasUpstream(repo)) {
            return countCommits(repo, "@{u}", "HEAD");
        }
        if (getRemote(repo) == null || getCurrentBranch(repo) == null) {
            return 0;
        }
        return parseCount(git(repo, "rev-list", "--count", "HEAD", "--not", "--remotes"));
    }

    /**
     * @return number of commits on the remote branch, as last fetched, that are not in the current branch
     */
    static int getBehindCount(File repo) {
        return hasUpstream(repo) ? countCommits(repo, "HEAD", "@{u}") : 0;
    }

    static GitResult fetch(File repo) {
        return fetch(repo, GitWorkspaceSupport.GIT_TIMEOUT_SECONDS);
    }

    static GitResult fetch(File repo, long timeoutSeconds) {
        String remote = getRemote(repo);
        return remote == null ? new GitResult(0, "") : GitWorkspaceSupport.git(repo, timeoutSeconds, "fetch", remote);
    }

    static GitResult push(File repo) {
        if (hasUpstream(repo)) {
            return git(repo, "push");
        }
        String branch = getCurrentBranch(repo);
        if (branch == null) {
            return new GitResult(-1, "No branch is selected (detached HEAD). Switch to a branch before pushing.");
        }
        return pushBranch(repo, branch);
    }

    static GitResult pushBranch(File repo, String branch) {
        String remote = getRemote(repo);
        if (remote == null) {
            return new GitResult(-1, "The repository has no remote to push to.");
        }
        return git(repo, "push", "-u", remote, HEADS + branch + ":" + HEADS + branch);
    }

    static GitResult createBranch(File repo, String name) {
        return git(repo, "checkout", "-b", name);
    }

    /**
     * @param branch a local branch, or a remote branch as returned by getRemoteOnlyBranches
     */
    static GitResult switchTo(File repo, String branch) {
        if (branchExists(repo, branch)) {
            return git(repo, "checkout", branch, "--");
        }
        return git(repo, "checkout", "-b", getNameWithoutRemote(branch), "--track", branch);
    }

    /**
     * Brings the local main branch (which must not be checked out) up to date with the fetched remote branch.
     */
    static GitResult updateMainFromRemote(File repo, String main) {
        String remote = getRemote(repo);
        String remoteRef = REMOTES + remote + "/" + main;
        if (remote == null || !refExists(repo, remoteRef)) {
            return new GitResult(0, "");
        }
        if (!branchExists(repo, main)) {
            return git(repo, "branch", "--track", main, remote + "/" + main);
        }
        if (isAncestor(repo, remoteRef, HEADS + main)) {
            return new GitResult(0, "");
        }
        if (isAncestor(repo, HEADS + main, remoteRef)) {
            return git(repo, "fetch", ".", remoteRef + ":" + HEADS + main);
        }
        return new GitResult(-1, "The local branch " + main + " and " + remote + "/" + main + " have diverged.\n"
                + "Switch to " + main + ", pull and push it, and then try again.");
    }

    /**
     * Merges the given branch into the current one. The merge is aborted if it cannot be completed.
     */
    static GitResult merge(File repo, String branch) {
        GitResult result = git(repo, "merge", "--no-edit", branch);
        if (!result.isSuccess() && isMergeInProgress(repo)) {
            GitResult abort = git(repo, "merge", "--abort");
            return new GitResult(result.exitCode, result.output.trim() + "\n\n" + (abort.isSuccess()
                    ? "The merge was cancelled and nothing was changed. Resolve the conflicts with a git tool."
                    : "The merge could not be cancelled, finish it with a git tool:\n" + abort.output));
        }
        return result;
    }

    /**
     * Merges the current branch into the main branch and returns to the current branch.
     */
    static GitResult mergeCurrentInto(File repo, String main) {
        String current = getCurrentBranch(repo);
        GitResult result = switchTo(repo, main);
        if (!result.isSuccess()) {
            return result;
        }
        GitResult merge = merge(repo, current);
        GitResult back = switchTo(repo, current);
        if (!back.isSuccess()) {
            return new GitResult(back.exitCode, merge.output.trim() + "\n\nCould not return to " + current + ":\n"
                    + back.output);
        }
        return merge;
    }

    private static boolean isAncestor(File repo, String ancestor, String descendant) {
        return git(repo, "merge-base", "--is-ancestor", ancestor, descendant).isSuccess();
    }

    private static boolean refExists(File repo, String ref) {
        return git(repo, "show-ref", "--verify", "-q", ref).isSuccess();
    }

    private static List<String> getRefs(File repo, String prefix) {
        List<String> result = new ArrayList<>();
        for (String ref : lines(git(repo, "for-each-ref", "--format=%(refname)", prefix))) {
            result.add(ref.substring(prefix.length()));
        }
        return result;
    }

    private static List<String> lines(GitResult result) {
        List<String> lines = new ArrayList<>();
        if (result.isSuccess()) {
            for (String line : result.output.split("\\r?\\n")) {
                if (!line.trim().isEmpty()) {
                    lines.add(line.trim());
                }
            }
        }
        return lines;
    }

    private static int parseCount(GitResult result) {
        try {
            return result.isSuccess() ? Integer.parseInt(result.output.trim()) : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static GitResult git(File repo, String... args) {
        return GitWorkspaceSupport.git(repo, args);
    }
}
