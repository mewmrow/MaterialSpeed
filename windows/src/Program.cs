using System;
using System.Threading;
using System.Windows;

namespace MaterialSpeed
{
    public static class Program
    {
        [STAThread]
        public static int Main(string[] args)
        {
            bool headless = false;
            string bindIp = "0.0.0.0";
            int port = 8989;

            if (args != null)
            {
                for (int i = 0; i < args.Length; i++)
                {
                    string a = args[i];
                    if (a == "--headless") headless = true;
                    else if ((a == "--bind" || a == "-b") && i + 1 < args.Length) bindIp = args[++i];
                    else if ((a == "--port" || a == "-p") && i + 1 < args.Length)
                    {
                        int p;
                        if (int.TryParse(args[++i], out p)) port = p;
                    }
                }
            }

            if (headless)
            {
                using (var srv = new SpeedHttpServer())
                {
                    srv.Start(bindIp, port);
                    Console.WriteLine("MaterialSpeed listening on " + bindIp + ":" + port);
                    var quit = new ManualResetEventSlim(false);
                    Console.CancelKeyPress += (s, e) => { e.Cancel = true; quit.Set(); };
                    quit.Wait();
                }
                return 0;
            }

            var app = new Application();
            app.ShutdownMode = ShutdownMode.OnMainWindowClose;
            app.Run(new MainWindow());
            return 0;
        }
    }
}
