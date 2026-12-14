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

        if (FindJava() == null)
        {
            ShowError("SoapUI needs Java 11 or later.\n\n" +
                      "Install a JDK or JRE and set the JAVA_HOME environment variable to it " +
                      "(or add its bin folder to the PATH), then start SoapUI again.");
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

    private static string FindJava()
    {
        string javaHome = Environment.GetEnvironmentVariable("JAVA_HOME");
        if (!string.IsNullOrEmpty(javaHome))
        {
            string javaw = Path.Combine(Path.Combine(javaHome.Trim('"'), "bin"), "javaw.exe");
            if (File.Exists(javaw))
            {
                return javaw;
            }
        }

        string path = Environment.GetEnvironmentVariable("PATH") ?? "";
        foreach (string dir in path.Split(';'))
        {
            if (dir.Trim().Length == 0)
            {
                continue;
            }
            try
            {
                string javaw = Path.Combine(dir.Trim().Trim('"'), "javaw.exe");
                if (File.Exists(javaw))
                {
                    return javaw;
                }
            }
            catch (ArgumentException)
            {
                // invalid characters in a PATH entry
            }
        }
        return null;
    }

    private static void ShowError(string message)
    {
        MessageBox.Show(message, "SoapUI", MessageBoxButtons.OK, MessageBoxIcon.Error);
    }
}
