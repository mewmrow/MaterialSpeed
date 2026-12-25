using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Globalization;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Shapes;
using System.Windows.Threading;

namespace MultiNicApp
{
    public sealed class HostWindow : Window
    {
        private readonly HostEngine _engine = new HostEngine();
        private M3Palette _pal;
        private string _accent = "violet";

        private Border _rootBorder;
        private TextBlock _titleTb, _badgeTb, _statusPill, _activePill;
        private Button _toggleBtn, _applyBtn, _fwBtn, _settingsBtn, _minBtn, _closeBtn;
        private TextBox _portTb;
        private TextBlock _txVal, _rxVal, _errTb;
        private Border _statusCard, _netCard, _telCard, _nicsCard, _txPill, _rxPill;
        private Canvas _waveCanvas, _sparkCanvas;
        private StackPanel _nicListPanel;
        private readonly List<Button> _portChips = new List<Button>();

        private readonly DispatcherTimer _tickTimer;
        private readonly DispatcherTimer _animTimer;
        private readonly Queue<double> _txHist = new Queue<double>();
        private readonly Queue<double> _rxHist = new Queue<double>();
        private readonly Dictionary<string, long> _prevNicTx = new Dictionary<string, long>();
        private readonly Dictionary<string, long> _prevNicRx = new Dictionary<string, long>();

        private long _lastTx, _lastRx;
        private DateTime _lastTick = DateTime.UtcNow;
        private double _curTxMbps, _curRxMbps, _wavePhase;

        public HostWindow()
        {
            Title = "MaterialHost";
            Width = 860;
            Height = 590;
            MinWidth = 760;
            MinHeight = 520;
            WindowStartupLocation = WindowStartupLocation.CenterScreen;
            WindowStyle = WindowStyle.None;
            AllowsTransparency = true;
            Background = Brushes.Transparent;

            _pal = ThemeSystem.Get(_accent, ThemeSystem.IsSystemDark());
            BuildUi();
            ApplyTheme();

            _engine.Start(9000);
            UpdateStatus();

            _tickTimer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(400) };
            _tickTimer.Tick += (s, e) => OnTelemetryTick();
            _tickTimer.Start();

            _animTimer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(33) };
            _animTimer.Tick += (s, e) => DrawWave();
            _animTimer.Start();

            Closed += (s, e) => { _tickTimer.Stop(); _animTimer.Stop(); _engine.Stop(); };
        }

        private void BuildUi()
        {
            _rootBorder = new Border { CornerRadius = new CornerRadius(24), Padding = new Thickness(20) };
            Content = _rootBorder;

            var outer = new Grid();
            outer.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
            outer.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
            _rootBorder.Child = outer;

            // TOP BAR
            var top = new Grid { Margin = new Thickness(0, 0, 0, 16) };
            top.MouseLeftButtonDown += (s, e) => { if (e.ButtonState == MouseButtonState.Pressed) DragMove(); };
            top.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            top.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            top.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            outer.Children.Add(top);

            var brand = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
            brand.Children.Add(MakeEmblem());
            _titleTb = new TextBlock { Text = "MaterialHost", FontSize = 21, FontWeight = FontWeights.Bold, VerticalAlignment = VerticalAlignment.Center, Margin = new Thickness(12, 0, 10, 0) };
            brand.Children.Add(_titleTb);
            var badgeBorder = new Border { CornerRadius = new CornerRadius(12), Padding = new Thickness(10, 4, 10, 4), VerticalAlignment = VerticalAlignment.Center };
            _badgeTb = new TextBlock { Text = "Multi-NIC", FontSize = 11.5, FontWeight = FontWeights.SemiBold };
            badgeBorder.Child = _badgeTb;
            badgeBorder.Tag = "secondaryPill";
            brand.Children.Add(badgeBorder);
            top.Children.Add(brand);

            var winBtns = new StackPanel { Orientation = Orientation.Horizontal };
            Grid.SetColumn(winBtns, 2);
            _settingsBtn = MakeIconBtn("\u2699", () => CycleAccent());
            _settingsBtn.ToolTip = "Cycle M3 accent color";
            _minBtn = MakeIconBtn("\u2014", () => WindowState = WindowState.Minimized);
            _closeBtn = MakeIconBtn("\u2715", () => Close());
            winBtns.Children.Add(_settingsBtn);
            winBtns.Children.Add(_minBtn);
            winBtns.Children.Add(_closeBtn);
            top.Children.Add(winBtns);

            // BODY 2 COLUMNS
            var body = new Grid();
            Grid.SetRow(body, 1);
            body.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(330) });
            body.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(14) });
            body.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            outer.Children.Add(body);

            var leftCol = new StackPanel();
            body.Children.Add(leftCol);

            // STATUS CARD
            _statusCard = MakeCard(14);
            var stSp = new StackPanel();
            var stTop = new DockPanel();
            var stPillBorder = new Border { CornerRadius = new CornerRadius(16), Padding = new Thickness(12, 6, 12, 6) };
            _statusPill = new TextBlock { Text = "Running", FontSize = 12.5, FontWeight = FontWeights.SemiBold };
            stPillBorder.Child = _statusPill;
            stPillBorder.Tag = "statusPill";
            DockPanel.SetDock(stPillBorder, Dock.Left);
            stTop.Children.Add(stPillBorder);

            var actBorder = new Border { CornerRadius = new CornerRadius(14), Padding = new Thickness(10, 6, 10, 6), HorizontalAlignment = HorizontalAlignment.Right };
            _activePill = new TextBlock { Text = "0 active", FontSize = 12, FontWeight = FontWeights.SemiBold };
            actBorder.Child = _activePill;
            actBorder.Tag = "activePill";
            stTop.Children.Add(actBorder);
            stSp.Children.Add(stTop);

            _waveCanvas = new Canvas { Height = 26, Margin = new Thickness(0, 14, 0, 14) };
            stSp.Children.Add(_waveCanvas);

            _toggleBtn = MakePillBtn("Stop Host", 48, () => {
                if (_engine.IsRunning) _engine.Stop(); else _engine.Start(ReadPort());
                UpdateStatus();
            });
            stSp.Children.Add(_toggleBtn);
            _statusCard.Child = stSp;
            leftCol.Children.Add(_statusCard);

            // NETWORK CARD
            _netCard = MakeCard(0);
            var netSp = new StackPanel();
            netSp.Children.Add(MakeCardHeading("Port & Discovery"));
            netSp.Children.Add(MakeCaption("TCP BINARY + UDP AUTO-DISCOVERY PORT"));

            var portRow = new StackPanel { Orientation = Orientation.Horizontal, Margin = new Thickness(0, 6, 0, 12) };
            _portTb = new TextBox
            {
                Text = "9000", Width = 86, FontSize = 14, FontWeight = FontWeights.SemiBold,
                Padding = new Thickness(10, 7, 10, 7), BorderThickness = new Thickness(0), VerticalContentAlignment = VerticalAlignment.Center
            };
            portRow.Children.Add(_portTb);
            foreach (int p in new[] { 9000, 8989, 5201 })
            {
                int pv = p;
                var chip = MakeChipBtn(p.ToString(), () => { _portTb.Text = pv.ToString(); RestartOnPort(); });
                _portChips.Add(chip);
                portRow.Children.Add(chip);
            }
            netSp.Children.Add(portRow);

            var actRow = new Grid();
            actRow.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            actRow.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(10) });
            actRow.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            _applyBtn = MakePillBtn("Apply Port", 40, RestartOnPort);
            _fwBtn = MakePillBtn("Firewall +", 40, AddFirewallRule);
            Grid.SetColumn(_fwBtn, 2);
            actRow.Children.Add(_applyBtn);
            actRow.Children.Add(_fwBtn);
            netSp.Children.Add(actRow);

            _errTb = new TextBlock { FontSize = 11.5, Margin = new Thickness(0, 10, 0, 0), TextWrapping = TextWrapping.Wrap, Visibility = Visibility.Collapsed };
            netSp.Children.Add(_errTb);

            var hintTb = new TextBlock
            {
                Text = "Listens on 0.0.0.0 across every NIC simultaneously. Clients can use Scan LAN or enter all adapter IPs.",
                FontSize = 11.5, TextWrapping = TextWrapping.Wrap, Margin = new Thickness(0, 12, 0, 0), Opacity = 0.78, Tag = "variantText"
            };
            netSp.Children.Add(hintTb);
            _netCard.Child = netSp;
            leftCol.Children.Add(_netCard);

            // RIGHT COLUMN
            var rightCol = new Grid();
            Grid.SetColumn(rightCol, 2);
            rightCol.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
            rightCol.RowDefinitions.Add(new RowDefinition { Height = new GridLength(14) });
            rightCol.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
            body.Children.Add(rightCol);

            // LIVE COMBINED TELEMETRY CARD
            _telCard = MakeCard(0);
            var telSp = new StackPanel();
            var pills = new Grid { Margin = new Thickness(0, 0, 0, 12) };
            pills.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            pills.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(10) });
            pills.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });

            _txPill = new Border { CornerRadius = new CornerRadius(18), Padding = new Thickness(14, 10, 14, 10) };
            var txDock = new DockPanel();
            txDock.Children.Add(new TextBlock { Text = "\u2193 TX (DL)", FontSize = 12, FontWeight = FontWeights.SemiBold, VerticalAlignment = VerticalAlignment.Center });
            _txVal = new TextBlock { Text = "0.0 Mbps", FontSize = 17, FontWeight = FontWeights.Bold, HorizontalAlignment = HorizontalAlignment.Right };
            txDock.Children.Add(_txVal);
            _txPill.Child = txDock;
            pills.Children.Add(_txPill);

            _rxPill = new Border { CornerRadius = new CornerRadius(18), Padding = new Thickness(14, 10, 14, 10) };
            Grid.SetColumn(_rxPill, 2);
            var rxDock = new DockPanel();
            rxDock.Children.Add(new TextBlock { Text = "\u2191 RX (UL)", FontSize = 12, FontWeight = FontWeights.SemiBold, VerticalAlignment = VerticalAlignment.Center });
            _rxVal = new TextBlock { Text = "0.0 Mbps", FontSize = 17, FontWeight = FontWeights.Bold, HorizontalAlignment = HorizontalAlignment.Right };
            rxDock.Children.Add(_rxVal);
            _rxPill.Child = rxDock;
            pills.Children.Add(_rxPill);

            telSp.Children.Add(pills);
            _sparkCanvas = new Canvas { Height = 96, ClipToBounds = true };
            telSp.Children.Add(_sparkCanvas);
            _telCard.Child = telSp;
            rightCol.Children.Add(_telCard);

            // ACTIVE NICS CARD
            _nicsCard = MakeCard(0);
            Grid.SetRow(_nicsCard, 2);
            var nicGrid = new Grid();
            nicGrid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
            nicGrid.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
            var nicHdr = new DockPanel { Margin = new Thickness(0, 0, 0, 10) };
            var hTb = MakeCardHeading("Active Network Adapters");
            DockPanel.SetDock(hTb, Dock.Left);
            nicHdr.Children.Add(hTb);
            var copyAllBtn = MakeChipBtn("Copy All IPs", CopyAllIps);
            copyAllBtn.HorizontalAlignment = HorizontalAlignment.Right;
            nicHdr.Children.Add(copyAllBtn);
            nicGrid.Children.Add(nicHdr);

            var scroll = new ScrollViewer { VerticalScrollBarVisibility = ScrollBarVisibility.Auto };
            Grid.SetRow(scroll, 1);
            _nicListPanel = new StackPanel();
            scroll.Content = _nicListPanel;
            nicGrid.Children.Add(scroll);
            _nicsCard.Child = nicGrid;
            rightCol.Children.Add(_nicsCard);
        }

        private Canvas MakeEmblem()
        {
            var c = new Canvas { Width = 38, Height = 38 };
            var pts = new PointCollection();
            for (int i = 0; i < 72; i++)
            {
                double th = i * 2.0 * Math.PI / 72.0;
                double r = 16.5 + 1.8 * Math.Cos(12.0 * th);
                pts.Add(new Point(19 + r * Math.Cos(th), 19 + r * Math.Sin(th)));
            }
            c.Children.Add(new Polygon { Points = pts, Tag = "emblemBg" });
            c.Children.Add(new Line { X1 = 12, Y1 = 14, X2 = 26, Y2 = 14, StrokeThickness = 2.6, StrokeStartLineCap = PenLineCap.Round, StrokeEndLineCap = PenLineCap.Round, Tag = "emblemFg" });
            c.Children.Add(new Line { X1 = 12, Y1 = 19.5, X2 = 26, Y2 = 19.5, StrokeThickness = 2.6, StrokeStartLineCap = PenLineCap.Round, StrokeEndLineCap = PenLineCap.Round, Tag = "emblemFg" });
            c.Children.Add(new Line { X1 = 12, Y1 = 25, X2 = 21, Y2 = 25, StrokeThickness = 2.6, StrokeStartLineCap = PenLineCap.Round, StrokeEndLineCap = PenLineCap.Round, Tag = "emblemFg" });
            return c;
        }

        private Border MakeCard(double botMargin)
        {
            return new Border { CornerRadius = new CornerRadius(24), Padding = new Thickness(18), Margin = new Thickness(0, 0, 0, botMargin), Tag = "card" };
        }

        private TextBlock MakeCardHeading(string txt)
        {
            return new TextBlock { Text = txt, FontSize = 16, FontWeight = FontWeights.SemiBold, Margin = new Thickness(0, 0, 0, 8), Tag = "onSurface" };
        }

        private TextBlock MakeCaption(string txt)
        {
            return new TextBlock { Text = txt, FontSize = 10.5, FontWeight = FontWeights.SemiBold, Tag = "variantText" };
        }

        private Button MakeIconBtn(string glyph, Action onClick)
        {
            var b = new Button
            {
                Content = glyph, Width = 36, Height = 36, FontSize = 14, FontWeight = FontWeights.SemiBold,
                Margin = new Thickness(6, 0, 0, 0), BorderThickness = new Thickness(0), Cursor = Cursors.Hand, Tag = "iconBtn"
            };
            b.Template = BuildRoundedTemplate(18);
            b.Click += (s, e) => onClick();
            return b;
        }

        private Button MakePillBtn(string text, double h, Action onClick)
        {
            var b = new Button
            {
                Content = text, Height = h, FontSize = 13.5, FontWeight = FontWeights.SemiBold,
                BorderThickness = new Thickness(0), Cursor = Cursors.Hand
            };
            b.Template = BuildRoundedTemplate(h * 0.5);
            b.Click += (s, e) => onClick();
            return b;
        }

        private Button MakeChipBtn(string text, Action onClick)
        {
            var b = new Button
            {
                Content = text, Padding = new Thickness(11, 6, 11, 6), FontSize = 12, FontWeight = FontWeights.SemiBold,
                Margin = new Thickness(6, 0, 0, 0), BorderThickness = new Thickness(0), Cursor = Cursors.Hand, Tag = "chipBtn"
            };
            b.Template = BuildRoundedTemplate(14);
            b.Click += (s, e) => onClick();
            return b;
        }

        private ControlTemplate BuildRoundedTemplate(double radius)
        {
            var tpl = new ControlTemplate(typeof(Button));
            var bd = new FrameworkElementFactory(typeof(Border));
            bd.SetValue(Border.CornerRadiusProperty, new CornerRadius(radius));
            bd.SetBinding(Border.BackgroundProperty, new System.Windows.Data.Binding("Background") { RelativeSource = System.Windows.Data.RelativeSource.TemplatedParent });
            var cp = new FrameworkElementFactory(typeof(ContentPresenter));
            cp.SetValue(ContentPresenter.HorizontalAlignmentProperty, HorizontalAlignment.Center);
            cp.SetValue(ContentPresenter.VerticalAlignmentProperty, VerticalAlignment.Center);
            cp.SetBinding(ContentPresenter.MarginProperty, new System.Windows.Data.Binding("Padding") { RelativeSource = System.Windows.Data.RelativeSource.TemplatedParent });
            bd.AppendChild(cp);
            tpl.VisualTree = bd;
            return tpl;
        }

        private void CycleAccent()
        {
            string[] keys = { "violet", "blue", "teal", "coral", "green" };
            int i = Array.IndexOf(keys, _accent);
            _accent = keys[(i + 1) % keys.Length];
            _pal = ThemeSystem.Get(_accent, ThemeSystem.IsSystemDark());
            ApplyTheme();
        }

        private int ReadPort()
        {
            int p;
            if (int.TryParse(_portTb.Text.Trim(), out p) && p >= 1 && p <= 65535) return p;
            return 9000;
        }

        private void RestartOnPort()
        {
            _engine.Start(ReadPort());
            UpdateStatus();
        }

        private void AddFirewallRule()
        {
            int p = ReadPort();
            try
            {
                string cmd = string.Format(
                    "advfirewall firewall delete rule name=\"MaterialHost\"; " +
                    "advfirewall firewall add rule name=\"MaterialHost\" dir=in action=allow protocol=TCP localport={0}; " +
                    "advfirewall firewall add rule name=\"MaterialHost\" dir=in action=allow protocol=UDP localport={0}", p);
                var psi = new ProcessStartInfo("cmd.exe", "/c netsh " + cmd.Replace("; ", " & netsh "))
                {
                    Verb = "runas", UseShellExecute = true, WindowStyle = ProcessWindowStyle.Hidden
                };
                Process.Start(psi);
            }
            catch { }
        }

        private void CopyAllIps()
        {
            var nics = _engine.GetNicSnapshots();
            var ips = new List<string>();
            foreach (var n in nics) ips.Add(n.Ip);
            if (ips.Count > 0)
            {
                try { Clipboard.SetText(string.Join(", ", ips.ToArray())); } catch { }
            }
        }

        private void UpdateStatus()
        {
            bool run = _engine.IsRunning;
            _statusPill.Text = run ? ("\u25CF Running \u00B7 0.0.0.0:" + _engine.Port) : "\u25CF Stopped";
            var spParent = (Border)_statusPill.Parent;
            spParent.Background = _pal.Brush(run ? _pal.PrimaryContainer : _pal.SurfaceHigh);
            _statusPill.Foreground = _pal.Brush(run ? _pal.OnPrimaryContainer : _pal.OnSurfaceVariant);

            _toggleBtn.Content = run ? "\u25A0  Stop Host" : "\u25B6  Start Host";
            _toggleBtn.Template = BuildRoundedTemplate(run ? 16 : 24);
            _toggleBtn.Background = _pal.Brush(run ? _pal.TertiaryContainer : _pal.Primary);
            _toggleBtn.Foreground = _pal.Brush(run ? _pal.OnTertiaryContainer : _pal.OnPrimary);

            if (!string.IsNullOrEmpty(_engine.LastError))
            {
                _errTb.Text = _engine.LastError;
                _errTb.Visibility = Visibility.Visible;
            }
            else
            {
                _errTb.Visibility = Visibility.Collapsed;
            }
        }

        private void OnTelemetryTick()
        {
            DateTime now = DateTime.UtcNow;
            double dt = (now - _lastTick).TotalSeconds;
            if (dt < 0.08) return;
            _lastTick = now;

            long tx = _engine.TotalTx, rx = _engine.TotalRx;
            _curTxMbps = Math.Max(0, tx - _lastTx) * 8.0 / (dt * 1e6);
            _curRxMbps = Math.Max(0, rx - _lastRx) * 8.0 / (dt * 1e6);
            _lastTx = tx; _lastRx = rx;

            _txVal.Text = FormatSpeed(_curTxMbps);
            _rxVal.Text = FormatSpeed(_curRxMbps);
            _activePill.Text = _engine.ActiveConnections + " active";

            _txHist.Enqueue(_curTxMbps); if (_txHist.Count > 60) _txHist.Dequeue();
            _rxHist.Enqueue(_curRxMbps); if (_rxHist.Count > 60) _rxHist.Dequeue();
            DrawSparkline();

            // Refresh per-NIC rows
            var nics = _engine.GetNicSnapshots();
            _nicListPanel.Children.Clear();
            foreach (var n in nics)
            {
                long ptx, prx;
                _prevNicTx.TryGetValue(n.Ip, out ptx);
                _prevNicRx.TryGetValue(n.Ip, out prx);
                n.TxMbps = Math.Max(0, n.TxBytes - ptx) * 8.0 / (dt * 1e6);
                n.RxMbps = Math.Max(0, n.RxBytes - prx) * 8.0 / (dt * 1e6);
                _prevNicTx[n.Ip] = n.TxBytes;
                _prevNicRx[n.Ip] = n.RxBytes;

                var row = new Border
                {
                    CornerRadius = new CornerRadius(14), Padding = new Thickness(12, 9, 10, 9),
                    Margin = new Thickness(0, 0, 0, 7), Background = _pal.Brush(_pal.SurfaceLow)
                };
                var g = new Grid();
                g.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
                g.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
                g.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

                var infoSp = new StackPanel();
                infoSp.Children.Add(new TextBlock { Text = n.Ip, FontSize = 13.5, FontWeight = FontWeights.Bold, Foreground = _pal.Brush(_pal.OnSurface) });
                infoSp.Children.Add(new TextBlock { Text = n.Name, FontSize = 11, Foreground = _pal.Brush(_pal.OnSurfaceVariant) });
                g.Children.Add(infoSp);

                var spdSp = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center, Margin = new Thickness(8, 0, 10, 0) };
                Grid.SetColumn(spdSp, 1);
                spdSp.Children.Add(new TextBlock { Text = "\u2193 " + FormatSpeed(n.TxMbps), FontSize = 12, FontWeight = FontWeights.SemiBold, Foreground = _pal.Brush(_pal.Primary), Margin = new Thickness(0, 0, 10, 0) });
                spdSp.Children.Add(new TextBlock { Text = "\u2191 " + FormatSpeed(n.RxMbps), FontSize = 12, FontWeight = FontWeights.SemiBold, Foreground = _pal.Brush(_pal.Tertiary) });
                g.Children.Add(spdSp);

                string ipCap = n.Ip;
                var cpBtn = MakeChipBtn("Copy", () => { try { Clipboard.SetText(ipCap); } catch { } });
                cpBtn.Background = _pal.Brush(_pal.SurfaceHigh);
                cpBtn.Foreground = _pal.Brush(_pal.OnSurface);
                Grid.SetColumn(cpBtn, 2);
                g.Children.Add(cpBtn);

                row.Child = g;
                _nicListPanel.Children.Add(row);
            }
        }

        private void DrawWave()
        {
            double w = _waveCanvas.ActualWidth, h = _waveCanvas.ActualHeight;
            if (w <= 4 || h <= 4) return;
            _waveCanvas.Children.Clear();

            bool run = _engine.IsRunning;
            double speed = _curTxMbps + _curRxMbps;
            double amp = run ? (speed > 1 ? 6.5 : 3.5) : 0.0;
            if (run) _wavePhase += (speed > 1 ? 0.28 : 0.12);

            var poly = new Polyline
            {
                Stroke = _pal.Brush(_curRxMbps > _curTxMbps ? _pal.Tertiary : _pal.Primary),
                StrokeThickness = 3.5, StrokeStartLineCap = PenLineCap.Round, StrokeEndLineCap = PenLineCap.Round
            };
            double cy = h * 0.5;
            for (double x = 2; x <= w - 2; x += 4)
            {
                double y = cy + Math.Sin((x / 28.0) * 2.0 * Math.PI - _wavePhase) * amp;
                poly.Points.Add(new Point(x, y));
            }
            _waveCanvas.Children.Add(poly);
        }

        private void DrawSparkline()
        {
            double w = _sparkCanvas.ActualWidth, h = _sparkCanvas.ActualHeight;
            if (w <= 4 || h <= 4) return;
            _sparkCanvas.Children.Clear();
            _sparkCanvas.Children.Add(new Rectangle { Width = w, Height = h, RadiusX = 14, RadiusY = 14, Fill = _pal.Brush(_pal.SurfaceLow) });

            double maxV = 100;
            foreach (var v in _txHist) if (v > maxV) maxV = v;
            foreach (var v in _rxHist) if (v > maxV) maxV = v;
            maxV *= 1.15;

            DrawLine(_txHist, maxV, w, h, _pal.Primary);
            DrawLine(_rxHist, maxV, w, h, _pal.Tertiary);
        }

        private void DrawLine(Queue<double> q, double maxV, double w, double h, Color col)
        {
            if (q.Count < 2) return;
            var arr = q.ToArray();
            var pl = new Polyline { Stroke = _pal.Brush(col), StrokeThickness = 2.4, StrokeLineJoin = PenLineJoin.Round };
            double step = w / 59.0;
            double x0 = w - (arr.Length - 1) * step;
            for (int i = 0; i < arr.Length; i++)
            {
                double x = x0 + i * step;
                double y = h - 6 - (h - 14) * Math.Min(1.0, arr[i] / maxV);
                pl.Points.Add(new Point(x, y));
            }
            _sparkCanvas.Children.Add(pl);
        }

        private void ApplyTheme()
        {
            _rootBorder.Background = _pal.Brush(_pal.Surface);
            _rootBorder.BorderBrush = _pal.Brush(_pal.OutlineVariant);
            _rootBorder.BorderThickness = new Thickness(1);
            _titleTb.Foreground = _pal.Brush(_pal.OnSurface);
            _badgeTb.Foreground = _pal.Brush(_pal.OnSecondaryContainer);
            ((Border)_badgeTb.Parent).Background = _pal.Brush(_pal.SecondaryContainer);

            _portTb.Background = _pal.Brush(_pal.SurfaceLow);
            _portTb.Foreground = _pal.Brush(_pal.OnSurface);
            _portTb.CaretBrush = _pal.Brush(_pal.Primary);
            _applyBtn.Background = _pal.Brush(_pal.PrimaryContainer);
            _applyBtn.Foreground = _pal.Brush(_pal.OnPrimaryContainer);
            _fwBtn.Background = _pal.Brush(_pal.SecondaryContainer);
            _fwBtn.Foreground = _pal.Brush(_pal.OnSecondaryContainer);
            _errTb.Foreground = _pal.Brush(_pal.Tertiary);

            _txPill.Background = _pal.Brush(_pal.PrimaryContainer);
            foreach (UIElement ch in ((Panel)_txPill.Child).Children) if (ch is TextBlock) ((TextBlock)ch).Foreground = _pal.Brush(_pal.OnPrimaryContainer);
            _rxPill.Background = _pal.Brush(_pal.TertiaryContainer);
            foreach (UIElement ch in ((Panel)_rxPill.Child).Children) if (ch is TextBlock) ((TextBlock)ch).Foreground = _pal.Brush(_pal.OnTertiaryContainer);

            ((Border)_activePill.Parent).Background = _pal.Brush(_pal.SurfaceLow);
            _activePill.Foreground = _pal.Brush(_pal.OnSurfaceVariant);

            StyleTree(_rootBorder);
            UpdateStatus();
        }

        private void StyleTree(DependencyObject d)
        {
            int n = VisualTreeHelper.GetChildrenCount(d);
            for (int i = 0; i < n; i++)
            {
                var c = VisualTreeHelper.GetChild(d, i);
                var fe = c as FrameworkElement;
                if (fe != null && fe.Tag is string)
                {
                    string t = (string)fe.Tag;
                    if (t == "card" && fe is Border) ((Border)fe).Background = _pal.Brush(_pal.SurfaceContainer);
                    else if (t == "onSurface" && fe is TextBlock) ((TextBlock)fe).Foreground = _pal.Brush(_pal.OnSurface);
                    else if (t == "variantText" && fe is TextBlock) ((TextBlock)fe).Foreground = _pal.Brush(_pal.OnSurfaceVariant);
                    else if (t == "iconBtn" && fe is Button) { ((Button)fe).Background = _pal.Brush(_pal.SurfaceHigh); ((Button)fe).Foreground = _pal.Brush(_pal.OnSurface); }
                    else if (t == "chipBtn" && fe is Button) { ((Button)fe).Background = _pal.Brush(_pal.SurfaceLow); ((Button)fe).Foreground = _pal.Brush(_pal.OnSurface); }
                    else if (t == "emblemBg" && fe is Shape) ((Shape)fe).Fill = _pal.Brush(_pal.PrimaryContainer);
                    else if (t == "emblemFg" && fe is Shape) ((Shape)fe).Stroke = _pal.Brush(_pal.OnPrimaryContainer);
                }
                StyleTree(c);
            }
        }

        private static string FormatSpeed(double mbps)
        {
            if (mbps >= 1000) return string.Format(CultureInfo.InvariantCulture, "{0:F2} Gbps", mbps / 1000.0);
            return string.Format(CultureInfo.InvariantCulture, "{0:F1} Mbps", mbps);
        }

        [STAThread]
        public static void Main()
        {
            var app = new Application();
            app.Run(new HostWindow());
        }
    }
}
