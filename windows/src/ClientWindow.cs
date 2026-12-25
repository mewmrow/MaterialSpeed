using System;
using System.Collections.Generic;
using System.Globalization;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Shapes;
using System.Windows.Threading;

namespace MultiNicApp
{
    public sealed class ClientWindow : Window
    {
        private readonly ClientEngine _engine = new ClientEngine();
        private M3Palette _pal;
        private string _accent = "violet";
        private bool _useMbs = false;
        private int _port = 9000;
        private int _streams = 4;
        private int _duration = 10;

        private Border _rootBorder, _phaseBorder, _summaryBorder;
        private TextBlock _titleTb, _phaseTb, _summaryTb;
        private Button _mbpsBtn, _mbsBtn, _scanBtn, _ctaBtn, _accentBtn, _minBtn, _closeBtn;
        private TextBox _ipsTb, _portTb;
        private Canvas _gaugeCanvas, _waveCanvas, _sparkCanvas;
        private TextBlock _dlVal, _dlUnit, _ulVal, _ulUnit, _pingVal, _jitterVal;
        private StackPanel _linksPanel;
        private readonly List<Button> _streamChips = new List<Button>();
        private readonly List<Button> _durChips = new List<Button>();

        // Smooth 60 FPS gauge + wave animation state
        private readonly DispatcherTimer _animTimer;
        private double _targetMbps, _curMbps, _targetFrac, _curFrac;
        private double _targetProg, _curProg, _wavePhase, _waveAmp;
        private bool _isRunningUi, _isUlTone;
        private string _subHint = "";
        private double _lastDl, _lastUl, _lastPing, _lastJitter;
        private bool _hasResults;
        private readonly List<double> _sparkTotal = new List<double>();
        private readonly List<double[]> _sparkLinks = new List<double[]>();

        private static readonly double[] TICKS = { 0, 100, 500, 1000, 2500, 5000, 10000 };
        private static readonly string[] TICK_LBL = { "0", "100M", "500M", "1G", "2.5G", "5G", "10G" };

        public ClientWindow()
        {
            Title = "MaterialClient";
            Width = 900;
            Height = 620;
            MinWidth = 800;
            MinHeight = 560;
            WindowStartupLocation = WindowStartupLocation.CenterScreen;
            WindowStyle = WindowStyle.None;
            AllowsTransparency = true;
            Background = Brushes.Transparent;

            _pal = ThemeSystem.Get(_accent, ThemeSystem.IsSystemDark());
            BuildUi();
            ApplyTheme();

            _animTimer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(16) };
            _animTimer.Tick += (s, e) => OnAnimTick();
            _animTimer.Start();

            Loaded += (s, e) => RunLanScan(true);
            Closed += (s, e) => { _animTimer.Stop(); _engine.Stop(); };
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
            _titleTb = new TextBlock { Text = "MaterialClient", FontSize = 21, FontWeight = FontWeights.Bold, VerticalAlignment = VerticalAlignment.Center, Margin = new Thickness(12, 0, 0, 0) };
            brand.Children.Add(_titleTb);
            top.Children.Add(brand);

            var rightTop = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
            Grid.SetColumn(rightTop, 2);

            var unitWrap = new Border { CornerRadius = new CornerRadius(18), Padding = new Thickness(3), Margin = new Thickness(0, 0, 8, 0), Tag = "unitWrap" };
            var uSp = new StackPanel { Orientation = Orientation.Horizontal };
            _mbpsBtn = MakeSegBtn("Mbps", () => SetUnit(false));
            _mbsBtn = MakeSegBtn("MB/s", () => SetUnit(true));
            uSp.Children.Add(_mbpsBtn);
            uSp.Children.Add(_mbsBtn);
            unitWrap.Child = uSp;
            rightTop.Children.Add(unitWrap);

            _accentBtn = MakeIconBtn("\u2699", CycleAccent);
            _accentBtn.ToolTip = "Cycle M3 accent color";
            _minBtn = MakeIconBtn("\u2014", () => WindowState = WindowState.Minimized);
            _closeBtn = MakeIconBtn("\u2715", () => Close());
            rightTop.Children.Add(_accentBtn);
            rightTop.Children.Add(_minBtn);
            rightTop.Children.Add(_closeBtn);
            top.Children.Add(rightTop);

            // BODY 2 COLUMNS
            var body = new Grid();
            Grid.SetRow(body, 1);
            body.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(410) });
            body.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(14) });
            body.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            outer.Children.Add(body);

            // LEFT: HERO GAUGE CARD
            var hero = MakeCard(0);
            var hGrid = new Grid();
            hGrid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
            hGrid.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
            hGrid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
            hGrid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
            hGrid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
            hero.Child = hGrid;
            body.Children.Add(hero);

            var heroHdr = new DockPanel();
            _phaseBorder = new Border { CornerRadius = new CornerRadius(14), Padding = new Thickness(12, 5, 12, 5) };
            _phaseTb = new TextBlock { Text = "\u25CF Ready", FontSize = 12, FontWeight = FontWeights.SemiBold };
            _phaseBorder.Child = _phaseTb;
            DockPanel.SetDock(_phaseBorder, Dock.Left);
            heroHdr.Children.Add(_phaseBorder);

            _summaryBorder = new Border { CornerRadius = new CornerRadius(14), Padding = new Thickness(11, 5, 11, 5), HorizontalAlignment = HorizontalAlignment.Right };
            _summaryTb = new TextBlock { Text = ":9000 \u00B7 4s", FontSize = 11.5, FontWeight = FontWeights.SemiBold };
            _summaryBorder.Child = _summaryTb;
            heroHdr.Children.Add(_summaryBorder);
            hGrid.Children.Add(heroHdr);

            _gaugeCanvas = new Canvas { MinHeight = 230, Margin = new Thickness(0, 6, 0, 0) };
            Grid.SetRow(_gaugeCanvas, 1);
            hGrid.Children.Add(_gaugeCanvas);

            _waveCanvas = new Canvas { Height = 18, Margin = new Thickness(0, 4, 0, 10) };
            Grid.SetRow(_waveCanvas, 2);
            hGrid.Children.Add(_waveCanvas);

            _sparkCanvas = new Canvas { Height = 74, Margin = new Thickness(0, 0, 0, 14), ClipToBounds = true };
            Grid.SetRow(_sparkCanvas, 3);
            hGrid.Children.Add(_sparkCanvas);

            _ctaBtn = new Button { Content = "\u25B6  Start Test", Height = 50, FontSize = 15, FontWeight = FontWeights.Bold, BorderThickness = new Thickness(0), Cursor = Cursors.Hand };
            _ctaBtn.Template = BuildRoundedTemplate(25);
            _ctaBtn.Click += (s, e) => OnCtaClick();
            Grid.SetRow(_ctaBtn, 4);
            hGrid.Children.Add(_ctaBtn);

            // RIGHT COLUMN
            var rightCol = new Grid();
            Grid.SetColumn(rightCol, 2);
            rightCol.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
            rightCol.RowDefinitions.Add(new RowDefinition { Height = new GridLength(12) });
            rightCol.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
            rightCol.RowDefinitions.Add(new RowDefinition { Height = new GridLength(12) });
            rightCol.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
            body.Children.Add(rightCol);

            // 1. HOST IPS + CONFIG CARD
            var hostCard = MakeCard(0);
            var hSp = new StackPanel();
            var hTop = new DockPanel { Margin = new Thickness(0, 0, 0, 8) };
            var ht = new TextBlock { Text = "Host IPs", FontSize = 15, FontWeight = FontWeights.SemiBold, VerticalAlignment = VerticalAlignment.Center, Tag = "onSurface" };
            DockPanel.SetDock(ht, Dock.Left);
            hTop.Children.Add(ht);
            _scanBtn = MakeChipBtn("Scan LAN", () => RunLanScan(false));
            _scanBtn.HorizontalAlignment = HorizontalAlignment.Right;
            _scanBtn.Tag = "primaryChip";
            hTop.Children.Add(_scanBtn);
            hSp.Children.Add(hTop);

            _ipsTb = new TextBox
            {
                Text = "", FontSize = 13.5, FontWeight = FontWeights.SemiBold,
                Padding = new Thickness(12, 9, 12, 9), BorderThickness = new Thickness(0),
                ToolTip = "Single IP or comma-separated list (e.g. 10.0.1.1, 10.0.2.1)"
            };
            hSp.Children.Add(_ipsTb);

            // Compact inline config row: Port + Streams + Duration
            var cfgGrid = new Grid { Margin = new Thickness(0, 10, 0, 0) };
            cfgGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            cfgGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(12) });
            cfgGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            cfgGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(10) });
            cfgGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });

            var pBox = new StackPanel();
            pBox.Children.Add(new TextBlock { Text = "PORT", FontSize = 10, FontWeight = FontWeights.SemiBold, Margin = new Thickness(0, 0, 0, 4), Tag = "variantText" });
            _portTb = new TextBox { Text = "9000", Width = 68, FontSize = 12.5, FontWeight = FontWeights.SemiBold, Padding = new Thickness(8, 5, 8, 5), BorderThickness = new Thickness(0) };
            pBox.Children.Add(_portTb);
            cfgGrid.Children.Add(pBox);

            var sBox = new StackPanel();
            Grid.SetColumn(sBox, 2);
            sBox.Children.Add(new TextBlock { Text = "STREAMS / LINK", FontSize = 10, FontWeight = FontWeights.SemiBold, Margin = new Thickness(0, 0, 0, 4), Tag = "variantText" });
            var sRow = new StackPanel { Orientation = Orientation.Horizontal };
            foreach (int sv in new[] { 1, 2, 4, 8 })
            {
                int val = sv;
                var b = MakeMiniChip(sv.ToString(), () => { _streams = val; StyleConfigChips(); });
                b.Tag = val;
                _streamChips.Add(b);
                sRow.Children.Add(b);
            }
            sBox.Children.Add(sRow);
            cfgGrid.Children.Add(sBox);

            var dBox = new StackPanel();
            Grid.SetColumn(dBox, 4);
            dBox.Children.Add(new TextBlock { Text = "DURATION", FontSize = 10, FontWeight = FontWeights.SemiBold, Margin = new Thickness(0, 0, 0, 4), Tag = "variantText" });
            var dRow = new StackPanel { Orientation = Orientation.Horizontal };
            foreach (int dv in new[] { 5, 10, 15 })
            {
                int val = dv;
                var b = MakeMiniChip(dv + "s", () => { _duration = val; StyleConfigChips(); });
                b.Tag = val;
                _durChips.Add(b);
                dRow.Children.Add(b);
            }
            dBox.Children.Add(dRow);
            cfgGrid.Children.Add(dBox);

            hSp.Children.Add(cfgGrid);
            hostCard.Child = hSp;
            rightCol.Children.Add(hostCard);

            // 2. 2x2 METRICS GRID
            var metGrid = new Grid();
            Grid.SetRow(metGrid, 2);
            metGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            metGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(10) });
            metGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            metGrid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
            metGrid.RowDefinitions.Add(new RowDefinition { Height = new GridLength(10) });
            metGrid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });

            metGrid.Children.Add(MakeMetricCard("\u2193", "Download", "Mbps", "primaryPill", out _dlVal, out _dlUnit));
            var ulC = MakeMetricCard("\u2191", "Upload", "Mbps", "tertiaryPill", out _ulVal, out _ulUnit);
            Grid.SetColumn(ulC, 2); metGrid.Children.Add(ulC);

            TextBlock dummy;
            var pgC = MakeMetricCard("\u23F1", "Ping", "ms", "secondaryPill", out _pingVal, out dummy);
            Grid.SetRow(pgC, 2); metGrid.Children.Add(pgC);
            var jtC = MakeMetricCard("\u223F", "Jitter", "ms", "secondaryPill", out _jitterVal, out dummy);
            Grid.SetRow(jtC, 2); Grid.SetColumn(jtC, 2); metGrid.Children.Add(jtC);
            rightCol.Children.Add(metGrid);

            // 3. LIVE LINKS BREAKDOWN CARD
            var linksCard = MakeCard(0);
            Grid.SetRow(linksCard, 4);
            var lGrid = new Grid();
            lGrid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
            lGrid.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
            lGrid.Children.Add(new TextBlock { Text = "Aggregated Links", FontSize = 14.5, FontWeight = FontWeights.SemiBold, Margin = new Thickness(0, 0, 0, 8), Tag = "onSurface" });
            var lScroll = new ScrollViewer { VerticalScrollBarVisibility = ScrollBarVisibility.Auto };
            Grid.SetRow(lScroll, 1);
            _linksPanel = new StackPanel();
            lScroll.Content = _linksPanel;
            lGrid.Children.Add(lScroll);
            linksCard.Child = lGrid;
            rightCol.Children.Add(linksCard);
        }

        private Border MakeMetricCard(string icon, string label, string unit, string badgeTag, out TextBlock valTb, out TextBlock unitTb)
        {
            var card = new Border { CornerRadius = new CornerRadius(20), Padding = new Thickness(14, 12, 14, 12), Tag = "card" };
            var sp = new StackPanel();
            var hdr = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
            var ic = new Border { Width = 26, Height = 26, CornerRadius = new CornerRadius(9), Margin = new Thickness(0, 0, 8, 0), Tag = badgeTag };
            ic.Child = new TextBlock { Text = icon, FontSize = 13, FontWeight = FontWeights.Bold, HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center, Tag = badgeTag + "Fg" };
            hdr.Children.Add(ic);
            hdr.Children.Add(new TextBlock { Text = label, FontSize = 12.5, FontWeight = FontWeights.SemiBold, VerticalAlignment = VerticalAlignment.Center, Tag = "variantText" });
            sp.Children.Add(hdr);

            var vr = new StackPanel { Orientation = Orientation.Horizontal, Margin = new Thickness(0, 8, 0, 0) };
            valTb = new TextBlock { Text = "--", FontSize = 23, FontWeight = FontWeights.Bold, Tag = "onSurface" };
            unitTb = new TextBlock { Text = " " + unit, FontSize = 12, FontWeight = FontWeights.SemiBold, VerticalAlignment = VerticalAlignment.Bottom, Margin = new Thickness(2, 0, 0, 3), Tag = "variantText" };
            vr.Children.Add(valTb);
            vr.Children.Add(unitTb);
            sp.Children.Add(vr);
            card.Child = sp;
            return card;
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
            c.Children.Add(new Line { X1 = 10, Y1 = 15, X2 = 20, Y2 = 15, StrokeThickness = 2.8, StrokeStartLineCap = PenLineCap.Round, StrokeEndLineCap = PenLineCap.Round, Tag = "emblemFg" });
            c.Children.Add(new Line { X1 = 12, Y1 = 23, X2 = 22, Y2 = 23, StrokeThickness = 2.8, StrokeStartLineCap = PenLineCap.Round, StrokeEndLineCap = PenLineCap.Round, Tag = "emblemFg" });
            c.Children.Add(new Polygon { Points = new PointCollection { new Point(21, 12), new Point(29, 19), new Point(21, 26) }, Tag = "emblemAccent" });
            return c;
        }

        private Border MakeCard(double bot) { return new Border { CornerRadius = new CornerRadius(24), Padding = new Thickness(16), Margin = new Thickness(0, 0, 0, bot), Tag = "card" }; }
        private Button MakeSegBtn(string t, Action a)
        {
            var b = new Button { Content = t, Padding = new Thickness(11, 5, 11, 5), FontSize = 11.5, FontWeight = FontWeights.Bold, BorderThickness = new Thickness(0), Cursor = Cursors.Hand };
            b.Template = BuildRoundedTemplate(14); b.Click += (s, e) => a(); return b;
        }
        private Button MakeIconBtn(string g, Action a)
        {
            var b = new Button { Content = g, Width = 36, Height = 36, FontSize = 14, Margin = new Thickness(6, 0, 0, 0), BorderThickness = new Thickness(0), Cursor = Cursors.Hand, Tag = "iconBtn" };
            b.Template = BuildRoundedTemplate(18); b.Click += (s, e) => a(); return b;
        }
        private Button MakeChipBtn(string t, Action a)
        {
            var b = new Button { Content = t, Padding = new Thickness(12, 6, 12, 6), FontSize = 12, FontWeight = FontWeights.SemiBold, BorderThickness = new Thickness(0), Cursor = Cursors.Hand };
            b.Template = BuildRoundedTemplate(14); b.Click += (s, e) => a(); return b;
        }
        private Button MakeMiniChip(string t, Action a)
        {
            var b = new Button { Content = t, Padding = new Thickness(8, 5, 8, 5), Margin = new Thickness(0, 0, 4, 0), FontSize = 11.5, FontWeight = FontWeights.SemiBold, BorderThickness = new Thickness(0), Cursor = Cursors.Hand };
            b.Template = BuildRoundedTemplate(10); b.Click += (s, e) => a(); return b;
        }
        private ControlTemplate BuildRoundedTemplate(double r)
        {
            var tpl = new ControlTemplate(typeof(Button));
            var bd = new FrameworkElementFactory(typeof(Border));
            bd.SetValue(Border.CornerRadiusProperty, new CornerRadius(r));
            bd.SetBinding(Border.BackgroundProperty, new System.Windows.Data.Binding("Background") { RelativeSource = System.Windows.Data.RelativeSource.TemplatedParent });
            var cp = new FrameworkElementFactory(typeof(ContentPresenter));
            cp.SetValue(ContentPresenter.HorizontalAlignmentProperty, HorizontalAlignment.Center);
            cp.SetValue(ContentPresenter.VerticalAlignmentProperty, VerticalAlignment.Center);
            cp.SetBinding(ContentPresenter.MarginProperty, new System.Windows.Data.Binding("Padding") { RelativeSource = System.Windows.Data.RelativeSource.TemplatedParent });
            bd.AppendChild(cp);
            tpl.VisualTree = bd;
            return tpl;
        }

        private int ReadPort() { int p; return (int.TryParse(_portTb.Text.Trim(), out p) && p >= 1 && p <= 65535) ? p : 9000; }

        private void SetUnit(bool mbs)
        {
            _useMbs = mbs;
            ApplyUnitStyles();
            if (_hasResults) RenderMetrics(_lastDl, _lastUl, _lastPing, _lastJitter);
        }

        private void CycleAccent()
        {
            string[] keys = { "violet", "blue", "teal", "coral", "green" };
            _accent = keys[(Array.IndexOf(keys, _accent) + 1) % keys.Length];
            _pal = ThemeSystem.Get(_accent, ThemeSystem.IsSystemDark());
            ApplyTheme();
        }

        private void RunLanScan(bool silent)
        {
            if (_engine.IsRunning) return;
            _port = ReadPort();
            _scanBtn.Content = "Scanning...";
            int p = _port;
            System.Threading.ThreadPool.QueueUserWorkItem(_ => {
                var found = ClientEngine.ScanLan(p, 750);
                Dispatcher.BeginInvoke(new Action(() => {
                    _scanBtn.Content = "Scan LAN";
                    if (found.Count > 0) _ipsTb.Text = string.Join(", ", found.ToArray());
                    else if (!silent) _phaseTb.Text = "\u25CF No host on :" + p;
                }));
            });
        }

        private void OnCtaClick()
        {
            if (_engine.IsRunning) { _engine.Stop(); return; }
            _port = ReadPort();
            string raw = _ipsTb.Text.Trim();
            if (string.IsNullOrEmpty(raw)) { _phaseTb.Text = "\u25CF Enter Host IP"; return; }

            _hasResults = false;
            _sparkTotal.Clear(); _sparkLinks.Clear();
            _linksPanel.Children.Clear();
            _dlVal.Text = "--"; _ulVal.Text = "--"; _pingVal.Text = "--"; _jitterVal.Text = "--";

            _isRunningUi = true;
            _isUlTone = false;
            _ctaBtn.Content = "\u25A0  Stop";
            _ctaBtn.Template = BuildRoundedTemplate(16);
            _ctaBtn.Background = _pal.Brush(_pal.TertiaryContainer);
            _ctaBtn.Foreground = _pal.Brush(_pal.OnTertiaryContainer);
            _phaseTb.Text = "\u25CF Connecting";

            _engine.StartTest(raw, _port, _streams, _duration,
                s => Dispatcher.BeginInvoke(new Action(() => OnSnap(s))),
                (s, c, e) => Dispatcher.BeginInvoke(new Action(() => OnDone(s, c, e))));
        }

        private void OnSnap(ClientSnapshot s)
        {
            bool ul = s.Phase == ClientEngine.PHASE_UL;
            _isUlTone = ul;
            _targetProg = s.Progress;

            if (s.Phase == ClientEngine.PHASE_PING)
            {
                _phaseTb.Text = "\u25CF Ping";
                if (s.PingMs > 0) { _pingVal.Text = FmtMs(s.PingMs); _jitterVal.Text = FmtMs(s.JitterMs); }
                return;
            }

            _phaseTb.Text = ul ? "\u25CF Upload" : "\u25CF Download";
            _summaryTb.Text = s.ActiveLinks + (s.ActiveLinks == 1 ? " link" : " links") + " \u00B7 " + s.ActiveStreams + " streams";
            _targetMbps = s.TotalMbps;
            _targetFrac = MapMbps(s.TotalMbps);
            _subHint = "Peak " + FmtShort(s.PeakMbps);

            _sparkTotal.Add(s.TotalMbps);
            _sparkLinks.Add(s.PerLinkMbps);
            if (_sparkTotal.Count > 80) { _sparkTotal.RemoveAt(0); _sparkLinks.RemoveAt(0); }
            DrawSparkline();

            if (s.Phase == ClientEngine.PHASE_DL) { _lastDl = s.DlFinalMbps; _dlVal.Text = FmtMetric(s.DlFinalMbps); }
            else { _lastDl = s.DlFinalMbps; _lastUl = s.UlFinalMbps; _dlVal.Text = FmtMetric(s.DlFinalMbps); _ulVal.Text = FmtMetric(s.UlFinalMbps); }
            if (s.PingMs > 0) { _lastPing = s.PingMs; _lastJitter = s.JitterMs; _pingVal.Text = FmtMs(s.PingMs); _jitterVal.Text = FmtMs(s.JitterMs); }

            RenderLinkBars(s.PerLinkLabels, s.PerLinkMbps);
        }

        private void OnDone(ClientSnapshot s, bool cancelled, string err)
        {
            _isRunningUi = false;
            _ctaBtn.Template = BuildRoundedTemplate(25);
            _ctaBtn.Background = _pal.Brush(_pal.Primary);
            _ctaBtn.Foreground = _pal.Brush(_pal.OnPrimary);

            if (!string.IsNullOrEmpty(err))
            {
                _phaseTb.Text = "\u25CF " + err;
                _ctaBtn.Content = "\u25B6  Start Test";
                _targetMbps = 0; _targetFrac = 0; _targetProg = 0;
                return;
            }
            if (cancelled || s == null)
            {
                _phaseTb.Text = "\u25CF Stopped";
                _ctaBtn.Content = "\u25B6  Start Test";
                _targetMbps = 0; _targetFrac = 0; _targetProg = 0;
                return;
            }

            _hasResults = true;
            _lastDl = s.DlFinalMbps; _lastUl = s.UlFinalMbps; _lastPing = s.PingMs; _lastJitter = s.JitterMs;
            _isUlTone = false;
            _targetMbps = s.DlFinalMbps;
            _targetFrac = MapMbps(s.DlFinalMbps);
            _targetProg = 1.0;
            _subHint = "UL " + FmtShort(s.UlFinalMbps) + " \u00B7 Peak " + FmtShort(s.PeakMbps);
            _phaseTb.Text = "\u25CF Done";
            _ctaBtn.Content = "\u25B6  Run Again";
            RenderMetrics(_lastDl, _lastUl, _lastPing, _lastJitter);
            RenderLinkBars(s.PerLinkLabels, s.PerLinkMbps);
        }

        private void RenderLinkBars(string[] labels, double[] speeds)
        {
            if (labels == null || speeds == null) return;
            _linksPanel.Children.Clear();
            double maxL = 100;
            foreach (var v in speeds) if (v > maxL) maxL = v;
            double scale = maxL <= 1050 ? 1000 : (maxL <= 2600 ? 2500 : maxL * 1.1);

            for (int i = 0; i < Math.Min(labels.Length, speeds.Length); i++)
            {
                var acc = _pal.LinkAccent(i);
                var sp = new StackPanel { Margin = new Thickness(0, 0, 0, 8) };
                var top = new DockPanel { Margin = new Thickness(0, 0, 0, 4) };
                top.Children.Add(new TextBlock { Text = labels[i], FontSize = 12, Foreground = _pal.Brush(_pal.OnSurfaceVariant) });
                top.Children.Add(new TextBlock { Text = FmtShort(speeds[i]), FontSize = 12.5, FontWeight = FontWeights.Bold, Foreground = _pal.Brush(acc), HorizontalAlignment = HorizontalAlignment.Right });
                sp.Children.Add(top);

                var track = new Grid { Height = 7 };
                track.Children.Add(new Border { CornerRadius = new CornerRadius(3.5), Background = _pal.Brush(_pal.SurfaceHighest) });
                double frac = Math.Max(0.02, Math.Min(1.0, speeds[i] / scale));
                var fillGrid = new Grid();
                fillGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(frac, GridUnitType.Star) });
                fillGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(Math.Max(0.001, 1.0 - frac), GridUnitType.Star) });
                fillGrid.Children.Add(new Border { CornerRadius = new CornerRadius(3.5), Background = _pal.Brush(acc) });
                track.Children.Add(fillGrid);
                sp.Children.Add(track);
                _linksPanel.Children.Add(sp);
            }
        }

        private void OnAnimTick()
        {
            _curMbps += (_targetMbps - _curMbps) * 0.16;
            _curFrac += (_targetFrac - _curFrac) * 0.16;
            _curProg += (_targetProg - _curProg) * 0.16;
            double targetAmp = _isRunningUi ? 4.2 : 0.0;
            _waveAmp += (targetAmp - _waveAmp) * 0.14;
            if (_waveAmp > 0.05) _wavePhase += 0.22;
            DrawGauge();
            DrawWave();
        }

        private void DrawGauge()
        {
            double w = _gaugeCanvas.ActualWidth, h = _gaugeCanvas.ActualHeight;
            if (w <= 20 || h <= 20) return;
            _gaugeCanvas.Children.Clear();

            double r = Math.Min((w - 76) * 0.5, (h - 46) / 1.52);
            r = Math.Max(60, r);
            double cx = w * 0.5;
            double cy = (h - (r * 1.52 + 46)) * 0.5 + 26 + r;

            // Track arc (150 deg to 390 deg)
            _gaugeCanvas.Children.Add(BuildArcPath(cx, cy, r, 150, 390, 15, _pal.SurfaceHighest));

            // Tick labels
            double tickR = r + 20;
            for (int i = 0; i < TICK_LBL.Length; i++)
            {
                double deg = 150.0 + (240.0 * i) / (TICK_LBL.Length - 1);
                double rad = deg * Math.PI / 180.0;
                var tb = new TextBlock { Text = TICK_LBL[i], FontSize = 10.5, FontWeight = FontWeights.SemiBold, Foreground = _pal.Brush(_pal.OnSurfaceVariant) };
                tb.Measure(new Size(60, 20));
                Canvas.SetLeft(tb, cx + Math.Cos(rad) * tickR - tb.DesiredSize.Width * 0.5);
                Canvas.SetTop(tb, cy + Math.Sin(rad) * tickR - tb.DesiredSize.Height * 0.5);
                _gaugeCanvas.Children.Add(tb);
            }

            // Active arc
            Color actCol = _isUlTone ? _pal.Tertiary : _pal.Primary;
            double sweep = Math.Max(0, Math.Min(1, _curFrac)) * 240.0;
            if (sweep > 0.6)
            {
                _gaugeCanvas.Children.Add(BuildArcPath(cx, cy, r, 150, 150 + sweep, 15, actCol));
            }

            // Hero readout
            double disp = _useMbs ? (_curMbps / 8.0) : _curMbps;
            string num = disp >= 1000 ? disp.ToString("F0", CultureInfo.InvariantCulture) : disp.ToString("F1", CultureInfo.InvariantCulture);
            var vTb = new TextBlock { Text = num, FontSize = num.Length >= 5 ? 38 : 44, FontWeight = FontWeights.Bold, Foreground = _pal.Brush(_pal.OnSurface) };
            vTb.Measure(new Size(300, 80));
            Canvas.SetLeft(vTb, cx - vTb.DesiredSize.Width * 0.5);
            Canvas.SetTop(vTb, cy - vTb.DesiredSize.Height * 0.55);
            _gaugeCanvas.Children.Add(vTb);

            var uTb = new TextBlock { Text = _useMbs ? "MB/s" : "Mbps", FontSize = 13.5, FontWeight = FontWeights.SemiBold, Foreground = _pal.Brush(actCol) };
            uTb.Measure(new Size(100, 30));
            Canvas.SetLeft(uTb, cx - uTb.DesiredSize.Width * 0.5);
            Canvas.SetTop(uTb, cy + 20);
            _gaugeCanvas.Children.Add(uTb);

            string hint = (!_useMbs && _curMbps >= 1000) ? string.Format(CultureInfo.InvariantCulture, "{0:F2} Gbps", _curMbps / 1000.0) : _subHint;
            if (!string.IsNullOrEmpty(hint))
            {
                var sTb = new TextBlock { Text = hint, FontSize = 11.5, FontWeight = FontWeights.SemiBold, Foreground = _pal.Brush(_pal.OnSurfaceVariant) };
                sTb.Measure(new Size(260, 24));
                Canvas.SetLeft(sTb, cx - sTb.DesiredSize.Width * 0.5);
                Canvas.SetTop(sTb, cy + r * 0.52);
                _gaugeCanvas.Children.Add(sTb);
            }
        }

        private Path BuildArcPath(double cx, double cy, double r, double startDeg, double endDeg, double stroke, Color col)
        {
            double a1 = startDeg * Math.PI / 180.0, a2 = endDeg * Math.PI / 180.0;
            var p1 = new Point(cx + Math.Cos(a1) * r, cy + Math.Sin(a1) * r);
            var p2 = new Point(cx + Math.Cos(a2) * r, cy + Math.Sin(a2) * r);
            bool large = (endDeg - startDeg) > 180.0;
            var fig = new PathFigure { StartPoint = p1, IsClosed = false };
            fig.Segments.Add(new ArcSegment(p2, new Size(r, r), 0, large, SweepDirection.Clockwise, true));
            var geo = new PathGeometry(); geo.Figures.Add(fig);
            return new Path { Data = geo, Stroke = _pal.Brush(col), StrokeThickness = stroke, StrokeStartLineCap = PenLineCap.Round, StrokeEndLineCap = PenLineCap.Round };
        }

        private void DrawWave()
        {
            double w = _waveCanvas.ActualWidth, h = _waveCanvas.ActualHeight;
            if (w <= 8 || h <= 4) return;
            _waveCanvas.Children.Clear();
            double cy = h * 0.5, x0 = 4, x1 = w - 4, split = x0 + (x1 - x0) * _curProg;
            Color col = _isUlTone ? _pal.Tertiary : _pal.Primary;

            if (split + 6 < x1)
            {
                _waveCanvas.Children.Add(new Line { X1 = split + 6, Y1 = cy, X2 = x1, Y2 = cy, Stroke = _pal.Brush(_pal.SurfaceHighest), StrokeThickness = 4, StrokeStartLineCap = PenLineCap.Round, StrokeEndLineCap = PenLineCap.Round });
            }
            if (split > x0 + 1)
            {
                var pl = new Polyline { Stroke = _pal.Brush(col), StrokeThickness = 4, StrokeStartLineCap = PenLineCap.Round, StrokeEndLineCap = PenLineCap.Round };
                for (double x = x0; x <= split; x += 3)
                {
                    double fade = Math.Min(1.0, Math.Min((x - x0) / 10.0, (split - x) / 10.0));
                    if (fade < 0) fade = 0;
                    double y = cy + Math.Sin((x / 22.0) * 2.0 * Math.PI - _wavePhase) * _waveAmp * fade;
                    pl.Points.Add(new Point(x, y));
                }
                _waveCanvas.Children.Add(pl);
            }
        }

        private void DrawSparkline()
        {
            double w = _sparkCanvas.ActualWidth, h = _sparkCanvas.ActualHeight;
            if (w <= 8 || h <= 8) return;
            _sparkCanvas.Children.Clear();
            _sparkCanvas.Children.Add(new Rectangle { Width = w, Height = h, RadiusX = 14, RadiusY = 14, Fill = _pal.Brush(_pal.SurfaceHigh) });
            if (_sparkTotal.Count < 2) return;

            double maxV = 50;
            foreach (var v in _sparkTotal) if (v > maxV) maxV = v;
            maxV *= 1.15;
            double step = w / 79.0;
            double x0 = w - (_sparkTotal.Count - 1) * step;

            int lc = _sparkLinks.Count > 0 ? _sparkLinks[_sparkLinks.Count - 1].Length : 0;
            if (lc > 1)
            {
                for (int li = 0; li < lc; li++)
                {
                    var pl = new Polyline { Stroke = _pal.Brush(Color.FromArgb(130, _pal.LinkAccent(li).R, _pal.LinkAccent(li).G, _pal.LinkAccent(li).B)), StrokeThickness = 1.4 };
                    for (int i = 0; i < _sparkTotal.Count; i++)
                    {
                        double v = li < _sparkLinks[i].Length ? _sparkLinks[i][li] : 0;
                        pl.Points.Add(new Point(x0 + i * step, h - 5 - (h - 14) * Math.Min(1, v / maxV)));
                    }
                    _sparkCanvas.Children.Add(pl);
                }
            }

            Color col = _isUlTone ? _pal.Tertiary : _pal.Primary;
            var mainPl = new Polyline { Stroke = _pal.Brush(col), StrokeThickness = 2.4 };
            for (int i = 0; i < _sparkTotal.Count; i++)
                mainPl.Points.Add(new Point(x0 + i * step, h - 5 - (h - 14) * Math.Min(1, _sparkTotal[i] / maxV)));
            _sparkCanvas.Children.Add(mainPl);
        }

        private static double MapMbps(double mbps)
        {
            if (mbps <= 0) return 0;
            int segs = TICKS.Length - 1;
            for (int i = 0; i < segs; i++)
            {
                if (mbps <= TICKS[i + 1]) return (i + (mbps - TICKS[i]) / (TICKS[i + 1] - TICKS[i])) / segs;
            }
            return 1.0;
        }

        private void RenderMetrics(double dl, double ul, double p, double j)
        {
            _dlVal.Text = FmtMetric(dl); _ulVal.Text = FmtMetric(ul); _pingVal.Text = FmtMs(p); _jitterVal.Text = FmtMs(j);
        }
        private string FmtMetric(double mbps)
        {
            double v = _useMbs ? mbps / 8.0 : mbps;
            return v >= 1000 ? v.ToString("F0", CultureInfo.InvariantCulture) : v.ToString("F1", CultureInfo.InvariantCulture);
        }
        private string FmtShort(double mbps)
        {
            if (_useMbs) return string.Format(CultureInfo.InvariantCulture, "{0:F1} MB/s", mbps / 8.0);
            if (mbps >= 1000) return string.Format(CultureInfo.InvariantCulture, "{0:F2} Gbps", mbps / 1000.0);
            return string.Format(CultureInfo.InvariantCulture, "{0:F1} Mbps", mbps);
        }
        private static string FmtMs(double ms) { return ms >= 10 ? ms.ToString("F1", CultureInfo.InvariantCulture) : ms.ToString("F2", CultureInfo.InvariantCulture); }

        private void ApplyUnitStyles()
        {
            _mbpsBtn.Background = _useMbs ? Brushes.Transparent : _pal.Brush(_pal.Primary);
            _mbpsBtn.Foreground = _pal.Brush(_useMbs ? _pal.OnSurfaceVariant : _pal.OnPrimary);
            _mbsBtn.Background = _useMbs ? _pal.Brush(_pal.Primary) : Brushes.Transparent;
            _mbsBtn.Foreground = _pal.Brush(_useMbs ? _pal.OnPrimary : _pal.OnSurfaceVariant);
            string u = _useMbs ? " MB/s" : " Mbps";
            _dlUnit.Text = u; _ulUnit.Text = u;
        }

        private void StyleConfigChips()
        {
            foreach (var b in _streamChips)
            {
                bool a = (int)b.Tag == _streams;
                b.Background = _pal.Brush(a ? _pal.Primary : _pal.SurfaceLow);
                b.Foreground = _pal.Brush(a ? _pal.OnPrimary : _pal.OnSurfaceVariant);
            }
            foreach (var b in _durChips)
            {
                bool a = (int)b.Tag == _duration;
                b.Background = _pal.Brush(a ? _pal.Primary : _pal.SurfaceLow);
                b.Foreground = _pal.Brush(a ? _pal.OnPrimary : _pal.OnSurfaceVariant);
            }
            _summaryTb.Text = ":" + ReadPort() + " \u00B7 " + _streams + "s";
        }

        private void ApplyTheme()
        {
            _rootBorder.Background = _pal.Brush(_pal.Surface);
            _rootBorder.BorderBrush = _pal.Brush(_pal.OutlineVariant);
            _rootBorder.BorderThickness = new Thickness(1);
            _titleTb.Foreground = _pal.Brush(_pal.OnSurface);

            _phaseBorder.Background = _pal.Brush(_pal.SurfaceHigh);
            _phaseTb.Foreground = _pal.Brush(_pal.OnSurface);
            _summaryBorder.Background = _pal.Brush(_pal.SurfaceHigh);
            _summaryTb.Foreground = _pal.Brush(_pal.OnSurfaceVariant);

            _ipsTb.Background = _pal.Brush(_pal.SurfaceLow);
            _ipsTb.Foreground = _pal.Brush(_pal.OnSurface);
            _ipsTb.CaretBrush = _pal.Brush(_pal.Primary);
            _portTb.Background = _pal.Brush(_pal.SurfaceLow);
            _portTb.Foreground = _pal.Brush(_pal.OnSurface);
            _portTb.CaretBrush = _pal.Brush(_pal.Primary);

            _ctaBtn.Background = _pal.Brush(_isRunningUi ? _pal.TertiaryContainer : _pal.Primary);
            _ctaBtn.Foreground = _pal.Brush(_isRunningUi ? _pal.OnTertiaryContainer : _pal.OnPrimary);

            StyleTree(_rootBorder);
            ApplyUnitStyles();
            StyleConfigChips();
            DrawSparkline();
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
                    else if (t == "unitWrap" && fe is Border) ((Border)fe).Background = _pal.Brush(_pal.SurfaceHigh);
                    else if (t == "primaryPill" && fe is Border) ((Border)fe).Background = _pal.Brush(_pal.PrimaryContainer);
                    else if (t == "primaryPillFg" && fe is TextBlock) ((TextBlock)fe).Foreground = _pal.Brush(_pal.OnPrimaryContainer);
                    else if (t == "tertiaryPill" && fe is Border) ((Border)fe).Background = _pal.Brush(_pal.TertiaryContainer);
                    else if (t == "tertiaryPillFg" && fe is TextBlock) ((TextBlock)fe).Foreground = _pal.Brush(_pal.OnTertiaryContainer);
                    else if (t == "secondaryPill" && fe is Border) ((Border)fe).Background = _pal.Brush(_pal.SecondaryContainer);
                    else if (t == "secondaryPillFg" && fe is TextBlock) ((TextBlock)fe).Foreground = _pal.Brush(_pal.OnSecondaryContainer);
                    else if (t == "onSurface" && fe is TextBlock) ((TextBlock)fe).Foreground = _pal.Brush(_pal.OnSurface);
                    else if (t == "variantText" && fe is TextBlock) ((TextBlock)fe).Foreground = _pal.Brush(_pal.OnSurfaceVariant);
                    else if (t == "iconBtn" && fe is Button) { ((Button)fe).Background = _pal.Brush(_pal.SurfaceHigh); ((Button)fe).Foreground = _pal.Brush(_pal.OnSurface); }
                    else if (t == "primaryChip" && fe is Button) { ((Button)fe).Background = _pal.Brush(_pal.PrimaryContainer); ((Button)fe).Foreground = _pal.Brush(_pal.OnPrimaryContainer); }
                    else if (t == "emblemBg" && fe is Shape) ((Shape)fe).Fill = _pal.Brush(_pal.PrimaryContainer);
                    else if (t == "emblemFg" && fe is Shape) ((Shape)fe).Stroke = _pal.Brush(_pal.OnPrimaryContainer);
                    else if (t == "emblemAccent" && fe is Shape) ((Shape)fe).Fill = _pal.Brush(_pal.Primary);
                }
                StyleTree(c);
            }
        }

        [STAThread]
        public static void Main()
        {
            var app = new Application();
            app.Run(new ClientWindow());
        }
    }
}
