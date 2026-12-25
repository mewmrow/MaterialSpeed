using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Globalization;
using System.IO;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Security;
using System.Net.Sockets;
using System.Reflection;
using System.Security.Authentication;
using System.Security.Cryptography.X509Certificates;
using System.Text;
using System.Threading;
using System.Threading.Tasks;

namespace MaterialSpeed
{
    public class BindOption
    {
        public string Ip { get; set; }
        public string Label { get; set; }
        public bool IsAll { get; set; }
        public override string ToString() { return Label; }
    }

    public class ServerConfig
    {
        public volatile string Palette = "violet";
        public volatile string PageTitle = "MaterialSpeed";
        public volatile string ServerBadge = "";
        public volatile string DefaultUnit = "mbps";
        public volatile int Streams = 8;
        public volatile int Duration = 10;
        public volatile int DlChunkMb = 32;
    }

    public class TestResultRecord
    {
        public DateTime Timestamp { get; set; }
        public string ClientIp { get; set; }
        public double DownloadMbps { get; set; }
        public double UploadMbps { get; set; }
        public double PingMs { get; set; }
        public double JitterMs { get; set; }
    }

    public static class NetworkHelper
    {
        public static List<BindOption> GetBindOptions()
        {
            var list = new List<BindOption>();
            list.Add(new BindOption
            {
                Ip = "0.0.0.0",
                Label = "0.0.0.0  ·  All interfaces",
                IsAll = true
            });

            var seen = new HashSet<string>();
            try
            {
                foreach (NetworkInterface nic in NetworkInterface.GetAllNetworkInterfaces())
                {
                    if (nic.OperationalStatus != OperationalStatus.Up) continue;
                    if (nic.NetworkInterfaceType == NetworkInterfaceType.Loopback) continue;
                    foreach (UnicastIPAddressInformation uni in nic.GetIPProperties().UnicastAddresses)
                    {
                        if (uni.Address.AddressFamily != AddressFamily.InterNetwork) continue;
                        string ip = uni.Address.ToString();
                        if (ip.StartsWith("169.254.") || seen.Contains(ip)) continue;
                        seen.Add(ip);
                        list.Add(new BindOption
                        {
                            Ip = ip,
                            Label = string.Format("{0}  ·  {1}", ip, nic.Name),
                            IsAll = false
                        });
                    }
                }
            }
            catch { }

            list.Add(new BindOption
            {
                Ip = "127.0.0.1",
                Label = "127.0.0.1  ·  Loopback only",
                IsAll = false
            });

            return list;
        }

        public static List<string> GetReachableUrls(string bindIp, int port)
        {
            var urls = new List<string>();
            if (string.IsNullOrEmpty(bindIp) || bindIp == "0.0.0.0")
            {
                foreach (var opt in GetBindOptions())
                {
                    if (!opt.IsAll && opt.Ip != "127.0.0.1")
                        urls.Add(string.Format("http://{0}:{1}", opt.Ip, port));
                }
                urls.Add(string.Format("http://127.0.0.1:{0}", port));
            }
            else
            {
                urls.Add(string.Format("http://{0}:{1}", bindIp, port));
            }
            return urls;
        }
    }

    public class SpeedHttpServer : IDisposable
    {
        private const int RandomBufferSize = 4 * 1024 * 1024;
        private const int IoChunkSize = 512 * 1024;
        private const long MaxDownloadBytes = 1024L * 1024 * 1024;
        private const int StatsFlushBytes = 4 * 1024 * 1024;

        private readonly byte[] _randomPayload;
        private readonly byte[] _indexHtml;
        private readonly byte[] _stylesCss;
        private readonly byte[] _appJs;
        private readonly byte[] _faviconSvg;
        private readonly string _hostname;
        private readonly object _resultsLock = new object();
        private readonly List<TestResultRecord> _recentTests = new List<TestResultRecord>();

        private TcpListener _listener;
        private CancellationTokenSource _cts;
        private X509Certificate2 _tlsCert;
        private int _running;

        public void SetTlsCertificate(string pfxPath, string password)
        {
            _tlsCert = string.IsNullOrEmpty(pfxPath) ? null : new X509Certificate2(pfxPath, password ?? "");
        }

        private long _totalTxBytes;
        private long _totalRxBytes;
        private int _activeConnections;

        public ServerConfig Config { get; private set; }
        public string BindIp { get; private set; }
        public int Port { get; private set; }
        public bool IsRunning { get { return Interlocked.CompareExchange(ref _running, 0, 0) == 1; } }

        public long TotalTxBytes { get { return Interlocked.Read(ref _totalTxBytes); } }
        public long TotalRxBytes { get { return Interlocked.Read(ref _totalRxBytes); } }
        public int ActiveConnections { get { return Interlocked.CompareExchange(ref _activeConnections, 0, 0); } }

        public event Action<string> OnLog;
        public event Action<TestResultRecord> OnTestResult;

        public SpeedHttpServer()
        {
            ThreadPool.SetMinThreads(64, 64);
            Config = new ServerConfig();
            _hostname = Environment.MachineName;

            _randomPayload = new byte[RandomBufferSize];
            ulong x = 0x9E3779B97F4A7C15UL ^ (ulong)DateTime.UtcNow.Ticks;
            for (int i = 0; i < _randomPayload.Length; i += 8)
            {
                x ^= x >> 12;
                x ^= x << 25;
                x ^= x >> 27;
                ulong v = x * 0x2545F4914F6CDD1DUL;
                _randomPayload[i] = (byte)v;
                _randomPayload[i + 1] = (byte)(v >> 8);
                _randomPayload[i + 2] = (byte)(v >> 16);
                _randomPayload[i + 3] = (byte)(v >> 24);
                _randomPayload[i + 4] = (byte)(v >> 32);
                _randomPayload[i + 5] = (byte)(v >> 40);
                _randomPayload[i + 6] = (byte)(v >> 48);
                _randomPayload[i + 7] = (byte)(v >> 56);
            }

            _indexHtml = LoadEmbedded("index.html");
            _stylesCss = LoadEmbedded("styles.css");
            _appJs = LoadEmbedded("app.js");
            _faviconSvg = LoadEmbedded("favicon.svg");
        }

        public List<TestResultRecord> GetRecentTests()
        {
            lock (_resultsLock)
            {
                return new List<TestResultRecord>(_recentTests);
            }
        }

        public void ClearRecentTests()
        {
            lock (_resultsLock)
            {
                _recentTests.Clear();
            }
        }

        private static byte[] LoadEmbedded(string fileName)
        {
            Assembly asm = Assembly.GetExecutingAssembly();
            foreach (string n in asm.GetManifestResourceNames())
            {
                if (n.Equals(fileName, StringComparison.OrdinalIgnoreCase) ||
                    n.EndsWith("." + fileName, StringComparison.OrdinalIgnoreCase))
                {
                    using (Stream s = asm.GetManifestResourceStream(n))
                    using (MemoryStream ms = new MemoryStream())
                    {
                        s.CopyTo(ms);
                        return ms.ToArray();
                    }
                }
            }
            return Encoding.UTF8.GetBytes("Missing resource: " + fileName);
        }

        private void Log(string msg)
        {
            Action<string> h = OnLog;
            if (h != null)
            {
                try { h(string.Format("[{0:HH:mm:ss}] {1}", DateTime.Now, msg)); }
                catch { }
            }
        }

        public void Start(string bindIp, int port)
        {
            Stop();

            bool wantAll = string.IsNullOrEmpty(bindIp) || bindIp == "0.0.0.0" || bindIp == "::";
            TcpListener listener = null;
            if (wantAll)
            {
                try
                {
                    listener = new TcpListener(IPAddress.IPv6Any, port);
                    listener.Server.DualMode = true;
                    listener.Server.SetSocketOption(SocketOptionLevel.Socket, SocketOptionName.ReuseAddress, true);
                    listener.Start(256);
                }
                catch
                {
                    try { if (listener != null) listener.Stop(); } catch { }
                    listener = null;
                }
            }
            if (listener == null)
            {
                IPAddress addr = wantAll ? IPAddress.Any : IPAddress.Parse(bindIp);
                listener = new TcpListener(addr, port);
                listener.Server.SetSocketOption(SocketOptionLevel.Socket, SocketOptionName.ReuseAddress, true);
                listener.Start(256);
            }

            _listener = listener;
            BindIp = wantAll ? "0.0.0.0" : bindIp;
            Port = port;
            _cts = new CancellationTokenSource();
            Interlocked.Exchange(ref _running, 1);

            Log(string.Format("Listening on {0}:{1}", BindIp, Port));
            Task unused = Task.Run(() => AcceptLoop(_listener, _cts.Token));
        }

        public void Stop()
        {
            if (Interlocked.Exchange(ref _running, 0) == 0 && _listener == null) return;
            try { if (_cts != null) _cts.Cancel(); } catch { }
            try { if (_listener != null) _listener.Stop(); } catch { }
            _listener = null;
            Log("Server stopped");
        }

        private async Task AcceptLoop(TcpListener listener, CancellationToken token)
        {
            while (!token.IsCancellationRequested)
            {
                TcpClient client = null;
                try { client = await listener.AcceptTcpClientAsync().ConfigureAwait(false); }
                catch
                {
                    if (token.IsCancellationRequested) break;
                    continue;
                }
                TcpClient accepted = client;
                Task unused = Task.Run(() => HandleClient(accepted, token));
            }
        }

        private void HandleClient(TcpClient client, CancellationToken token)
        {
            Interlocked.Increment(ref _activeConnections);
            string remoteIp = "unknown";
            try
            {
                var ep = client.Client.RemoteEndPoint as IPEndPoint;
                if (ep != null)
                {
                    IPAddress rem = ep.Address.IsIPv4MappedToIPv6 ? ep.Address.MapToIPv4() : ep.Address;
                    remoteIp = rem.ToString();
                }

                client.NoDelay = true;
                client.SendBufferSize = 2 * 1024 * 1024;
                client.ReceiveBufferSize = 2 * 1024 * 1024;
                client.SendTimeout = 15000;
                client.ReceiveTimeout = 15000;

                using (client)
                using (NetworkStream rawStream = client.GetStream())
                {
                    Stream stream = rawStream;
                    SslStream sslStream = null;
                    if (_tlsCert != null)
                    {
                        sslStream = new SslStream(rawStream, false);
                        sslStream.AuthenticateAsServer(_tlsCert, false, SslProtocols.Tls12 | (SslProtocols)12288 /*Tls13*/, false);
                        stream = sslStream;
                    }
                    try
                    {
                    byte[] headerBuf = new byte[16 * 1024];
                    byte[] discardBuf = null;
                    int bufferedLen = 0;
                    int bufferedOff = 0;

                    while (!token.IsCancellationRequested && client.Connected)
                    {
                        int headerEnd = -1;
                        while (headerEnd < 0)
                        {
                            headerEnd = FindHeaderEnd(headerBuf, bufferedOff, bufferedLen);
                            if (headerEnd >= 0) break;

                            if (bufferedOff > 0)
                            {
                                Buffer.BlockCopy(headerBuf, bufferedOff, headerBuf, 0, bufferedLen);
                                bufferedOff = 0;
                            }
                            if (bufferedLen >= headerBuf.Length)
                            {
                                SendSimple(stream, 431, "Header Too Large", "text/plain", new byte[0], false);
                                return;
                            }
                            int read = stream.Read(headerBuf, bufferedLen, headerBuf.Length - bufferedLen);
                            if (read <= 0) return;
                            bufferedLen += read;
                        }

                        int reqHeaderBytes = (headerEnd - bufferedOff) + 4;
                        string headerText = Encoding.ASCII.GetString(headerBuf, bufferedOff, headerEnd - bufferedOff);
                        bufferedOff += reqHeaderBytes;
                        bufferedLen -= reqHeaderBytes;

                        string[] lines = headerText.Split(new[] { "\r\n" }, StringSplitOptions.None);
                        if (lines.Length == 0) return;
                        string[] reqParts = lines[0].Split(' ');
                        if (reqParts.Length < 2) return;

                        string method = reqParts[0].ToUpperInvariant();
                        bool isHead = method == "HEAD";
                        string rawUrl = reqParts[1];
                        int schemeIdx = rawUrl.IndexOf("://", StringComparison.Ordinal);
                        if (schemeIdx > 0)
                        {
                            int slashIdx = rawUrl.IndexOf('/', schemeIdx + 3);
                            rawUrl = slashIdx >= 0 ? rawUrl.Substring(slashIdx) : "/";
                        }
                        string path = rawUrl;
                        string query = "";
                        int qIdx = rawUrl.IndexOf('?');
                        if (qIdx >= 0)
                        {
                            path = rawUrl.Substring(0, qIdx);
                            query = rawUrl.Substring(qIdx + 1);
                        }

                        long contentLength = 0;
                        bool isChunked = false;
                        bool expectContinue = false;
                        bool keepAlive = !(reqParts.Length >= 3 && reqParts[2].StartsWith("HTTP/1.0", StringComparison.OrdinalIgnoreCase));
                        string realIp = remoteIp;
                        bool hasCfIp = false, hasRealIp = false;

                        for (int i = 1; i < lines.Length; i++)
                        {
                            int colon = lines[i].IndexOf(':');
                            if (colon <= 0) continue;
                            string k = lines[i].Substring(0, colon).Trim().ToLowerInvariant();
                            string v = lines[i].Substring(colon + 1).Trim();
                            if (k == "content-length") { long p; if (long.TryParse(v, out p)) contentLength = p; }
                            else if (k == "transfer-encoding" && v.IndexOf("chunked", StringComparison.OrdinalIgnoreCase) >= 0) isChunked = true;
                            else if (k == "expect" && v.IndexOf("100-continue", StringComparison.OrdinalIgnoreCase) >= 0) expectContinue = true;
                            else if (k == "connection")
                            {
                                if (v.IndexOf("close", StringComparison.OrdinalIgnoreCase) >= 0) keepAlive = false;
                                else if (v.IndexOf("keep-alive", StringComparison.OrdinalIgnoreCase) >= 0) keepAlive = true;
                            }
                            else if (k == "cf-connecting-ip" && v.Length > 0) { realIp = v; hasCfIp = true; }
                            else if (!hasCfIp && k == "x-real-ip" && v.Length > 0) { realIp = v; hasRealIp = true; }
                            else if (!hasCfIp && !hasRealIp && k == "x-forwarded-for" && v.Length > 0)
                            {
                                int comma = v.IndexOf(',');
                                realIp = (comma >= 0 ? v.Substring(0, comma) : v).Trim();
                            }
                        }

                        if (method == "OPTIONS")
                        {
                            byte[] opt = Encoding.ASCII.GetBytes(
                                "HTTP/1.1 204 No Content\r\n" +
                                "Access-Control-Allow-Origin: *\r\n" +
                                "Access-Control-Allow-Methods: GET, POST, HEAD, OPTIONS\r\n" +
                                "Access-Control-Allow-Headers: *\r\n" +
                                "Content-Length: 0\r\n" +
                                "Connection: keep-alive\r\n\r\n");
                            stream.Write(opt, 0, opt.Length);
                            continue;
                        }

                        if (path == "/api/ping")
                        {
                            byte[] resp = Encoding.ASCII.GetBytes(
                                "HTTP/1.1 200 OK\r\n" +
                                "Content-Type: text/plain\r\n" +
                                "Cache-Control: no-store\r\n" +
                                "Access-Control-Allow-Origin: *\r\n" +
                                "Content-Length: 2\r\n" +
                                "Connection: keep-alive\r\n\r\nok");
                            stream.Write(resp, 0, resp.Length);
                            if (!keepAlive) return;
                            continue;
                        }

                        if (path == "/api/config" || path == "/api/info")
                        {
                            string title = string.IsNullOrWhiteSpace(Config.PageTitle) ? "MaterialSpeed" : Config.PageTitle.Trim();
                            string badge = string.IsNullOrWhiteSpace(Config.ServerBadge)
                                ? ("Windows \u00B7 " + _hostname)
                                : Config.ServerBadge.Trim();
                            string json = string.Format(
                                "{{\"name\":\"MaterialSpeed\",\"version\":\"1.0.4\",\"platform\":\"Windows\",\"hostname\":\"{0}\",\"bind\":\"{1}\",\"port\":{2},\"palette\":\"{3}\",\"title\":\"{4}\",\"badge\":\"{5}\",\"defaultUnit\":\"{6}\",\"streams\":{7},\"duration\":{8},\"dlChunkMb\":{9}}}",
                                EscapeJson(_hostname), EscapeJson(BindIp), Port,
                                EscapeJson(Config.Palette), EscapeJson(title), EscapeJson(badge),
                                EscapeJson(Config.DefaultUnit),
                                Config.Streams, Config.Duration, Config.DlChunkMb);
                            SendSimple(stream, 200, "OK", "application/json; charset=utf-8", Encoding.UTF8.GetBytes(json), keepAlive);
                            if (!keepAlive) return;
                            continue;
                        }

                        if (path == "/api/result" && method == "POST")
                        {
                            int len = (int)Math.Min(Math.Max(0, contentLength), 4096);
                            byte[] bodyBytes = new byte[len];
                            int got = 0;
                            if (bufferedLen > 0 && len > 0)
                            {
                                int take = Math.Min(bufferedLen, len);
                                Buffer.BlockCopy(headerBuf, bufferedOff, bodyBytes, 0, take);
                                bufferedOff += take;
                                bufferedLen -= take;
                                got += take;
                            }
                            while (got < len)
                            {
                                int n = stream.Read(bodyBytes, got, len - got);
                                if (n <= 0) break;
                                got += n;
                            }

                            string form = Encoding.UTF8.GetString(bodyBytes, 0, got);
                            var rec = new TestResultRecord
                            {
                                Timestamp = DateTime.Now,
                                ClientIp = realIp,
                                DownloadMbps = ParseFormDouble(form, "dl"),
                                UploadMbps = ParseFormDouble(form, "ul"),
                                PingMs = ParseFormDouble(form, "ping"),
                                JitterMs = ParseFormDouble(form, "jitter")
                            };

                            lock (_resultsLock)
                            {
                                _recentTests.Insert(0, rec);
                                if (_recentTests.Count > 30) _recentTests.RemoveAt(_recentTests.Count - 1);
                            }

                            Action<TestResultRecord> rh = OnTestResult;
                            if (rh != null)
                            {
                                try { rh(rec); } catch { }
                            }
                            Log(string.Format("Test {0}: DL {1:F1} / UL {2:F1} Mbps, Ping {3:F1} ms", rec.ClientIp, rec.DownloadMbps, rec.UploadMbps, rec.PingMs));
                            SendSimple(stream, 200, "OK", "application/json", Encoding.ASCII.GetBytes("{\"ok\":true}"), keepAlive);
                            if (!keepAlive) return;
                            continue;
                        }

                        if (path == "/api/download")
                        {
                            long size = ParseQueryLong(query, "size", 32L * 1024 * 1024);
                            if (size < 1024) size = 1024;
                            if (size > MaxDownloadBytes) size = MaxDownloadBytes;

                            string hdr = string.Format(
                                "HTTP/1.1 200 OK\r\n" +
                                "Content-Type: application/octet-stream\r\n" +
                                "Content-Length: {0}\r\n" +
                                "Cache-Control: no-store, no-cache, must-revalidate, no-transform\r\n" +
                                "Pragma: no-cache\r\n" +
                                "X-Accel-Buffering: no\r\n" +
                                "Content-Encoding: identity\r\n" +
                                "Access-Control-Allow-Origin: *\r\n" +
                                "Connection: {1}\r\n\r\n",
                                size, keepAlive ? "keep-alive" : "close");
                            byte[] hdrBytes = Encoding.ASCII.GetBytes(hdr);
                            stream.Write(hdrBytes, 0, hdrBytes.Length);
                            if (isHead) { if (!keepAlive) return; continue; }

                            long rem = size;
                            int off = 0;
                            long pendingTx = 0;
                            try
                            {
                                while (rem > 0 && !token.IsCancellationRequested)
                                {
                                    int toWrite = (int)Math.Min(IoChunkSize, rem);
                                    if (off + toWrite > _randomPayload.Length) off = 0;
                                    stream.Write(_randomPayload, off, toWrite);
                                    pendingTx += toWrite;
                                    if (pendingTx >= StatsFlushBytes)
                                    {
                                        Interlocked.Add(ref _totalTxBytes, pendingTx);
                                        pendingTx = 0;
                                    }
                                    rem -= toWrite;
                                    off += toWrite;
                                }
                            }
                            finally
                            {
                                if (pendingTx > 0) Interlocked.Add(ref _totalTxBytes, pendingTx);
                            }
                            if (!keepAlive) return;
                            continue;
                        }

                        if (path == "/api/upload" && method == "POST")
                        {
                            if (expectContinue)
                            {
                                byte[] cont = Encoding.ASCII.GetBytes("HTTP/1.1 100 Continue\r\n\r\n");
                                stream.Write(cont, 0, cont.Length);
                            }

                            if (discardBuf == null) discardBuf = new byte[IoChunkSize];
                            Stopwatch sw = Stopwatch.StartNew();
                            long received = 0;

                            if (isChunked)
                            {
                                received = DrainChunked(stream, headerBuf, ref bufferedOff, ref bufferedLen, discardBuf, token);
                            }
                            else
                            {
                                if (bufferedLen > 0 && contentLength > 0)
                                {
                                    int take = (int)Math.Min(bufferedLen, contentLength);
                                    bufferedOff += take;
                                    bufferedLen -= take;
                                    received += take;
                                    Interlocked.Add(ref _totalRxBytes, take);
                                }
                                long rem = contentLength - received;
                                long pendingRx = 0;
                                try
                                {
                                    while (rem > 0 && !token.IsCancellationRequested)
                                    {
                                        int want = (int)Math.Min(discardBuf.Length, rem);
                                        int n = stream.Read(discardBuf, 0, want);
                                        if (n <= 0) return;
                                        received += n;
                                        rem -= n;
                                        pendingRx += n;
                                        if (pendingRx >= StatsFlushBytes)
                                        {
                                            Interlocked.Add(ref _totalRxBytes, pendingRx);
                                            pendingRx = 0;
                                        }
                                    }
                                }
                                finally
                                {
                                    if (pendingRx > 0) Interlocked.Add(ref _totalRxBytes, pendingRx);
                                }
                            }
                            sw.Stop();
                            string respJson = string.Format("{{\"received\":{0},\"elapsedMs\":{1}}}", received, sw.ElapsedMilliseconds);
                            SendSimple(stream, 200, "OK", "application/json", Encoding.ASCII.GetBytes(respJson), keepAlive);
                            if (!keepAlive) return;
                            continue;
                        }

                        if (path == "/" || path == "/index.html")
                        {
                            SendSimple(stream, 200, "OK", "text/html; charset=utf-8", _indexHtml, keepAlive);
                            if (!keepAlive) return;
                            continue;
                        }
                        if (path == "/styles.css")
                        {
                            SendSimple(stream, 200, "OK", "text/css; charset=utf-8", _stylesCss, keepAlive);
                            if (!keepAlive) return;
                            continue;
                        }
                        if (path == "/app.js")
                        {
                            SendSimple(stream, 200, "OK", "application/javascript; charset=utf-8", _appJs, keepAlive);
                            if (!keepAlive) return;
                            continue;
                        }
                        if (path == "/favicon.svg")
                        {
                            SendSimple(stream, 200, "OK", "image/svg+xml", _faviconSvg, keepAlive);
                            if (!keepAlive) return;
                            continue;
                        }
                        if (path == "/favicon.ico")
                        {
                            SendSimple(stream, 204, "No Content", "image/x-icon", new byte[0], keepAlive);
                            if (!keepAlive) return;
                            continue;
                        }

                        SendSimple(stream, 404, "Not Found", "text/plain", Encoding.ASCII.GetBytes("Not Found"), keepAlive);
                        if (!keepAlive) return;
                    }
                    }
                    finally
                    {
                        if (sslStream != null) { try { sslStream.Dispose(); } catch { } }
                    }
                }
            }
            catch { }
            finally
            {
                Interlocked.Decrement(ref _activeConnections);
            }
        }

        private static int ReadByteBuffered(Stream stream, byte[] headerBuf, ref int bufferedOff, ref int bufferedLen)
        {
            if (bufferedLen > 0)
            {
                byte b = headerBuf[bufferedOff++];
                bufferedLen--;
                return b;
            }
            int n = stream.Read(headerBuf, 0, headerBuf.Length);
            if (n <= 0) return -1;
            bufferedOff = 1;
            bufferedLen = n - 1;
            return headerBuf[0];
        }

        private long DrainChunked(Stream stream, byte[] headerBuf, ref int bufferedOff, ref int bufferedLen, byte[] discardBuf, CancellationToken token)
        {
            long total = 0;
            while (!token.IsCancellationRequested)
            {
                StringBuilder sb = new StringBuilder();
                int prev = -1;
                while (true)
                {
                    int b = ReadByteBuffered(stream, headerBuf, ref bufferedOff, ref bufferedLen);
                    if (b < 0) return total;
                    if (prev == '\r' && b == '\n') break;
                    if (b != '\r') sb.Append((char)b);
                    prev = b;
                }
                string hex = sb.ToString().Trim();
                int semi = hex.IndexOf(';');
                if (semi >= 0) hex = hex.Substring(0, semi);
                int chunkSize;
                if (!int.TryParse(hex, NumberStyles.HexNumber, null, out chunkSize)) return total;
                if (chunkSize == 0)
                {
                    ReadByteBuffered(stream, headerBuf, ref bufferedOff, ref bufferedLen);
                    ReadByteBuffered(stream, headerBuf, ref bufferedOff, ref bufferedLen);
                    return total;
                }
                int rem = chunkSize;
                if (bufferedLen > 0)
                {
                    int take = Math.Min(bufferedLen, rem);
                    bufferedOff += take;
                    bufferedLen -= take;
                    rem -= take;
                    total += take;
                    Interlocked.Add(ref _totalRxBytes, take);
                }
                while (rem > 0 && !token.IsCancellationRequested)
                {
                    int want = Math.Min(discardBuf.Length, rem);
                    int n = stream.Read(discardBuf, 0, want);
                    if (n <= 0) return total;
                    rem -= n;
                    total += n;
                    Interlocked.Add(ref _totalRxBytes, n);
                }
                ReadByteBuffered(stream, headerBuf, ref bufferedOff, ref bufferedLen);
                ReadByteBuffered(stream, headerBuf, ref bufferedOff, ref bufferedLen);
            }
            return total;
        }

        private static int FindHeaderEnd(byte[] buf, int offset, int count)
        {
            int end = offset + count - 3;
            for (int i = offset; i < end; i++)
            {
                if (buf[i] == '\r' && buf[i + 1] == '\n' && buf[i + 2] == '\r' && buf[i + 3] == '\n')
                    return i;
            }
            return -1;
        }

        private static long ParseQueryLong(string query, string key, long defVal)
        {
            if (string.IsNullOrEmpty(query)) return defVal;
            foreach (string p in query.Split('&'))
            {
                int eq = p.IndexOf('=');
                if (eq > 0 && p.Substring(0, eq).Equals(key, StringComparison.OrdinalIgnoreCase))
                {
                    long v;
                    if (long.TryParse(p.Substring(eq + 1), out v)) return v;
                }
            }
            return defVal;
        }

        private static double ParseFormDouble(string form, string key)
        {
            if (string.IsNullOrEmpty(form)) return 0;
            foreach (string p in form.Split('&'))
            {
                int eq = p.IndexOf('=');
                if (eq > 0 && p.Substring(0, eq).Equals(key, StringComparison.OrdinalIgnoreCase))
                {
                    double v;
                    if (double.TryParse(p.Substring(eq + 1), NumberStyles.Float, CultureInfo.InvariantCulture, out v))
                        return v;
                }
            }
            return 0;
        }

        private static string EscapeJson(string s)
        {
            return string.IsNullOrEmpty(s) ? "" : s.Replace("\\", "\\\\").Replace("\"", "\\\"");
        }

        private static void SendSimple(Stream stream, int code, string reason, string contentType, byte[] body, bool keepAlive)
        {
            string hdr = string.Format(
                "HTTP/1.1 {0} {1}\r\n" +
                "Content-Type: {2}\r\n" +
                "Content-Length: {3}\r\n" +
                "Cache-Control: no-store, no-cache, must-revalidate, no-transform\r\n" +
                "Pragma: no-cache\r\n" +
                "X-Accel-Buffering: no\r\n" +
                "Access-Control-Allow-Origin: *\r\n" +
                "Access-Control-Expose-Headers: *\r\n" +
                "Connection: {4}\r\n\r\n",
                code, reason, contentType, body.Length, keepAlive ? "keep-alive" : "close");
            byte[] hb = Encoding.ASCII.GetBytes(hdr);
            stream.Write(hb, 0, hb.Length);
            if (body.Length > 0) stream.Write(body, 0, body.Length);
        }

        public void Dispose() { Stop(); }
    }
}
