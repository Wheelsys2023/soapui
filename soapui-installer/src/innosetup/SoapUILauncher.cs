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

// Windows launcher for SoapUI: runs bin\soapui.bat without showing a console window.
// Built by build-windows-installer.ps1 with the .NET Framework C# compiler (csc /target:winexe).

using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Text;
using System.Windows.Forms;

internal static class SoapUILauncher
{
    [STAThread]
    private static int Main(string[] args)
    {
        string binDir = AppDomain.CurrentDomain.BaseDirectory;
        string script = Path.Combine(binDir, "soapui.bat");

        if (!File.Exists(script))
        {
            ShowError("Could not find " + script);
            return 1;
        }

        string javaHome = FindJavaHome();
        if (javaHome == null)
        {
            ShowError("SoapUI needs Java " + MinJavaVersion + " or later, but it was not found.\n\n" +
                      "Install Java 11 (for example the Microsoft Build of OpenJDK from https://learn.microsoft.com/java/openjdk/download) and start SoapUI again. " +
                      "Running the SoapUI setup again offers to install it for you.");
            return 1;
        }

        StringBuilder arguments = new StringBuilder("/c \"\"" + script + "\"");
        foreach (string arg in args)
        {
            arguments.Append(" \"").Append(arg.Replace("\"", "")).Append("\"");
        }
        arguments.Append("\"");

        ProcessStartInfo startInfo = new ProcessStartInfo("cmd.exe", arguments.ToString());
        startInfo.WorkingDirectory = binDir;
        startInfo.UseShellExecute = false;
        startInfo.CreateNoWindow = true;
        startInfo.WindowStyle = ProcessWindowStyle.Hidden;
        // soapui.bat uses JAVA_HOME - point it to the Java that was found
        startInfo.EnvironmentVariables["JAVA_HOME"] = javaHome;

        try
        {
            Process.Start(startInfo);
        }
        catch (Exception e)
        {
            ShowError("Failed to start SoapUI: " + e.Message);
            return 1;
        }
        return 0;
    }

    private const int MinJavaVersion = 11;

    /// <summary>
    /// Finds a Java 11 or later installation: JAVA_HOME (also the value in the registry, which is newer than the
    /// environment of this process right after Java was installed), the PATH, and the usual install folders.
    /// </summary>
    private static string FindJavaHome()
    {
        List<string> candidates = new List<string>();
        candidates.Add(Environment.GetEnvironmentVariable("JAVA_HOME"));
        candidates.Add(Environment.GetEnvironmentVariable("JAVA_HOME", EnvironmentVariableTarget.User));
        candidates.Add(Environment.GetEnvironmentVariable("JAVA_HOME", EnvironmentVariableTarget.Machine));

        string path = Environment.GetEnvironmentVariable("PATH") ?? "";
        foreach (string dir in path.Split(';'))
        {
            try
            {
                string trimmed = dir.Trim().Trim('"');
                if (trimmed.Length > 0 && File.Exists(Path.Combine(trimmed, "javaw.exe")))
                {
                    candidates.Add(Path.GetDirectoryName(trimmed.TrimEnd('\\')));
                }
            }
            catch (ArgumentException)
            {
                // invalid characters in a PATH entry
            }
        }

        string programFiles = Environment.GetEnvironmentVariable("ProgramW6432");
        if (string.IsNullOrEmpty(programFiles))
        {
            programFiles = Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles);
        }
        foreach (string vendor in new string[] { "Eclipse Adoptium", "Microsoft", "Java", "Zulu", "BellSoft", "Amazon Corretto", "OpenJDK" })
        {
            string vendorDir = Path.Combine(programFiles, vendor);
            if (Directory.Exists(vendorDir))
            {
                string[] dirs = Directory.GetDirectories(vendorDir);
                Array.Sort(dirs);
                Array.Reverse(dirs); // newest version first
                candidates.AddRange(dirs);
            }
        }

        foreach (string candidate in candidates)
        {
            if (string.IsNullOrEmpty(candidate))
            {
                continue;
            }
            string home = candidate.Trim().Trim('"');
            try
            {
                if (File.Exists(Path.Combine(Path.Combine(home, "bin"), "javaw.exe")) && GetJavaMajorVersion(home) >= MinJavaVersion)
                {
                    return home;
                }
            }
            catch (ArgumentException)
            {
                // invalid path
            }
        }
        return null;
    }

    /// <summary>major version from the "release" file: 8 for 1.8.0_302, 17 for 17.0.9, 0 if unknown</summary>
    private static int GetJavaMajorVersion(string javaHome)
    {
        string release = Path.Combine(javaHome, "release");
        if (!File.Exists(release))
        {
            return 0;
        }
        foreach (string line in File.ReadAllLines(release))
        {
            if (!line.StartsWith("JAVA_VERSION="))
            {
                continue;
            }
            string version = line.Substring("JAVA_VERSION=".Length).Trim().Trim('"');
            if (version.StartsWith("1."))
            {
                version = version.Substring(2);
            }
            int end = version.IndexOfAny(new char[] { '.', '_', '-', '+' });
            if (end > 0)
            {
                version = version.Substring(0, end);
            }
            int major;
            return int.TryParse(version, out major) ? major : 0;
        }
        return 0;
    }

    private static void ShowError(string message)
    {
        MessageBox.Show(message, "SoapUI", MessageBoxButtons.OK, MessageBoxIcon.Error);
    }
}
