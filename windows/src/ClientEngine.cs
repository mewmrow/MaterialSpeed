using System;
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.Diagnostics;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Text;
using System.Threading;

namespace MultiNicApp
{
    public sealed class ClientLink
    {
        public string Label;
        public string LocalIp;
        public int PrefixLen;
        public string TargetIp;
        public bool Manual;
        public double LiveMbps;
        public double DlMbps;
        public double UlMbps;
    }

    public sealed class ClientSnapshot
    {
        public int Phase; // 0 idle, 1 ping, 2 dl, 3 ul, 4 done
        public double TotalMbps;
        public double PeakMbps;
        public double DlFinalMbps;
        public double UlFinalMbps;
        public double PingMs;
        public double JitterMs;
        public double Progress;
        public double[] PerLinkMbps;
        public string[] PerLinkLabels;
        public int ActiveLinks;
        public int ActiveStreams;
    }

    public sealed class ClientEngine
    {
        public const int PHASE_IDLE = 0;
        public const int PHASE_PING = 1;
        public const int PHASE_DL = 2;
        public const int PHASE_UL = 3;
        public const int PHASE_DONE = 4;

        private volatile bool _running;
        private readonly ConcurrentBag<Socket> _sockets = new ConcurrentBag<Socket>();
        private static byte[] _ulBuf;

        public bool IsRunning { get { return _running; } }

        private static byte[] GetUlBuf()
        {
            if (_ulBuf == null)
            {
                var b = new byte[256 * 1024];
                ulong s = 0x9E3779B97F4A7C15UL;
                for (int i = 0; i < b.Length; i++)
                {
                    s ^= s >> 12; s ^= s << 25; s ^= s >> 27;
                    b[i] = (byte)((s * 0x2545F4914F6CDD1DUL) >> 56);
                }
                _ulBuf = b;
            }
            return _ulBuf;
        }

        public static List<string> ParseIps(string raw)
        {
            var outList = new List<string>();
            var seen = new HashSet<string>();
            if (string.IsNullOrWhiteSpace(raw)) return outList;
            foreach (var tok in raw.Split(new[] { ',', ';', ' ', '\t', '\r', '\n' }, StringSplitOptions.RemoveEmptyEntries))
            {
                string s = tok.Trim();
                if (s.Length > 0 && seen.Add(s)) outList.Add(s);
            }
            return outList;
        }

        private static List<ClientLink> DiscoverLocalNics()
        {
            var list = new List<ClientLink>();
            try
            {
                foreach (var ni in NetworkInterface.GetAllNetworkInterfaces())
                {
                    if (ni.OperationalStatus != OperationalStatus.Up) continue;
                    if (ni.NetworkInterfaceType == NetworkInterfaceType.Loopback) continue;
                    foreach (var ua in ni.GetIPProperties().UnicastAddresses)
                    {
                        if (ua.Address.AddressFamily != AddressFamily.InterNetwork) continue;
                        string ip = ua.Address.ToString();
                        if (ip.StartsWith("169.254.")) continue;
                        int pref = 24;
                        try { pref = ua.PrefixLength; } catch { }
                        list.Add(new ClientLink { Label = ni.Name, LocalIp = ip, PrefixLen = pref, Manual = false });
                    }
                }
            }
            catch { }
            return list;
        }

        private static bool SameSubnet(string a, int pref, string b)
        {
            IPAddress ia, ib;
            if (!IPAddress.TryParse(a, out ia) || !IPAddress.TryParse(b, out ib)) return false;
            byte[] ba = ia.GetAddressBytes(), bb = ib.GetAddressBytes();
            if (ba.Length != 4 || bb.Length != 4) return false;
            uint ua = ((uint)ba[0] << 24) | ((uint)ba[1] << 16) | ((uint)ba[2] << 8) | ba[3];
            uint ub = ((uint)bb[0] << 24) | ((uint)bb[1] << 16) | ((uint)bb[2] << 8) | bb[3];
            if (pref <= 0 || pref > 32) pref = 24;
            uint mask = 0xFFFFFFFFu << (32 - pref);
            return (ua & mask) == (ub & mask);
        }

        public static List<string> ScanLan(int port, int timeoutMs)
        {
            var found = new HashSet<string>();
            var nics = DiscoverLocalNics();
            byte[] probe = Encoding.ASCII.GetBytes("ML_DISCOVER");
            var evs = new List<ManualResetEvent>();

            if (nics.Count == 0)
            {
                nics.Add(new ClientLink { LocalIp = "0.0.0.0", PrefixLen = 24, Manual = true });
            }

            foreach (var nic in nics)
            {
                var n = nic;
                var done = new ManualResetEvent(false);
                evs.Add(done);
                ThreadPool.QueueUserWorkItem(_ => {
                    UdpClient u = null;
                    try
                    {
                        u = new UdpClient();
                        u.EnableBroadcast = true;
                        u.Client.SetSocketOption(SocketOptionLevel.Socket, SocketOptionName.ReuseAddress, true);
                        u.Client.Bind(new IPEndPoint(IPAddress.Parse(n.LocalIp), 0));
                        u.Client.ReceiveTimeout = 250;
                        u.Send(probe, probe.Length, new IPEndPoint(IPAddress.Broadcast, port));
                        u.Send(probe, probe.Length, new IPEndPoint(IPAddress.Broadcast, port));

                        var sw = Stopwatch.StartNew();
                        while (sw.ElapsedMilliseconds < timeoutMs)
                        {
                            try
                            {
                                var ep = new IPEndPoint(IPAddress.Any, 0);
                                byte[] rx = u.Receive(ref ep);
                                string msg = Encoding.ASCII.GetString(rx);
                                if (msg.StartsWith("ML_HOST|"))
                                {
                                    lock (found) { found.Add(ep.Address.ToString()); }
                                }
                            }
                            catch { }
                        }
                    }
                    catch { }
                    finally
                    {
                        if (u != null) try { u.Close(); } catch { }
                        done.Set();
                    }
                });
            }
            foreach (var e in evs) { e.WaitOne(timeoutMs + 400); e.Dispose(); }
            return new List<string>(found);
        }

        private static List<ClientLink> BuildPlan(List<string> targetIps)
        {
            var nics = DiscoverLocalNics();
            var plan = new List<ClientLink>();
            if (targetIps.Count == 1)
            {
                string tgt = targetIps[0];
                var same = new List<ClientLink>();
                foreach (var n in nics) if (SameSubnet(n.LocalIp, n.PrefixLen, tgt)) same.Add(n);
                var chosen = same.Count > 0 ? same : nics;
                if (chosen.Count == 0 || tgt == "127.0.0.1")
                {
                    plan.Add(new ClientLink { Label = tgt, LocalIp = "", TargetIp = tgt, Manual = true });
                }
                else
                {
                    foreach (var n in chosen)
                    {
                        plan.Add(new ClientLink { Label = n.Label + " \u2192 " + tgt, LocalIp = n.LocalIp, PrefixLen = n.PrefixLen, TargetIp = tgt, Manual = false });
                    }
                }
                return plan;
            }

            var used = new HashSet<string>();
            foreach (var tgt in targetIps)
            {
                ClientLink match = null;
                foreach (var n in nics)
                {
                    if (!used.Contains(n.LocalIp) && SameSubnet(n.LocalIp, n.PrefixLen, tgt)) { match = n; break; }
                }
                if (match == null)
                {
                    foreach (var n in nics) if (SameSubnet(n.LocalIp, n.PrefixLen, tgt)) { match = n; break; }
                }
                if (match != null)
                {
                    used.Add(match.LocalIp);
                    plan.Add(new ClientLink { Label = match.Label + " \u2192 " + tgt, LocalIp = match.LocalIp, PrefixLen = match.PrefixLen, TargetIp = tgt, Manual = false });
                }
                else
                {
                    plan.Add(new ClientLink { Label = tgt, LocalIp = "", TargetIp = tgt, Manual = true });
                }
            }
            return plan;
        }

        private Socket OpenBound(ClientLink link, int port)
        {
            var s = new Socket(AddressFamily.InterNetwork, SocketType.Stream, ProtocolType.Tcp);
            s.NoDelay = true;
            try { s.ReceiveBufferSize = 2 * 1024 * 1024; } catch { }
            try { s.SendBufferSize = 2 * 1024 * 1024; } catch { }
            if (!link.Manual && !string.IsNullOrEmpty(link.LocalIp))
            {
                try { s.Bind(new IPEndPoint(IPAddress.Parse(link.LocalIp), 0)); } catch { }
            }
            _sockets.Add(s);
            var ar = s.BeginConnect(IPAddress.Parse(link.TargetIp), port, null, null);
            if (!ar.AsyncWaitHandle.WaitOne(3500)) { try { s.Close(); } catch { } throw new TimeoutException("Connect timeout"); }
            s.EndConnect(ar);
            return s;
        }

        public void Stop()
        {
            _running = false;
            Socket s;
            while (_sockets.TryTake(out s)) { try { s.Close(); } catch { } }
        }

        public void StartTest(string rawIps, int port, int streamsPerLink, int durationSec,
                              Action<ClientSnapshot> onSnap, Action<ClientSnapshot, bool, string> onDone)
        {
            if (_running) return;
            var ips = ParseIps(rawIps);
            if (ips.Count == 0) { onDone(null, false, "Enter at least one Host IP"); return; }

            var plan = BuildPlan(ips);
            _running = true;

            var runner = new Thread(() => {
                int nLinks = plan.Count;
                string[] labels = new string[nLinks];
                for (int i = 0; i < nLinks; i++) labels[i] = plan[i].Label;

                try
                {
                    onSnap(new ClientSnapshot { Phase = PHASE_PING, Progress = 0.04, PerLinkMbps = new double[nLinks], PerLinkLabels = labels, ActiveLinks = nLinks, ActiveStreams = 1 });
                    double ping, jitter;
                    if (!RunPing(plan, port, out ping, out jitter))
                    {
                        if (!_running) { onDone(null, true, null); return; }
                        onDone(null, false, "Could not connect to host on port " + port);
                        return;
                    }
                    onSnap(new ClientSnapshot { Phase = PHASE_PING, PingMs = ping, JitterMs = jitter, Progress = 0.12, PerLinkMbps = new double[nLinks], PerLinkLabels = labels, ActiveLinks = nLinks, ActiveStreams = 1 });

                    double dlAvg, dlPeak;
                    RunPhase(true, plan, labels, port, streamsPerLink, durationSec, ping, jitter, 0, onSnap, out dlAvg, out dlPeak);
                    if (!_running) { onDone(null, true, null); return; }

                    Thread.Sleep(150);
                    if (!_running) { onDone(null, true, null); return; }

                    double ulAvg, ulPeak;
                    RunPhase(false, plan, labels, port, streamsPerLink, durationSec, ping, jitter, dlAvg, onSnap, out ulAvg, out ulPeak);
                    if (!_running) { onDone(null, true, null); return; }

                    double[] finalLinks = new double[nLinks];
                    for (int i = 0; i < nLinks; i++) finalLinks[i] = plan[i].DlMbps;

                    onDone(new ClientSnapshot
                    {
                        Phase = PHASE_DONE, TotalMbps = dlAvg, PeakMbps = Math.Max(dlPeak, ulPeak),
                        DlFinalMbps = dlAvg, UlFinalMbps = ulAvg, PingMs = ping, JitterMs = jitter,
                        Progress = 1.0, PerLinkMbps = finalLinks, PerLinkLabels = labels,
                        ActiveLinks = nLinks, ActiveStreams = nLinks * streamsPerLink
                    }, false, null);
                }
                catch (Exception ex)
                {
                    if (_running) onDone(null, false, ex.Message);
                    else onDone(null, true, null);
                }
                finally
                {
                    Stop();
                }
            }) { IsBackground = true, Name = "mc-runner" };
            runner.Start();
        }

        private bool RunPing(List<ClientLink> plan, int port, out double pingMs, out double jitterMs)
        {
            pingMs = 0; jitterMs = 0;
            Socket s = null;
            try
            {
                foreach (var l in plan)
                {
                    try { s = OpenBound(l, port); s.ReceiveTimeout = 2500; break; } catch { }
                }
                if (s == null) return false;
                s.Send(new[] { (byte)'P' });
                byte[] tx = new byte[8], rx = new byte[8];
                var rtts = new List<double>();
                var sw = new Stopwatch();
                for (int i = 0; i < 20 && _running; i++)
                {
                    sw.Restart();
                    s.Send(tx);
                    int got = 0;
                    while (got < 8)
                    {
                        int r = s.Receive(rx, got, 8 - got, SocketFlags.None);
                        if (r <= 0) return false;
                        got += r;
                    }
                    double ms = sw.Elapsed.TotalMilliseconds;
                    if (i >= 2) rtts.Add(ms);
                }
                if (rtts.Count == 0) return false;
                double jSum = 0;
                for (int i = 1; i < rtts.Count; i++) jSum += Math.Abs(rtts[i] - rtts[i - 1]);
                jitterMs = rtts.Count > 1 ? jSum / (rtts.Count - 1) : 0;
                rtts.Sort();
                pingMs = rtts[rtts.Count / 2];
                return true;
            }
            catch { return false; }
            finally { if (s != null) try { s.Close(); } catch { } }
        }

        private void RunPhase(bool isDl, List<ClientLink> plan, string[] labels, int port, int streamsPerLink, int durationSec,
                              double pingMs, double jitterMs, double dlSoFar, Action<ClientSnapshot> onSnap,
                              out double avgMbps, out double peakMbps)
        {
            int nLinks = plan.Count;
            long[] bytes = new long[nLinks];
            long[] steadyStart = new long[nLinks];
            for (int i = 0; i < nLinks; i++) steadyStart[i] = -1;

            bool phaseActive = true;
            var phaseSocks = new ConcurrentBag<Socket>();
            int connected = 0;
            byte[] ulBuf = isDl ? null : GetUlBuf();
            var threads = new List<Thread>();

            for (int li = 0; li < nLinks; li++)
            {
                int idx = li;
                var link = plan[li];
                for (int si = 0; si < streamsPerLink; si++)
                {
                    var t = new Thread(() => {
                        Socket s = null;
                        try
                        {
                            s = OpenBound(link, port);
                            phaseSocks.Add(s);
                            s.ReceiveTimeout = 3000;
                            Interlocked.Increment(ref connected);
                            s.Send(new[] { (byte)(isDl ? 'D' : 'U') });

                            if (isDl)
                            {
                                byte[] buf = new byte[256 * 1024];
                                long acc = 0;
                                while (phaseActive && _running)
                                {
                                    int n = s.Receive(buf, 0, buf.Length, SocketFlags.None);
                                    if (n <= 0) break;
                                    acc += n;
                                    if (acc >= 512 * 1024) { Interlocked.Add(ref bytes[idx], acc); acc = 0; }
                                }
                                if (acc > 0) Interlocked.Add(ref bytes[idx], acc);
                            }
                            else
                            {
                                long acc = 0;
                                while (phaseActive && _running)
                                {
                                    int n = s.Send(ulBuf, 0, ulBuf.Length, SocketFlags.None);
                                    if (n <= 0) break;
                                    acc += n;
                                    if (acc >= 512 * 1024) { Interlocked.Add(ref bytes[idx], acc); acc = 0; }
                                }
                                if (acc > 0) Interlocked.Add(ref bytes[idx], acc);
                            }
                        }
                        catch { }
                        finally { if (s != null) try { s.Close(); } catch { } }
                    }) { IsBackground = true };
                    t.Start();
                    threads.Add(t);
                }
            }

            var sw = Stopwatch.StartNew();
            double steadyStartSec = -1;
            const int WIN = 6;
            long[,] hBytes = new long[nLinks, WIN];
            double[] hTime = new double[WIN];
            int hIdx = 0, hFill = 0;

            peakMbps = 0;
            double lastTotal = 0;
            double[] perLink = new double[nLinks];

            while (_running)
            {
                Thread.Sleep(50);
                double sec = sw.Elapsed.TotalSeconds;
                long[] cur = new long[nLinks];
                for (int i = 0; i < nLinks; i++) cur[i] = Interlocked.Read(ref bytes[i]);

                if (steadyStartSec < 0 && sec >= 0.4)
                {
                    steadyStartSec = sec;
                    for (int i = 0; i < nLinks; i++) steadyStart[i] = cur[i];
                }

                if (hFill > 0)
                {
                    int oldest = hFill < WIN ? 0 : hIdx;
                    double dt = sec - hTime[oldest];
                    if (dt > 0.02)
                    {
                        double sum = 0;
                        for (int i = 0; i < nLinks; i++)
                        {
                            long db = Math.Max(0, cur[i] - hBytes[i, oldest]);
                            double m = (db * 8.0) / (dt * 1e6);
                            perLink[i] = m;
                            plan[i].LiveMbps = m;
                            sum += m;
                        }
                        lastTotal = sum;
                        if (sum > peakMbps) peakMbps = sum;
                    }
                }

                for (int i = 0; i < nLinks; i++) hBytes[i, hIdx] = cur[i];
                hTime[hIdx] = sec;
                hIdx = (hIdx + 1) % WIN;
                if (hFill < WIN) hFill++;

                double frac = Math.Min(1.0, sec / durationSec);
                double prog = isDl ? (0.12 + frac * 0.44) : (0.56 + frac * 0.44);
                onSnap(new ClientSnapshot
                {
                    Phase = isDl ? PHASE_DL : PHASE_UL,
                    TotalMbps = lastTotal, PeakMbps = peakMbps,
                    DlFinalMbps = isDl ? lastTotal : dlSoFar,
                    UlFinalMbps = isDl ? 0 : lastTotal,
                    PingMs = pingMs, JitterMs = jitterMs,
                    Progress = prog, PerLinkMbps = (double[])perLink.Clone(),
                    PerLinkLabels = labels, ActiveLinks = nLinks, ActiveStreams = Volatile.Read(ref connected)
                });

                if (sec >= durationSec) break;
            }

            double endSec = sw.Elapsed.TotalSeconds;
            phaseActive = false;
            Socket ps;
            while (phaseSocks.TryTake(out ps)) { try { ps.Close(); } catch { } }
            foreach (var t in threads) t.Join(200);

            if (steadyStartSec > 0 && endSec > steadyStartSec + 0.1)
            {
                double dt = endSec - steadyStartSec;
                long sum = 0;
                for (int i = 0; i < nLinks; i++)
                {
                    long db = Math.Max(0, Interlocked.Read(ref bytes[i]) - Math.Max(0, steadyStart[i]));
                    double m = (db * 8.0) / (dt * 1e6);
                    if (isDl) plan[i].DlMbps = m; else plan[i].UlMbps = m;
                    sum += db;
                }
                avgMbps = (sum * 8.0) / (dt * 1e6);
            }
            else
            {
                double dt = Math.Max(0.1, endSec);
                long sum = 0;
                for (int i = 0; i < nLinks; i++)
                {
                    long b = Interlocked.Read(ref bytes[i]);
                    double m = (b * 8.0) / (dt * 1e6);
                    if (isDl) plan[i].DlMbps = m; else plan[i].UlMbps = m;
                    sum += b;
                }
                avgMbps = (sum * 8.0) / (dt * 1e6);
            }
        }
    }
}
