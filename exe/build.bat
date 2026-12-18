@echo off
cd /d "%~dp0"
C:\Windows\Microsoft.NET\Framework64\v4.0.30319\csc.exe /nologo /codepage:65001 /target:winexe /optimize+ /win32icon:icon.ico /r:System.Windows.Forms.dll /r:System.Drawing.dll /out:AurusPoker.exe AurusPoker.cs
