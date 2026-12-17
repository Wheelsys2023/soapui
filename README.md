<p align="center">
	<a href="https://soapui.org/">
	  <img src="SoapUI-oss-logo.png">
	</a>
</p>

SoapUI is the world's leading testing tool for API testing. See the [SoapUI website](https://www.soapui.org/) to learn more.
By downloading our software, you agree to our [license](https://www.soapui.org/developers-corner/soapui-license.html) and [privacy policy](https://smartbear.com/privacy/).

## About this fork

This is the Wheelsys fork of SoapUI Open Source ([Wheelsys2023/soapui](https://github.com/Wheelsys2023/soapui)), based on the upstream `next` branch (version **5.10.2-SNAPSHOT**). It adds the features below on top of upstream SoapUI.

### Changes compared to upstream SoapUI

**Navigator search**

* A search field next to the toolbar of the workspace navigator filters the tree by name (case-insensitive, matches anywhere in the name).
* When a Project matches, all of its content is shown. The same applies to any other matching node, for example a TestSuite shows all of its TestCases.
* When a node deeper in the tree matches, it is shown together with its parents, and the tree is expanded down to it.
* Keyboard: **Esc** clears the search; **Enter** or **↓** moves the focus to the tree.
* Clearing the search restores the expanded nodes and the selection from before the search. Expand/collapse changes made while searching are not saved as the navigator's persistent state.

**Git integration for workspaces**

If the workspace file or any of its project files is inside a git repository, SoapUI offers git actions at three points, and at any time from the **Git** menu:

1. **Loading a workspace:** checks the remote, and only if it has new commits asks whether to pull them before the projects are loaded. Local commits that have not been pushed are merged with them. If the pull fails, the git output is shown and loading continues.
2. **After saving:** if the content of the SoapUI files has changed since the last commit, checks the remote, asks for a commit message and offers **Commit**, **Commit & Push** or **Not now**. Several saves in a row (for example *Save All*) give one question per repository. *Don't ask again after saving in this session* turns the question off until SoapUI is restarted, which is useful with auto-save.
3. **Exiting SoapUI:** if there are still uncommitted changes, offers **Commit**, **Commit & Push**, **Exit without committing** or **Cancel** (which returns to SoapUI). If everything is committed but there are local commits that have not been pushed, offers **Push**. If there is nothing to commit or push, nothing is asked.

The current branch is shown after the workspace name in the navigator, for example *Team Workspace (main)*. If the projects are in several repositories on different branches, each repository is listed with its branch.

The **Git** menu has the same actions on demand, and branches:

| Menu item | What it does |
| --- | --- |
| **Pull** | Gets the new commits of the current branch. If there are also local commits that have not been pushed, asks before merging the two. |
| **Commit...** | Optionally saves the open projects, then commits the changed SoapUI files. |
| **Push** | Pushes the current branch. A new branch is published to the remote. |
| **New Branch...** | Creates a branch from the current one and switches to it. Open projects and unsaved changes stay as they are. |
| **Switch Branch...** | Switches to another local branch, or to one that exists only on the remote. |
| **Merge from main...** | Updates `main` from the remote and merges it into the current branch. |
| **Merge into main...** | Updates `main` from the remote, merges the current branch into it, returns to the current branch and offers to push `main`. |

* The main branch is `main`, otherwise `master`, otherwise the default branch of the remote. The menu shows its actual name.
* Pull, switch and merge change the project files, so SoapUI first asks to save the open projects, requires uncommitted SoapUI changes to be committed, and reloads the workspace afterwards.
* If a merge has conflicts, it is cancelled and the files stay as they were. Resolve such a merge with another git tool.

Notes:

* Files that were only saved again are not treated as changed. Differences in line endings, pretty printing and the `soapui-version` attribute are ignored, so saving with another version of SoapUI does not cause a commit.
* If the remote has new commits when you push, SoapUI tells you and merges them first. While SoapUI is running, the workspace is reloaded afterwards.
* If the remote cannot be reached (for example offline), the questions are based on its last known state.
* Only the SoapUI files (the workspace file and the project files or composite project folders) are added and committed. Pull, switch and merge work on the whole repository, as in git itself.
* The `git` command line is used, so your normal credentials (for example Git Credential Manager) work for pull and push. `git` must be on the `PATH`; without it the integration is silently disabled.
* The integration is off for command-line runners (testrunner, mockservicerunner, etc.).
* To turn it off, start SoapUI with `-Dsoapui.git.disabled=true` (for example by adding it to `JAVA_OPTS` in `bin/soapui.bat` / `bin/soapui.sh`).

**Relative project paths in workspaces**

* Projects in the folder of the workspace file, or below it, are saved with a path relative to that folder (for example `./TeamWorkspace/my-soapui-project.xml`), so a workspace and its projects can be cloned or moved to any folder. Projects elsewhere keep their absolute path.
* When a workspace is loaded, relative paths (`.\`, `./`, `../` or just a name) start from the folder of the workspace file.
* Existing workspaces with absolute paths still load. They are converted when they are saved, if the projects are in or below the folder of the workspace file.
* If *Project Root* is set in the workspace properties, it is used instead, as before.

**Adding several projects at once**

* **Import Project** accepts several files: select them with Ctrl or Shift in the file dialog.
* Project files can be dragged from the file manager and dropped anywhere on the navigator tree. They are added from where they are; nothing is copied or moved.
* Files that are already in the workspace, or are not SoapUI projects, are skipped and listed in one message at the end.

**"No to all" on exit**

* When SoapUI asks on exit whether to save new projects, or to overwrite project files that were modified outside of SoapUI, **No to all** answers the remaining questions of the same kind.

**Security fix from 5.10.1**

* The CVE-2026-114938 remediation from the official 5.10.1 release (`-XX:-UseBASE64Intrinsics` in all launch scripts and the installer configuration) is included. Upstream `next` did not have it.

### Building the distribution packages

Prerequisites: a JDK 11 or later (the fork is built and tested with JDK 11), Maven 3.6.3 or later, and Git.

Build the archives from the root folder:

```
mvn -P assembly -pl soapui-installer -am clean install -DskipTests
```

The packages are created in `soapui-installer/target/assemblies`:

| File | Platform |
|---|---|
| `SoapUI-<version>-windows-bin.zip` | Windows |
| `SoapUI-<version>-linux-bin.tar.gz` | Linux |
| `SoapUI-<version>-mac-x64-bin.zip` | macOS (Intel) |
| `SoapUI-<version>-mac-arm64-bin.zip` | macOS (Apple Silicon) |

The install4j installers (`-P installer`) are not built, because they need an install4j license. Use the Inno Setup installer below for Windows instead.

### Building the Windows installer

The Windows installer is built with [Inno Setup](https://jrsoftware.org/isinfo.php) (free) from the Windows archive above. It needs Inno Setup 6 or later (`scoop install inno-setup`, or the installer from the Inno Setup website) and the .NET Framework 4 C# compiler, which is part of Windows.

1. Build the archives: `mvn -P assembly -pl soapui-installer -am install -DskipTests`
2. Build the installer from the root folder:

```
powershell -ExecutionPolicy Bypass -File soapui-installer\src\innosetup\build-windows-installer.ps1
```

The installer is created as `soapui-installer\target\innosetup\SoapUI-<version>-windows-setup.exe`. The files are in [soapui-installer/src/innosetup](soapui-installer/src/innosetup):

* `SoapUI.iss` - the Inno Setup script.
* `SoapUILauncher.cs` - a small `SoapUI.exe` launcher that starts `bin\soapui.bat` without a console window. It looks for Java 11 or later (`JAVA_HOME`, the `PATH` and the usual install folders such as `C:\Program Files\Microsoft`) and passes it to `soapui.bat`, so an older Java in `JAVA_HOME` does not stop SoapUI from starting. It shows a message if no suitable Java is found.
* `build-windows-installer.ps1` - extracts the Windows archive, compiles the launcher and runs the Inno Setup compiler.

The installer:

* installs SoapUI in `C:\Program Files\SmartBear\SoapUI-<version>`, or for the current user only if you choose that (no administrator rights needed);
* creates a **Start Menu** shortcut and, optionally, a **desktop** shortcut, both starting `bin\SoapUI.exe`;
* checks for Java 11 or later and, if there is none, offers to **download and install Java 11** ([Microsoft Build of OpenJDK](https://learn.microsoft.com/java/openjdk/download) JDK, the latest 11.x MSI, about 165 MB - the Java SoapUI is developed and tested with). This option is ticked by default when Java is missing. Java is installed for all users, so Windows asks for administrator rights if SoapUI itself is installed for the current user only. `JAVA_HOME` is set to the new Java only if it was not set before. Java is a separate program: uninstalling SoapUI does not remove it;
* adds an uninstaller to *Apps & features* that removes the files and the shortcuts.

### Installing and running a package

1. Install Java 11 or later and set `JAVA_HOME` to it. The Windows installer can do this for you (see above); the archives do not include a JRE. JavaFX is included in `lib`.
2. Install Git and make sure `git` is on the `PATH` (needed only for the git integration).
3. Windows: run `SoapUI-<version>-windows-setup.exe` and start SoapUI from the Start Menu, or extract the archive and run `bin\soapui.bat`. Linux/macOS: extract the archive and run `bin/soapui.sh`.

On Windows, `bin\soapui.bat` starts SoapUI with `javaw`, so no console window stays open. To see the log output in a console (for troubleshooting), run it from a command prompt after `set SOAPUI_CONSOLE=1`. The logs are also written to `%USERPROFILE%\.soapuios\logs`.

Always take the files from the built packages: the files in `soapui-installer/src/dist` contain Maven placeholders (such as the jar name) that are only filled in by the build.

## Table of content

* [About this fork](#about-this-fork)
  * [Changes compared to upstream SoapUI](#changes-compared-to-upstream-soapui)
  * [Building the distribution packages](#building-the-distribution-packages)
  * [Building the Windows installer](#building-the-windows-installer)
  * [Installing and running a package](#installing-and-running-a-package)
* [Structure and submodules](#structure-and-submodules)
* [Build and run](#build-and-run)
  * [Prerequisites](#prerequisites)
  * [Get the source code for the first time](#get-the-source-code-for-the-first-time)
  * [Build](#build)
  * [Run](#run)
  * [Get the latest changes](#get-the-latest-changes)
* [Contribute](#contribute)
  * [IDE support](#ide-support)
    * [IntelliJ IDEA](#intellij-idea)
    * [Eclipse](#eclipse)
* [Documentation](#documentation)
* [Advanced Functionality](#advanced-functionality)
* [Additional resources](#additional-resources)

## Structure and submodules

* *[soapui](soapui)* - The core module that creates the soapui.jar file.
* *[soapui-system-test](soapui-system-test)* - Integration and system tests for SoapUI.
* *[soapui-installer](soapui-installer)* - Creates SoapUI distributions, such as installers and archives.
* *[soapui-maven-plugin](soapui-maven-plugin)* – A Maven plugin used to run SoapUI in a Continuous integration environment (such as [Jenkins](http://jenkins-ci.org)).
* *[soapui-maven-plugin-tester](soapui-maven-plugin-tester)* - A test pom.xml file used to test the *soapui-maven-plugin*.
 
## Build and run

### Prerequisites

* [OpenJDK 17](https://openjdk.java.net/projects/jdk/17/)
* [Maven (version 3.6.3 or later)](http://maven.apache.org/)
* [Git (version 1.8 or later)](http://git-scm.com)

### Get the source code for the first time

To get the source code, run `git clone https://github.com/SmartBear/soapui.git` in the folder where you want to clone the root folder of the SoapUI project.

### Build

* To build a SoapUI project, run `mvn clean install` in the root folder.
* To build an individual submodule, run `mvn clean install` in the root folder of the submodule you want to build.

### Run

To run SoapUI after it has been built, execute `mvn exec:java` in the root folder of the *soapui* submodule.

### Get the latest changes

To get the latest source code changes, clone the project by running `git pull` in the root directory of the SoapUI project or in the root directory of the submodule you want to update.

## Contribute

If you want to take a more active part in improving SoapUI, go to [SoapUI Developer's Corner](http://www.soapui.org/Developers-Corner/contribute-to-soapui.html) for more information.

### IDE support

As SoapUI is using a standard Maven 3 setup, building and running SoapUI from an IDE is usually very straight forward, as long as the IDE has good Maven support.

#### [IntelliJ IDEA](https://www.jetbrains.com/idea/)

**Open project**

1. Clone the project.
2. In the main menu, select **File > Open**.
3. Enter the path to the root folder of the SoapUI project.
4. Run `mvn compile` to generate necessary source files automatically.

**Run SoapUI**

After you have created the IDEA project, navigate to the `com.eviware.soapui.SoapUI` class, right-click and select **Run**.

**Get the latest changes**

Right-click on the root folder in the **Project** panel and select **Git > Repository > Pull**.

**Tip**

To get the code style settings used by the SoapUI team, select **File > Import Settings** and import the `intellij-codestyle.jar` file located in the root folder of the SoapUI project.

#### [Eclipse](https://www.eclipse.org/ide/)

**Open project**

1. Clone the project
2. In the main menu, select **File > Import**.
3. In the **Import** dialog, select **Maven > Existing Maven projects** and click **Next**.
4. In the **Root directory**, enter the path to the root folder of the SoapUI project and click **Finish**.

**Run SoapUI**

After you have created the Eclipse project, navigate to the `com.eviware.soapui.SoapUI` class, right-click it and select **Run as > Java application**.

**Get the latest changes**

1. Right-click on the root folder in the **Package explorer** panel.
2. Select **Team > Pull**.

## Documentation
To generate documentation ([JavaDoc](http://www.oracle.com/technetwork/java/javase/documentation/index-jsp-135444.html)), run `mvn javadoc:javadoc` in the root folder of the submodule you want to create documentation for. The documentation will be located in the `target/site/javadoc` folder after the Maven command is executed successfully. 

You can also get the latest information on SoapUI classes and methods [here](http://www.soapui.org/apidocs).

## Advanced Functionality

SoapUI Open Source offers basic functionality for API testing. For additional features, such as data-driven testing, coverage testing, groovy script debugging and others, try [SoapUI Pro](https://smartbear.com/product/ready-api/soapui/overview/).


## Additional resources

* [SoapUI community](https://community.smartbear.com/t5/SoapUI-Open-Source/bd-p/SoapUI_OS) - SmartBear's SoapUI Open Source community for discussing and participating in all things SoapUI.
* [SoapUI Groovy examples](https://github.com/SmartBear/soapui-groovy-examples) - This is a collection of SoapUI projects and Groovy scripts used to demonstrate the Groovy scripting capabilities in SoapUI.
* [Extending SoapUI](http://www.soapui.org/Developers-Corner/extending-soapui.html)
* [Custom factories](http://www.soapui.org/Developers-Corner/custom-factories.html)
* [Integrating with SoapUI](http://www.soapui.org/Developers-Corner/integrating-with-soapui.html)
* [Mastering SoapUI](https://www.packtpub.com/web-development/mastering-soapui) - Master the art of testing and automating your SOA using SoapUI
