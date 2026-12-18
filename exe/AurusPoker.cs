// AURUS Póker para Windows.
// 1) Lee la dirección del servidor de config.json en GitHub (si no hay internet, usa la última guardada).
// 2) Si hay un EXE más nuevo, avisa y se actualiza solo.
// 3) Abre el póker en una ventana propia (Edge o Chrome en modo app, con su propio perfil):
//    así "Continuar con Google" funciona igual que en el navegador.
using System;
using System.Diagnostics;
using System.IO;
using System.Net;
using System.Text;
using System.Text.RegularExpressions;
using System.Windows.Forms;

[assembly: System.Reflection.AssemblyTitle("AURUS Póker")]
[assembly: System.Reflection.AssemblyProduct("AURUS Póker")]
[assembly: System.Reflection.AssemblyVersion("1.0.0.0")]

static class AurusPoker
{
    const int MY_VERSION = 1;
    const string CONFIG_URL = "https://raw.githubusercontent.com/mils1204/aurus-app/main/config.json";
    const string DEFAULT_SERVER = "https://aurus-poker-production.up.railway.app/poker/";
    static readonly string Home = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "AurusPoker");

    [STAThread]
    static void Main()
    {
        try
        {
            Directory.CreateDirectory(Home);
            ServicePointManager.SecurityProtocol = (SecurityProtocolType)3072; // TLS 1.2
            string cfg = LoadConfig();
            string server = Str(cfg, "server");
            if (server == null || !server.StartsWith("https://")) server = DEFAULT_SERVER;

            int exeVer = Int(Section(cfg, "exe"), "version");
            string exeUrl = Str(Section(cfg, "exe"), "url");
            if (exeVer > MY_VERSION && exeUrl != null && exeUrl.StartsWith("https://") && SelfUpdate(exeUrl)) return;

            OpenWindow(server);
        }
        catch (Exception e)
        {
            MessageBox.Show("No se pudo abrir AURUS Póker:\n" + e.Message, "AURUS Póker", MessageBoxButtons.OK, MessageBoxIcon.Error);
        }
    }

    static string LoadConfig()
    {
        string cache = Path.Combine(Home, "config.json");
        try
        {
            var req = (HttpWebRequest)WebRequest.Create(CONFIG_URL + "?t=" + DateTime.UtcNow.Ticks);
            req.Timeout = 6000; req.ReadWriteTimeout = 6000; req.UserAgent = "AurusPoker-Windows/" + MY_VERSION;
            using (var r = req.GetResponse())
            using (var s = new StreamReader(r.GetResponseStream(), Encoding.UTF8))
            {
                string txt = s.ReadToEnd();
                if (Str(txt, "server") != null) { File.WriteAllText(cache, txt, Encoding.UTF8); return txt; }
            }
        }
        catch { }
        try { return File.ReadAllText(cache, Encoding.UTF8); } catch { }
        return "{}";
    }

    // Baja el EXE nuevo junto al actual, y un .cmd lo cambia cuando este se cierra y lo vuelve a abrir.
    static bool SelfUpdate(string url)
    {
        if (MessageBox.Show("Hay una versión nueva de AURUS Póker.\n¿Actualizar ahora? (tarda unos segundos)", "AURUS Póker",
            MessageBoxButtons.YesNo, MessageBoxIcon.Information) != DialogResult.Yes) return false;
        try
        {
            string me = Application.ExecutablePath;
            string tmp = me + ".nuevo";
            using (var wc = new WebClient()) { wc.Headers.Add("User-Agent", "AurusPoker-Windows/" + MY_VERSION); wc.DownloadFile(url, tmp); }
            if (new FileInfo(tmp).Length < 20000) throw new Exception("descarga incompleta");
            string cmd = Path.Combine(Path.GetTempPath(), "aurus-actualizar.cmd");
            File.WriteAllText(cmd,
                "@echo off\r\n" +
                "ping -n 3 127.0.0.1 >nul\r\n" +
                "move /y \"" + tmp + "\" \"" + me + "\" >nul\r\n" +
                "start \"\" \"" + me + "\"\r\n" +
                "del \"%~f0\"\r\n", Encoding.Default);
            Process.Start(new ProcessStartInfo("cmd.exe", "/c \"" + cmd + "\"") { WindowStyle = ProcessWindowStyle.Hidden, CreateNoWindow = true });
            return true;
        }
        catch (Exception e)
        {
            MessageBox.Show("No se pudo actualizar (" + e.Message + "). Se abre la versión actual.", "AURUS Póker");
            return false;
        }
    }

    static void OpenWindow(string url)
    {
        string browser = Find(
            @"%ProgramFiles(x86)%\Microsoft\Edge\Application\msedge.exe",
            @"%ProgramFiles%\Microsoft\Edge\Application\msedge.exe",
            @"%ProgramFiles%\Google\Chrome\Application\chrome.exe",
            @"%ProgramFiles(x86)%\Google\Chrome\Application\chrome.exe",
            @"%LocalAppData%\Google\Chrome\Application\chrome.exe");
        if (browser == null)
        {
            MessageBox.Show("Para jugar hace falta Microsoft Edge o Google Chrome. Se abre en tu navegador.", "AURUS Póker");
            Process.Start(url);
            return;
        }
        string profile = Path.Combine(Home, "perfil");
        string args = "--app=\"" + url + "\" --user-data-dir=\"" + profile + "\" --no-first-run --no-default-browser-check " +
                      "--disable-features=Translate --window-size=1280,800 --lang=es";
        Process.Start(new ProcessStartInfo(browser, args) { UseShellExecute = false });
    }

    static string Find(params string[] paths)
    {
        foreach (var p in paths) { string f = Environment.ExpandEnvironmentVariables(p); if (File.Exists(f)) return f; }
        return null;
    }

    // Lector mínimo del config.json (solo textos y números simples).
    static string Section(string json, string key)
    {
        var m = Regex.Match(json ?? "", "\"" + key + "\"\\s*:\\s*\\{([^}]*)\\}");
        return m.Success ? m.Groups[1].Value : "";
    }
    static string Str(string json, string key)
    {
        var m = Regex.Match(json ?? "", "\"" + key + "\"\\s*:\\s*\"([^\"]*)\"");
        return m.Success ? m.Groups[1].Value : null;
    }
    static int Int(string json, string key)
    {
        var m = Regex.Match(json ?? "", "\"" + key + "\"\\s*:\\s*(\\d+)");
        return m.Success ? int.Parse(m.Groups[1].Value) : 0;
    }
}
