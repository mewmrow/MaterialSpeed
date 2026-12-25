using System;
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Text;
using System.Threading;

namespace MultiNicApp
{
    public sealed class NicStat
    {
        public string Name;
        public string Ip;
        public long TxBytes;
        public long RxBytes;
        public double TxMbps;
        public double RxMbps;
    }

    public sealed class HostEngine
    {
        private volatile bool _running;
        private int _port = 9000;
        private TcpListener _tcp;
        private UdpClient _udp;
        private Thread _acceptThread;
        private Thread _udpThread;
        private int _activeConns;
        private long _totalTx;
        private long _totalRx;
        private string _lastError;

        private readonly ConcurrentDictionary<string, long> _ipTx = new ConcurrentDictionary<string, long>();
        private readonly ConcurrentDictionary<string, long> _ipRx = new ConcurrentDictionary<string, long>();
        private readonly ConcurrentBag<Socket> _liveSockets = new ConcurrentBag<Socket>();
        private static byte[] _payload;

        public bool IsRunning { get { return _running; } }
        public int Port { get { return _port; } }
        public int ActiveConnections { get { return Volatile.Read(ref _activeConns); } }
        public long TotalTx { get { return Interlocked.Read(ref _totalTx); } }
        public long TotalRx { get { return Interlocked.Read(ref _totalRx); } }
        public string LastError { get { return _lastError; } }

        private static byte[] GetPayload()
        {
            if (_payload == null)
            {
                var buf = new byte[512 * 1024];
                ulong s = 0x9E3779B97F4A7C15UL;
                for (int i = 0; i < buf.Length; i++)
                {
                    s ^= s >> 12; s ^= s << 25; s ^= s >> 27;
                    buf[i] = (byte)((s * 0x2545F4914F6CDD1DUL) >> 56);
                }
                _payload = buf;
            }
            return _payload;
        }

        public bool Start(int port)
        {
            Stop();
            _port = port;
            _lastError = null;
            try
            {
                _tcp = new TcpListener(IPAddress.Any, port);
                _tcp.Server.SetSocketOption(SocketOptionLevel.Socket, SocketOptionName.ReuseAddress, true);
                _tcp.Server.SendBufferSize = 2 * 1024 * 1024;
                _tcp.Server.ReceiveBufferSize = 2 * 1024 * 1024;
                _tcp.Start(128);
                _running = true;

                _acceptThread = new Thread(AcceptLoop) { IsBackground = true, Name = "mh-accept" };
                _acceptThread.Start();

                try
                {
                    _udp = new UdpClient();
                    _udp.Client.SetSocketOption(SocketOptionLevel.Socket, SocketOptionName.ReuseAddress, true);
                    _udp.Client.Bind(new IPEndPoint(IPAddress.Any, port));
                    _udpThread = new Thread(UdpLoop) { IsBackground = true, Name = "mh-udp" };
                    _udpThread.Start();
                }
                catch { }

                return true;
            }
            catch (Exception ex)
            {
                _lastError = ex.Message;
                Stop();
                return false;
            }
        }

        public void Stop()
        {
            _running = false;
            try { if (_tcp != null) _tcp.Stop(); } catch { }
            try { if (_udp != null) _udp.Close(); } catch { }
            Socket s;
            while (_liveSockets.TryTake(out s))
            {
                try { s.Close(); } catch { }
            }
            _tcp = null;
            _udp = null;
        }

        private void UdpLoop()
        {
            string host = Environment.MachineName;
            byte[] reply = Encoding.ASCII.GetBytes("ML_HOST|" + host + "|" + _port);
            while (_running)
            {
                try
                {
                    var ep = new IPEndPoint(IPAddress.Any, 0);
                    byte[] data = _udp.Receive(ref ep);
                    if (data != null && data.Length >= 11 && Encoding.ASCII.GetString(data, 0, 11) == "ML_DISCOVER")
                    {
                        _udp.Send(reply, reply.Length, ep);
                    }
                }
                catch
                {
                    if (!_running) break;
                }
            }
        }

        private void AcceptLoop()
        {
            while (_running)
            {
                try
                {
                    Socket s = _tcp.AcceptSocket();
                    if (!_running) { try { s.Close(); } catch { } break; }
                    s.NoDelay = true;
                    try { s.SendBufferSize = 2 * 1024 * 1024; } catch { }
                    try { s.ReceiveBufferSize = 2 * 1024 * 1024; } catch { }
                    _liveSockets.Add(s);
                    var t = new Thread(() => HandleClient(s)) { IsBackground = true };
                    t.Start();
                }
                catch
                {
                    if (!_running) break;
                }
            }
        }

        private void HandleClient(Socket s)
        {
            Interlocked.Increment(ref _activeConns);
            string localIp = "0.0.0.0";
            try
            {
                var lep = s.LocalEndPoint as IPEndPoint;
                if (lep != null) localIp = lep.Address.ToString();
            }
            catch { }

            try
            {
                byte[] cmd = new byte[1];
                int r = s.Receive(cmd, 0, 1, SocketFlags.None);
                if (r <= 0) return;

                if (cmd[0] == (byte)'P')
                {
                    byte[] buf = new byte[8];
                    while (_running)
                    {
                        int got = 0;
                        while (got < 8)
                        {
                            int n = s.Receive(buf, got, 8 - got, SocketFlags.None);
                            if (n <= 0) return;
                            got += n;
                        }
                        s.Send(buf, 0, 8, SocketFlags.None);
                    }
                }
                else if (cmd[0] == (byte)'D')
                {
                    byte[] payload = GetPayload();
                    long acc = 0;
                    while (_running)
                    {
                        int n = s.Send(payload, 0, payload.Length, SocketFlags.None);
                        if (n <= 0) break;
                        acc += n;
                        if (acc >= 2 * 1024 * 1024)
                        {
                            Interlocked.Add(ref _totalTx, acc);
                            _ipTx.AddOrUpdate(localIp, acc, (k, old) => old + acc);
                            acc = 0;
                        }
                    }
                    if (acc > 0)
                    {
                        Interlocked.Add(ref _totalTx, acc);
                        _ipTx.AddOrUpdate(localIp, acc, (k, old) => old + acc);
                    }
                }
                else if (cmd[0] == (byte)'U')
                {
                    byte[] drain = new byte[512 * 1024];
                    long acc = 0;
                    while (_running)
                    {
                        int n = s.Receive(drain, 0, drain.Length, SocketFlags.None);
                        if (n <= 0) break;
                        acc += n;
                        if (acc >= 2 * 1024 * 1024)
                        {
                            Interlocked.Add(ref _totalRx, acc);
                            _ipRx.AddOrUpdate(localIp, acc, (k, old) => old + acc);
                            acc = 0;
                        }
                    }
                    if (acc > 0)
                    {
                        Interlocked.Add(ref _totalRx, acc);
                        _ipRx.AddOrUpdate(localIp, acc, (k, old) => old + acc);
                    }
                }
            }
            catch { }
            finally
            {
                Interlocked.Decrement(ref _activeConns);
                try { s.Close(); } catch { }
            }
        }

        public List<NicStat> GetNicSnapshots()
        {
            var list = new List<NicStat>();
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
                        long tx, rx;
                        _ipTx.TryGetValue(ip, out tx);
                        _ipRx.TryGetValue(ip, out rx);
                        list.Add(new NicStat { Name = ni.Name, Ip = ip, TxBytes = tx, RxBytes = rx });
                    }
                }
            }
            catch { }
            return list;
        }
    }
}
