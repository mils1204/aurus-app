// AURUS Póker para Windows.
// 1) Lee la dirección del servidor de config.json en GitHub (si no hay internet, usa la última guardada).
// 2) Si hay un EXE más nuevo, lo baja con una barra de actualización (estilo TLBB) y se abre solo.
// 3) Abre el póker en una ventana propia (Edge o Chrome en modo app, con su propio perfil):
//    así "Continuar con Google" funciona igual que en el navegador.
using System;
using System.Diagnostics;
using System.Drawing;
using System.IO;
using System.Net;
using System.Text;
using System.Text.RegularExpressions;
using System.Windows.Forms;

[assembly: System.Reflection.AssemblyTitle("AURUS Póker")]
[assembly: System.Reflection.AssemblyProduct("AURUS Póker")]
[assembly: System.Reflection.AssemblyVersion("2.0.0.0")]

static class AurusPoker
{
    const int MY_VERSION = 2;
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

    // Barra de actualización (estilo TLBB): ventanita AURUS con la barra dorada y el %; baja el EXE nuevo junto al
    // actual, y un .cmd lo cambia cuando este se cierra y lo vuelve a abrir. Sin internet: Reintentar u Omitir.
    static bool SelfUpdate(string url)
    {
        string me = Application.ExecutablePath, tmp = me + ".nuevo";
        bool ok = false;
        Application.EnableVisualStyles();
        var gold = Color.FromArgb(212, 175, 55);
        var f = new Form { FormBorderStyle = FormBorderStyle.None, StartPosition = FormStartPosition.CenterScreen, Size = new Size(460, 150),
            BackColor = Color.FromArgb(14, 11, 5), ShowInTaskbar = true, Text = "AURUS Póker", TopMost = true };
        try { f.Icon = Icon.ExtractAssociatedIcon(me); } catch { }
        var title = new Label { Text = "AURUS", ForeColor = Color.FromArgb(255, 217, 112), Font = new Font("Georgia", 18, FontStyle.Bold), AutoSize = true, Location = new Point(20, 14), BackColor = Color.Transparent };
        var what = new Label { Text = "Actualizando AURUS Póker…", ForeColor = Color.FromArgb(243, 227, 176), Font = new Font("Segoe UI", 10, FontStyle.Bold), AutoSize = true, Location = new Point(22, 52), BackColor = Color.Transparent };
        var pct = new Label { Text = "0 %", ForeColor = Color.FromArgb(255, 217, 112), Font = new Font("Segoe UI", 10, FontStyle.Bold), AutoSize = false, TextAlign = ContentAlignment.MiddleRight, Size = new Size(80, 20), Location = new Point(358, 52), BackColor = Color.Transparent };
        var sub = new Label { Text = "Bajando la versión nueva", ForeColor = Color.FromArgb(191, 174, 122), Font = new Font("Segoe UI", 8.5f), AutoSize = true, Location = new Point(22, 104), BackColor = Color.Transparent };
        double frac = 0;
        var bar = new Panel { Location = new Point(22, 80), Size = new Size(416, 14), BackColor = Color.Black };
        bar.Paint += (o, e) =>
        {
            var g = e.Graphics; g.SmoothingMode = System.Drawing.Drawing2D.SmoothingMode.AntiAlias;
            int w = (int)(bar.Width * frac);
            if (w > 2) using (var br = new System.Drawing.Drawing2D.LinearGradientBrush(new Rectangle(0, 0, Math.Max(w, 3), bar.Height), Color.FromArgb(138, 106, 22), Color.FromArgb(255, 217, 112), 0f)) g.FillRectangle(br, 0, 0, w, bar.Height);
            using (var pen = new Pen(Color.FromArgb(107, 85, 32))) g.DrawRectangle(pen, 0, 0, bar.Width - 1, bar.Height - 1);
        };
        var retry = new Button { Text = "Reintentar", Visible = false, FlatStyle = FlatStyle.Flat, BackColor = gold, ForeColor = Color.FromArgb(26, 18, 4), Font = new Font("Segoe UI", 9, FontStyle.Bold), Size = new Size(96, 28), Location = new Point(236, 112) };
        var skip = new Button { Text = "Omitir", Visible = false, FlatStyle = FlatStyle.Flat, BackColor = Color.FromArgb(40, 32, 14), ForeColor = Color.FromArgb(243, 227, 176), Font = new Font("Segoe UI", 9), Size = new Size(96, 28), Location = new Point(342, 112) };
        retry.FlatAppearance.BorderSize = 0; skip.FlatAppearance.BorderColor = gold;
        f.Paint += (o, e) => { using (var pen = new Pen(gold)) e.Graphics.DrawRectangle(pen, 0, 0, f.Width - 1, f.Height - 1); };
        f.Controls.AddRange(new Control[] { title, what, pct, bar, sub, retry, skip });
        // arrastrar la ventana
        Point drag = Point.Empty;
        f.MouseDown += (o, e) => drag = e.Location;
        f.MouseMove += (o, e) => { if (e.Button == MouseButtons.Left) f.Location = new Point(f.Left + e.X - drag.X, f.Top + e.Y - drag.Y); };

        var t0 = DateTime.UtcNow;
        WebClient wc = null;
        Action start = null;
        Func<long, string> mb = n => n >= 1048576 ? (n / 1048576.0).ToString("0.0").Replace('.', ',') + " MB" : Math.Max(1, n / 1024) + " KB";
        start = () =>
        {
            retry.Visible = skip.Visible = false; what.Text = "Actualizando AURUS Póker…"; frac = 0; bar.Invalidate(); t0 = DateTime.UtcNow;
            wc = new WebClient(); wc.Headers.Add("User-Agent", "AurusPoker-Windows/" + MY_VERSION);
            wc.DownloadProgressChanged += (o, e) =>
            {
                frac = e.TotalBytesToReceive > 0 ? (double)e.BytesReceived / e.TotalBytesToReceive : 0;
                pct.Text = e.TotalBytesToReceive > 0 ? e.ProgressPercentage + " %" : "";
                double sec = Math.Max(0.2, (DateTime.UtcNow - t0).TotalSeconds);
                sub.Text = mb(e.BytesReceived) + (e.TotalBytesToReceive > 0 ? " / " + mb(e.TotalBytesToReceive) : "") + " · " + mb((long)(e.BytesReceived / sec)) + "/s";
                bar.Invalidate();
            };
            wc.DownloadFileCompleted += (o, e) =>
            {
                if (e.Error == null && !e.Cancelled && File.Exists(tmp) && new FileInfo(tmp).Length >= 20000)
                {
                    frac = 1; bar.Invalidate(); pct.Text = "100 %"; what.Text = "¡Listo! Abriendo la versión nueva…";
                    ok = true;
                    var tm = new Timer { Interval = 700 }; tm.Tick += (a, b) => { tm.Stop(); f.Close(); }; tm.Start();
                }
                else
                {
                    try { File.Delete(tmp); } catch { }
                    what.Text = "Sin conexión"; pct.Text = ""; sub.Text = "No se pudo bajar la actualización";
                    retry.Visible = skip.Visible = true;
                }
            };
            wc.DownloadFileAsync(new Uri(url), tmp);
        };
        retry.Click += (o, e) => start();
        skip.Click += (o, e) => f.Close();
        f.Shown += (o, e) => start();
        Application.Run(f);
        if (!ok) return false;
        try
        {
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
        catch { return false; }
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
