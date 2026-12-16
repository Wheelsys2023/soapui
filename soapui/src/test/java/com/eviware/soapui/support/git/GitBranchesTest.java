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
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

public class GitBranchesTest {
    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private File repo;
    private File colleague;

    @Before
    public void createRepositories() throws IOException {
        assumeTrue(GitWorkspaceSupport.git(folder.getRoot(), "--version").isSuccess());
        File remote = folder.newFolder("remote.git");
        git(remote, "init", "-q", "--bare");
        git(remote, "symbolic-ref", "HEAD", "refs/heads/main");

        repo = cloneRemote("repo");
        git(repo, "checkout", "-q", "-B", "main");
        commitFile(repo, "project.xml", "base");
        assertTrue(GitBranches.push(repo).isSuccess());
        colleague = cloneRemote("colleague");
    }

    @Test
    public void createsAndPublishesBranch() {
        assertTrue(GitBranches.createBranch(repo, "feature/a").isSuccess());
        assertEquals("feature/a", GitBranches.describeHead(repo));
        assertFalse(GitBranches.hasUpstream(repo));

        commitFile(repo, "project.xml", "feature");
        assertEquals(1, GitBranches.getUnpushedCount(repo));
        assertTrue(GitBranches.push(repo).isSuccess());
        assertTrue(GitBranches.hasUpstream(repo));
        assertEquals(0, GitBranches.getUnpushedCount(repo));
    }

    @Test
    public void switchesToBranchThatExistsOnlyOnRemote() {
        GitBranches.createBranch(colleague, "feature/b");
        commitFile(colleague, "project.xml", "theirs");
        GitBranches.push(colleague);

        assertTrue(GitBranches.fetch(repo).isSuccess());
        assertEquals(Collections.singletonList("origin/feature/b"), GitBranches.getRemoteOnlyBranches(repo));
        assertTrue(GitBranches.switchTo(repo, "origin/feature/b").isSuccess());
        assertEquals("feature/b", GitBranches.getCurrentBranch(repo));
        assertEquals("theirs", read("project.xml"));
        assertTrue(GitBranches.getRemoteOnlyBranches(repo).isEmpty());
        assertEquals(Arrays.asList("feature/b", "main"), GitBranches.getLocalBranches(repo));
    }

    @Test
    public void mergesLatestRemoteMainIntoBranch() {
        GitBranches.createBranch(repo, "feature");
        commitFile(repo, "mine.xml", "mine");
        commitFile(colleague, "theirs.xml", "theirs");
        GitBranches.push(colleague);

        GitBranches.fetch(repo);
        assertTrue(GitBranches.updateMainFromRemote(repo, "main").isSuccess());
        assertTrue(GitBranches.merge(repo, "main").isSuccess());
        assertEquals("theirs", read("theirs.xml"));
        assertEquals("mine", read("mine.xml"));
        assertEquals("feature", GitBranches.getCurrentBranch(repo));
    }

    @Test
    public void mergesBranchIntoMainAndReturns() {
        GitBranches.createBranch(repo, "feature");
        commitFile(repo, "mine.xml", "mine");

        assertTrue(GitBranches.mergeCurrentInto(repo, "main").isSuccess());
        assertEquals("feature", GitBranches.getCurrentBranch(repo));
        assertEquals(0, GitBranches.countCommits(repo, "main", "feature"));
        assertTrue(GitBranches.pushBranch(repo, "main").isSuccess());
        assertEquals(0, GitBranches.countCommits(repo, "origin/main", "feature"));
    }

    @Test
    public void conflictingMergesAreUndone() {
        GitBranches.createBranch(repo, "feature");
        commitFile(repo, "project.xml", "mine");
        commitFile(colleague, "project.xml", "theirs");
        GitBranches.push(colleague);
        GitBranches.fetch(repo);
        GitBranches.updateMainFromRemote(repo, "main");

        for (GitResult result : Arrays.asList(GitBranches.merge(repo, "main"), GitBranches.mergeCurrentInto(repo, "main"))) {
            assertFalse(result.isSuccess());
            assertFalse(GitBranches.isMergeInProgress(repo));
            assertEquals("feature", GitBranches.getCurrentBranch(repo));
            assertEquals("mine", read("project.xml"));
        }
        assertEquals(1, GitBranches.countCommits(repo, "main", "feature"));
    }

    @Test
    public void doesNotUpdateDivergedMain() {
        commitFile(repo, "mine.xml", "mine");
        commitFile(colleague, "theirs.xml", "theirs");
        GitBranches.push(colleague);
        GitBranches.createBranch(repo, "feature");
        GitBranches.fetch(repo);
        assertFalse(GitBranches.updateMainFromRemote(repo, "main").isSuccess());
    }

    @Test
    public void ignoresFilesThatWereOnlySavedAgain() {
        GitWorkspaceSupport support = GitWorkspaceSupport.getInstance();
        List<File> files = Arrays.asList(new File(repo, "a.xml"), new File(repo, "b.xml"));
        commitFile(repo, "a.xml", "<p soapui-version='1'><q/></p>");
        commitFile(repo, "b.xml", "<p>1</p>");
        assertTrue(support.getChanges(repo, files).isEmpty());

        write(repo, "a.xml", "<p soapui-version='2'>\n  <q/>\n</p>");
        assertTrue(support.getChanges(repo, files).isEmpty());
        write(repo, "b.xml", "<p>2</p>");
        assertEquals(1, support.getChanges(repo, files).size());
        assertEquals("b.xml", support.getChanges(repo, files).get(0).path);

        support.restoreFilesWithoutRealChanges(repo, files);
        assertEquals("<p soapui-version='1'><q/></p>", read("a.xml"));
        assertEquals("<p>2</p>", read("b.xml"));
    }

    @Test
    public void countsNewCommitsOnRemote() {
        commitFile(colleague, "theirs.xml", "theirs");
        GitBranches.push(colleague);
        assertEquals(0, GitBranches.getBehindCount(repo));
        GitBranches.fetch(repo);
        assertEquals(1, GitBranches.getBehindCount(repo));
        GitBranches.createBranch(repo, "unpublished");
        assertEquals(0, GitBranches.getBehindCount(repo));
    }

    @Test
    public void findsMainBranch() {
        assertEquals("main", GitBranches.getMainBranch(repo));
        git(repo, "branch", "-m", "main", "master");
        git(repo, "remote", "remove", "origin");
        assertEquals("master", GitBranches.getMainBranch(repo));
        git(repo, "branch", "-m", "master", "other");
        assertNull(GitBranches.getMainBranch(repo));
        assertNull(GitBranches.getRemote(repo));
    }

    @Test
    public void checksBranchNames() {
        assertTrue(GitBranches.isValidBranchName(repo, "feature/new-tests"));
        assertFalse(GitBranches.isValidBranchName(repo, "has space"));
        assertFalse(GitBranches.isValidBranchName(repo, "-option"));
    }

    @Test
    public void branchLabelNamesRepositoriesOnlyWhenBranchesDiffer() {
        assertNull(GitWorkspaceSupport.createBranchLabel(Collections.<File>emptyList()));
        assertEquals("main", GitWorkspaceSupport.createBranchLabel(Arrays.asList(repo, colleague)));
        GitBranches.createBranch(colleague, "test");
        assertEquals("repo: main, colleague: test",
                GitWorkspaceSupport.createBranchLabel(Arrays.asList(repo, colleague)));
    }

    private File cloneRemote(String name) {
        git(folder.getRoot(), "clone", "-q", "remote.git", name);
        File clone = new File(folder.getRoot(), name);
        git(clone, "config", "user.name", "Test");
        git(clone, "config", "user.email", "test@example.invalid");
        git(clone, "config", "commit.gpgsign", "false");
        return clone;
    }

    private static void write(File repository, String name, String content) {
        try {
            Files.write(new File(repository, name).toPath(), content.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    private static void commitFile(File repository, String name, String content) {
        write(repository, name, content);
        git(repository, "add", name);
        git(repository, "commit", "-q", "-m", "Change " + name);
    }

    private String read(String name) {
        try {
            return new String(Files.readAllBytes(new File(repo, name).toPath()), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    private static void git(File dir, String... args) {
        GitResult result = GitWorkspaceSupport.git(dir, args);
        assertTrue(String.join(" ", args) + ": " + result.output, result.isSuccess());
    }
}
