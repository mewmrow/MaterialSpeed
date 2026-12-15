using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Drawing;
using System.Reflection;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Controls.Primitives;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Media.Effects;
using System.Windows.Media.Imaging;
using System.Windows.Shapes;
using System.Windows.Threading;
using Microsoft.Win32;

namespace MaterialSpeed
{
    public class MainWindow : Window
    {
        private const string ScallopData = "M24 2 C27.1 2 29.5 4.4 32.3 5.5 C35.1 6.6 38.4 6 40.5 8.2 C42.7 10.3 42.1 13.6 43.2 16.4 C44.3 19.2 46.7 21.6 46.7 24.7 C46.7 27.8 44.3 30.2 43.2 33 C42.1 35.8 42.7 39.1 40.5 41.2 C38.4 43.4 35.1 42.8 32.3 43.9 C29.5 45 27.1 47.4 24 47.4 C20.9 47.4 18.5 45 15.7 43.9 C12.9 42.8 9.6 43.4 7.5 41.2 C5.3 39.1 5.9 35.8 4.8 33 C3.7 30.2 1.3 27.8 1.3 24.7 C1.3 21.6 3.7 19.2 4.8 16.4 C5.9 13.6 5.3 10.3 7.5 8.2 C9.6 6 12.9 6.6 15.7 5.5 C18.5 4.4 20.9 2 24 2 Z";
        private const string BoltData = "M13 2 L4.5 13.5 L10.7 13.5 L9.5 22 L19.3 10 L13.2 10 Z";
        private const string GearData = "M19.14,12.94 C19.18,12.64 19.2,12.33 19.2,12 C19.2,11.68 19.18,11.36 19.13,11.06 L21.16,9.48 C21.34,9.34 21.39,9.07 21.28,8.87 L19.36,5.55 C19.24,5.33 18.99,5.26 18.77,5.33 L16.38,6.29 C15.88,5.91 15.35,5.59 14.76,5.35 L14.4,2.81 C14.36,2.57 14.16,2.4 13.92,2.4 L10.08,2.4 C9.84,2.4 9.65,2.57 9.61,2.81 L9.25,5.35 C8.66,5.59 8.12,5.92 7.63,6.29 L5.24,5.33 C5.02,5.25 4.77,5.33 4.65,5.55 L2.74,8.87 C2.62,9.08 2.66,9.34 2.86,9.48 L4.89,11.06 C4.84,11.36 4.8,11.69 4.8,12 C4.8,12.31 4.82,12.64 4.87,12.94 L2.84,14.52 C2.66,14.66 2.61,14.93 2.72,15.13 L4.64,18.45 C4.76,18.67 5.01,18.74 5.23,18.67 L7.62,17.71 C8.12,18.09 8.65,18.41 9.24,18.65 L9.6,21.19 C9.65,21.43 9.84,21.6 10.08,21.6 L13.92,21.6 C14.16,21.6 14.36,21.43 14.39,21.19 L14.75,18.65 C15.34,18.41 15.88,18.09 16.37,17.71 L18.76,18.67 C18.98,18.75 19.23,18.67 19.35,18.45 L21.27,15.13 C21.39,14.91 21.34,14.66 21.15,14.52 L19.14,12.94 Z M12,15.6 C10.02,15.6 8.4,13.98 8.4,12 C8.4,10.02 10.02,8.4 12,8.4 C13.98,8.4 15.6,10.02 15.6,12 C15.6,13.98 13.98,15.6 12,15.6 Z";

        private readonly SpeedHttpServer _server;
        private readonly DispatcherTimer _telemetryTimer;
        private readonly DispatcherTimer _waveTimer;
        private readonly List<double> _txHist = new List<double>();
        private readonly List<double> _rxHist = new List<double>();

        private M3Palette _pal;
        private string _paletteKey = "violet";
        private bool _isDark = true;

        private long _lastTx;
        private long _lastRx;
        private DateTime _lastTick = DateTime.UtcNow;
        private double _curTxMbps;
        private double _curRxMbps;
        private double _wavePhase;

        private string _selectedQrUrl = "";
        private System.Windows.Forms.NotifyIcon _trayIcon;

        // UI references
        private Border _rootBorder;
        private Path _brandScallop;
        private Path _brandBolt;
        private TextBlock _titleText;
        private Border _subtitlePill;
        private TextBlock _subtitleText;

        private Border _statusCard;
        private Border _statusPill;
        private Ellipse _statusDot;
        private TextBlock _statusLabel;
        private Border _streamsPill;
        private TextBlock _streamsLabel;
        private Canvas _wavyCanvas;
        private Border _toggleBtn;
        private Path _toggleIcon;
        private TextBlock _toggleText;

        private Border _netCard;
        private TextBlock _netTitle;
        private TextBlock _lblBind;
        private Border _bindBtn;
        private TextBlock _bindText;
        private TextBlock _bindChev;
        private Popup _bindPopup;
        private Border _bindPopupBorder;
        private StackPanel _bindPopupList;
        private List<BindOption> _bindOptions = new List<BindOption>();
        private BindOption _selectedBind;
        private Border _refreshBtn;
        private TextBlock _lblPort;
        private Border _portWrap;
        private TextBox _portBox;
        private Border _applyBtn;
        private TextBlock _applyText;
        private Border _fwBtn;
        private TextBlock _fwText;
        private TextBlock _errText;

        private Border _cfgCard;
        private TextBlock _cfgTitle;
        private TextBlock _lblStreams;
        private TextBlock _lblDuration;
        private TextBlock _lblChunk;
        private readonly Dictionary<int, Border> _streamChips = new Dictionary<int, Border>();
        private readonly Dictionary<int, Border> _durChips = new Dictionary<int, Border>();
        private readonly Dictionary<int, Border> _chunkChips = new Dictionary<int, Border>();

        private Border _accessCard;
        private TextBlock _accessTitle;
        private StackPanel _urlList;
        private Border _qrFrame;
        private Canvas _qrCanvas;
        private TextBlock _qrLabel;

        private Border _telCard;
        private Border _txPill;
        private TextBlock _txVal;
        private Border _rxPill;
        private TextBlock _rxVal;
        private Canvas _sparkCanvas;

        private Border _histCard;
        private TextBlock _histTitle;
        private Border _clearHistBtn;
        private TextBlock _clearHistText;
        private StackPanel _histList;

        private Border _settingsBtn;
        private Path _settingsGearIcon;
        private Border _trayBtn;
        private Border _minBtn;
        private Border _closeBtn;
        private readonly Dictionary<string, Border> _paletteBtns = new Dictionary<string, Border>();
        private readonly List<Border> _portChips = new List<Border>();

        // Settings Sheet Overlay
        private Border _settingsOverlay;
        private Border _settingsSheet;
        private TextBlock _setHeader;
        private TextBlock _setLblColor;
        private TextBlock _setLblTitle;
        private Border _setTitleWrap;
        private TextBox _setTitleBox;
        private TextBlock _setLblBadge;
        private Border _setBadgeWrap;
        private TextBox _setBadgeBox;
        private TextBlock _setLblUnit;
        private readonly Dictionary<string, Border> _unitChips = new Dictionary<string, Border>();
        private Border _setResetBtn;
        private TextBlock _setResetText;
        private Border _setDoneBtn;
        private TextBlock _setDoneText;

        public MainWindow()
        {
            _server = new SpeedHttpServer();
            _server.OnTestResult += (rec) => Dispatcher.BeginInvoke(new Action(RefreshRecentTests));

            Title = "MaterialSpeed";
            Width = 1000;
            Height = 710;
            MinWidth = 900;
            MinHeight = 650;
            WindowStartupLocation = WindowStartupLocation.CenterScreen;
            WindowStyle = WindowStyle.None;
            AllowsTransparency = true;
            Background = System.Windows.Media.Brushes.Transparent;
            FontFamily = new System.Windows.Media.FontFamily("Segoe UI Variable Text, Segoe UI");
            UseLayoutRounding = true;
            SnapsToDevicePixels = true;

            _isDark = DetectWindowsDarkMode();
            LoadSavedSettings();
            _pal = ThemeSystem.Get(_paletteKey, _isDark);

            LoadWindowIcon();
            BuildUi();
            SetupTrayIcon();
            PopulateInterfaces();
            SyncConfigToServer();
            ApplyTheme();

            SystemEvents.UserPreferenceChanged += OnSystemPreferenceChanged;

            _telemetryTimer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(350) };
            _telemetryTimer.Tick += OnTelemetryTick;
            _telemetryTimer.Start();

            _waveTimer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(33) };
            _waveTimer.Tick += OnWaveTick;
            _waveTimer.Start();

            Loaded += (s, e) => AutoStartServer();
            Closing += (s, e) =>
            {
                SystemEvents.UserPreferenceChanged -= OnSystemPreferenceChanged;
                SaveSettings();
                _telemetryTimer.Stop();
                _waveTimer.Stop();
                _server.Dispose();
                if (_trayIcon != null) { _trayIcon.Visible = false; _trayIcon.Dispose(); }
            };
        }

        private void BuildUi()
        {
            _rootBorder = new Border
            {
                Margin = new Thickness(14),
                CornerRadius = new CornerRadius(28),
                Effect = new DropShadowEffect { BlurRadius = 24, ShadowDepth = 6, Opacity = 0.42, Color = Colors.Black }
            };

            var root = new Grid();
            root.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
            root.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });

            // ---------- TOP APP BAR ----------
            var topBar = new Border { Padding = new Thickness(22, 16, 18, 10), Background = System.Windows.Media.Brushes.Transparent };
            topBar.MouseLeftButtonDown += (s, e) => { if (e.ChangedButton == MouseButton.Left) DragMove(); };

            var topGrid = new Grid();
            topGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            topGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            topGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

            var brand = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
            var emblem = new Grid { Width = 40, Height = 40, Margin = new Thickness(0, 0, 12, 0) };
            _brandScallop = new Path { Data = Geometry.Parse(ScallopData), Stretch = Stretch.Uniform };
            _brandBolt = new Path { Data = Geometry.Parse(BoltData), Stretch = Stretch.Uniform, Width = 18, Height = 18 };
            emblem.Children.Add(_brandScallop);
            emblem.Children.Add(_brandBolt);
            brand.Children.Add(emblem);

            _titleText = new TextBlock
            {
                Text = "MaterialSpeed",
                FontSize = 20,
                FontWeight = FontWeights.ExtraBold,
                VerticalAlignment = VerticalAlignment.Center,
                FontFamily = new System.Windows.Media.FontFamily("Segoe UI Variable Display, Segoe UI")
            };
            brand.Children.Add(_titleText);

            _subtitlePill = new Border
            {
                CornerRadius = new CornerRadius(12),
                Padding = new Thickness(9, 3, 9, 3),
                Margin = new Thickness(10, 0, 0, 0),
                VerticalAlignment = VerticalAlignment.Center
            };
            _subtitleText = new TextBlock { Text = "Server", FontSize = 11, FontWeight = FontWeights.Bold };
            _subtitlePill.Child = _subtitleText;
            brand.Children.Add(_subtitlePill);

            Grid.SetColumn(brand, 0);
            topGrid.Children.Add(brand);

            // Right: Settings + Window controls (Dark/Light follows Windows automatically)
            var controls = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };

            _settingsGearIcon = new Path { Data = Geometry.Parse(GearData), Width = 17, Height = 17, Stretch = Stretch.Uniform };
            _settingsBtn = MakeIconBtn(_settingsGearIcon, "Settings", () => ToggleSettingsSheet(true));
            controls.Children.Add(_settingsBtn);

            _trayBtn = MakeIconBtn(new TextBlock { Text = "▾", FontSize = 14, FontWeight = FontWeights.Bold }, "Tray", () =>
            {
                Hide();
                if (_trayIcon != null) _trayIcon.Visible = true;
            });
            controls.Children.Add(_trayBtn);

            _minBtn = MakeIconBtn(new TextBlock { Text = "—", FontSize = 12, FontWeight = FontWeights.Bold }, "Minimize", () => WindowState = WindowState.Minimized);
            controls.Children.Add(_minBtn);

            _closeBtn = MakeIconBtn(new TextBlock { Text = "✕", FontSize = 12, FontWeight = FontWeights.Bold }, "Close", Close);
            controls.Children.Add(_closeBtn);

            Grid.SetColumn(controls, 2);
            topGrid.Children.Add(controls);
            topBar.Child = topGrid;
            Grid.SetRow(topBar, 0);
            root.Children.Add(topBar);

            // ---------- BENTO BODY ----------
            var body = new Grid { Margin = new Thickness(20, 4, 20, 20) };
            body.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(396) });
            body.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(14) });
            body.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });

            // LEFT COLUMN: Status + Network + Test Settings
            var left = new StackPanel();
            left.Children.Add(BuildStatusCard());
            left.Children.Add(BuildNetworkCard());
            left.Children.Add(BuildTestConfigCard());
            Grid.SetColumn(left, 0);
            body.Children.Add(left);

            // RIGHT COLUMN: Access & QR + Traffic + Recent Tests
            var right = new Grid();
            right.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
            right.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
            right.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });

            var access = BuildAccessCard();
            Grid.SetRow(access, 0);
            right.Children.Add(access);

            var tel = BuildTelemetryCard();
            Grid.SetRow(tel, 1);
            right.Children.Add(tel);

            var hist = BuildHistoryCard();
            Grid.SetRow(hist, 2);
            right.Children.Add(hist);

            Grid.SetColumn(right, 2);
            body.Children.Add(right);

            Grid.SetRow(body, 1);
            root.Children.Add(body);

            // Overlay host for M3 Expressive Settings Sheet
            var shellHost = new Grid();
            shellHost.Children.Add(root);
            shellHost.Children.Add(BuildSettingsOverlay());

            _rootBorder.Child = shellHost;
            Content = _rootBorder;
        }

        private Border BuildSettingsOverlay()
        {
            _settingsOverlay = new Border
            {
                Visibility = Visibility.Collapsed,
                CornerRadius = new CornerRadius(28),
                Background = new SolidColorBrush(System.Windows.Media.Color.FromArgb(145, 0, 0, 0))
            };
            _settingsOverlay.MouseLeftButtonDown += (s, e) =>
            {
                if (e.OriginalSource == _settingsOverlay) ToggleSettingsSheet(false);
            };

            _settingsSheet = new Border
            {
                Width = 450,
                CornerRadius = new CornerRadius(28),
                Padding = new Thickness(24, 22, 24, 22),
                HorizontalAlignment = HorizontalAlignment.Center,
                VerticalAlignment = VerticalAlignment.Center,
                Effect = new DropShadowEffect { BlurRadius = 32, ShadowDepth = 8, Opacity = 0.45, Color = Colors.Black }
            };

            var stack = new StackPanel();
            _setHeader = new TextBlock
            {
                Text = "Settings",
                FontSize = 20,
                FontWeight = FontWeights.ExtraBold,
                FontFamily = new System.Windows.Media.FontFamily("Segoe UI Variable Display, Segoe UI"),
                Margin = new Thickness(0, 0, 0, 16)
            };
            stack.Children.Add(_setHeader);

            // Accent Color Palette
            _setLblColor = new TextBlock { Text = "ACCENT COLOR (APP + WEB)", FontSize = 10, FontWeight = FontWeights.Bold, Margin = new Thickness(2, 0, 0, 8) };
            stack.Children.Add(_setLblColor);

            var colorRow = new WrapPanel { Margin = new Thickness(0, 0, 0, 16) };
            colorRow.Children.Add(MakePalettePill("violet", "Violet", "#D0BCFF", "#6750A4"));
            colorRow.Children.Add(MakePalettePill("blue",   "Blue",   "#AAC7FF", "#415F91"));
            colorRow.Children.Add(MakePalettePill("teal",   "Teal",   "#82D3E0", "#006874"));
            colorRow.Children.Add(MakePalettePill("coral",  "Coral",  "#FFB5A0", "#8F4C38"));
            colorRow.Children.Add(MakePalettePill("green",  "Green",  "#B1D18A", "#4C662B"));
            stack.Children.Add(colorRow);

            // Web Page Title
            _setLblTitle = new TextBlock { Text = "WEB PAGE TITLE", FontSize = 10, FontWeight = FontWeights.Bold, Margin = new Thickness(2, 0, 0, 6) };
            stack.Children.Add(_setLblTitle);

            _setTitleWrap = new Border { CornerRadius = new CornerRadius(14), Padding = new Thickness(12, 8, 12, 8), Margin = new Thickness(0, 0, 0, 14) };
            _setTitleBox = new TextBox { Text = _server.Config.PageTitle, FontSize = 13.5, FontWeight = FontWeights.SemiBold, BorderThickness = new Thickness(0), Background = System.Windows.Media.Brushes.Transparent };
            _setTitleBox.TextChanged += (s, e) => { _server.Config.PageTitle = _setTitleBox.Text; };
            _setTitleWrap.Child = _setTitleBox;
            stack.Children.Add(_setTitleWrap);

            // Web Server Badge (customizes the "Windows · HOSTNAME" pill!)
            _setLblBadge = new TextBlock { Text = "WEB SERVER BADGE (EMPTY = AUTO)", FontSize = 10, FontWeight = FontWeights.Bold, Margin = new Thickness(2, 0, 0, 6) };
            stack.Children.Add(_setLblBadge);

            _setBadgeWrap = new Border { CornerRadius = new CornerRadius(14), Padding = new Thickness(12, 8, 12, 8), Margin = new Thickness(0, 0, 0, 14) };
            _setBadgeBox = new TextBox { Text = _server.Config.ServerBadge, FontSize = 13.5, FontWeight = FontWeights.SemiBold, BorderThickness = new Thickness(0), Background = System.Windows.Media.Brushes.Transparent };
            _setBadgeBox.TextChanged += (s, e) => { _server.Config.ServerBadge = _setBadgeBox.Text; };
            _setBadgeWrap.Child = _setBadgeBox;
            stack.Children.Add(_setBadgeWrap);

            // Default Web Speed Unit
            _setLblUnit = new TextBlock { Text = "DEFAULT WEB UNIT", FontSize = 10, FontWeight = FontWeights.Bold, Margin = new Thickness(2, 0, 0, 8) };
            stack.Children.Add(_setLblUnit);

            var unitRow = new StackPanel { Orientation = Orientation.Horizontal, Margin = new Thickness(0, 0, 0, 20) };
            var uMbps = MakeOptChip("Mbps", () => { _server.Config.DefaultUnit = "mbps"; RefreshUnitChips(); });
            var uMbs  = MakeOptChip("MB/s", () => { _server.Config.DefaultUnit = "mbs";  RefreshUnitChips(); });
            _unitChips["mbps"] = uMbps;
            _unitChips["mbs"] = uMbs;
            unitRow.Children.Add(uMbps);
            unitRow.Children.Add(uMbs);
            stack.Children.Add(unitRow);

            // Actions row
            var actGrid = new Grid();
            actGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            actGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            actGrid.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

            _setResetText = new TextBlock { Text = "Reset", FontSize = 13, FontWeight = FontWeights.Bold };
            _setResetBtn = new Border { CornerRadius = new CornerRadius(18), Padding = new Thickness(18, 10, 18, 10), Cursor = Cursors.Hand, Child = _setResetText };
            _setResetBtn.MouseLeftButtonDown += (s, e) =>
            {
                e.Handled = true;
                _paletteKey = "violet";
                _setTitleBox.Text = "MaterialSpeed";
                _setBadgeBox.Text = "";
                _server.Config.DefaultUnit = "mbps";
                SyncConfigToServer();
                ApplyTheme();
                SaveSettings();
            };
            Grid.SetColumn(_setResetBtn, 0);
            actGrid.Children.Add(_setResetBtn);

            _setDoneText = new TextBlock { Text = "Done", FontSize = 13.5, FontWeight = FontWeights.ExtraBold };
            _setDoneBtn = new Border { CornerRadius = new CornerRadius(20), Padding = new Thickness(26, 10, 26, 10), Cursor = Cursors.Hand, Child = _setDoneText };
            _setDoneBtn.MouseLeftButtonDown += (s, e) =>
            {
                e.Handled = true;
                SaveSettings();
                ToggleSettingsSheet(false);
            };
            Grid.SetColumn(_setDoneBtn, 2);
            actGrid.Children.Add(_setDoneBtn);

            stack.Children.Add(actGrid);
            _settingsSheet.Child = stack;
            _settingsOverlay.Child = _settingsSheet;
            return _settingsOverlay;
        }

        private Border MakePalettePill(string key, string name, string c1, string c2)
        {
            var sp = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
            sp.Children.Add(new Ellipse
            {
                Width = 14,
                Height = 14,
                Margin = new Thickness(0, 0, 7, 0),
                Fill = new LinearGradientBrush(
                    (System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString(c1),
                    (System.Windows.Media.Color)System.Windows.Media.ColorConverter.ConvertFromString(c2), 45)
            });
            sp.Children.Add(new TextBlock { Text = name, FontSize = 12, FontWeight = FontWeights.Bold, VerticalAlignment = VerticalAlignment.Center });

            var b = new Border
            {
                CornerRadius = new CornerRadius(16),
                Padding = new Thickness(11, 7, 13, 7),
                Margin = new Thickness(0, 0, 7, 7),
                BorderThickness = new Thickness(1.5),
                Cursor = Cursors.Hand,
                Child = sp
            };
            b.MouseLeftButtonDown += (s, e) =>
            {
                e.Handled = true;
                _paletteKey = key;
                SyncConfigToServer();
                ApplyTheme();
                SaveSettings();
            };
            _paletteBtns[key] = b;
            return b;
        }

        private void ToggleSettingsSheet(bool open)
        {
            _settingsOverlay.Visibility = open ? Visibility.Visible : Visibility.Collapsed;
            if (open) RefreshUnitChips();
        }

        private Border MakeIconBtn(UIElement inner, string tip, Action click)
        {
            var b = new Border
            {
                Width = 34,
                Height = 34,
                CornerRadius = new CornerRadius(13),
                Margin = new Thickness(4, 0, 0, 0),
                Cursor = Cursors.Hand,
                ToolTip = tip,
                Child = new Viewbox { Stretch = Stretch.None, Child = inner }
            };
            b.MouseLeftButtonDown += (s, e) =>
            {
                e.Handled = true;
                click();
            };
            b.MouseEnter += (s, e) => b.Opacity = 0.85;
            b.MouseLeave += (s, e) => b.Opacity = 1.0;
            return b;
        }

        private Border BuildStatusCard()
        {
            _statusCard = new Border { CornerRadius = new CornerRadius(26), Padding = new Thickness(18, 16, 18, 16), Margin = new Thickness(0, 0, 0, 12) };
            var stack = new StackPanel();

            var top = new DockPanel { LastChildFill = false };
            _statusPill = new Border { CornerRadius = new CornerRadius(16), Padding = new Thickness(12, 6, 14, 6) };
            var sp = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
            _statusDot = new Ellipse { Width = 8, Height = 8, Margin = new Thickness(0, 0, 8, 0) };
            _statusLabel = new TextBlock { Text = "Stopped", FontSize = 12.5, FontWeight = FontWeights.Bold };
            sp.Children.Add(_statusDot);
            sp.Children.Add(_statusLabel);
            _statusPill.Child = sp;
            DockPanel.SetDock(_statusPill, Dock.Left);
            top.Children.Add(_statusPill);

            _streamsPill = new Border { CornerRadius = new CornerRadius(14), Padding = new Thickness(10, 6, 10, 6) };
            _streamsLabel = new TextBlock { Text = "0 active", FontSize = 11.5, FontWeight = FontWeights.SemiBold };
            _streamsPill.Child = _streamsLabel;
            DockPanel.SetDock(_streamsPill, Dock.Right);
            top.Children.Add(_streamsPill);
            stack.Children.Add(top);

            _wavyCanvas = new Canvas { Height = 22, Margin = new Thickness(0, 12, 0, 12), ClipToBounds = true };
            stack.Children.Add(_wavyCanvas);

            _toggleBtn = new Border { Height = 48, CornerRadius = new CornerRadius(24), Cursor = Cursors.Hand };
            var inner = new StackPanel { Orientation = Orientation.Horizontal, HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center };
            _toggleIcon = new Path { Width = 15, Height = 15, Stretch = Stretch.Uniform, Margin = new Thickness(0, 0, 9, 0) };
            _toggleText = new TextBlock { Text = "Start Server", FontSize = 14.5, FontWeight = FontWeights.ExtraBold, VerticalAlignment = VerticalAlignment.Center };
            inner.Children.Add(_toggleIcon);
            inner.Children.Add(_toggleText);
            _toggleBtn.Child = inner;
            _toggleBtn.MouseLeftButtonUp += (s, e) => ToggleServer();
            _toggleBtn.MouseEnter += (s, e) => _toggleBtn.Opacity = 0.92;
            _toggleBtn.MouseLeave += (s, e) => _toggleBtn.Opacity = 1.0;
            stack.Children.Add(_toggleBtn);

            _statusCard.Child = stack;
            return _statusCard;
        }

        private Border BuildNetworkCard()
        {
            _netCard = new Border { CornerRadius = new CornerRadius(26), Padding = new Thickness(18, 16, 18, 16), Margin = new Thickness(0, 0, 0, 12) };
            var stack = new StackPanel();

            var hdr = new Grid { Margin = new Thickness(0, 0, 0, 10) };
            hdr.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            hdr.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

            _netTitle = new TextBlock { Text = "Network", FontSize = 15, FontWeight = FontWeights.ExtraBold, VerticalAlignment = VerticalAlignment.Center };
            Grid.SetColumn(_netTitle, 0);
            hdr.Children.Add(_netTitle);

            _refreshBtn = MakeIconBtn(new TextBlock { Text = "↻", FontSize = 14, FontWeight = FontWeights.Bold }, "Refresh interfaces", () =>
            {
                PopulateInterfaces();
                RefreshUrlList();
            });
            _refreshBtn.Width = 30;
            _refreshBtn.Height = 30;
            _refreshBtn.CornerRadius = new CornerRadius(11);
            _refreshBtn.Margin = new Thickness(0);
            Grid.SetColumn(_refreshBtn, 1);
            hdr.Children.Add(_refreshBtn);
            stack.Children.Add(hdr);

            _lblBind = new TextBlock { Text = "BIND ADDRESS", FontSize = 10, FontWeight = FontWeights.Bold, Margin = new Thickness(2, 0, 0, 5) };
            stack.Children.Add(_lblBind);

            _bindBtn = new Border { Height = 38, CornerRadius = new CornerRadius(14), Padding = new Thickness(12, 0, 12, 0), Margin = new Thickness(0, 0, 0, 10), Cursor = Cursors.Hand };
            var bg = new Grid();
            bg.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            bg.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            _bindText = new TextBlock { Text = "0.0.0.0  ·  All interfaces", FontSize = 12.5, FontWeight = FontWeights.SemiBold, VerticalAlignment = VerticalAlignment.Center, TextTrimming = TextTrimming.CharacterEllipsis };
            _bindChev = new TextBlock { Text = "▾", FontSize = 13, FontWeight = FontWeights.Bold, VerticalAlignment = VerticalAlignment.Center, Margin = new Thickness(6, 0, 0, 0) };
            Grid.SetColumn(_bindText, 0);
            Grid.SetColumn(_bindChev, 1);
            bg.Children.Add(_bindText);
            bg.Children.Add(_bindChev);
            _bindBtn.Child = bg;

            _bindPopupList = new StackPanel();
            _bindPopupBorder = new Border
            {
                CornerRadius = new CornerRadius(18),
                Padding = new Thickness(6),
                MinWidth = 360,
                Effect = new DropShadowEffect { BlurRadius = 16, ShadowDepth = 4, Opacity = 0.35, Color = Colors.Black },
                Child = _bindPopupList
            };
            _bindPopup = new Popup
            {
                PlacementTarget = _bindBtn,
                Placement = PlacementMode.Bottom,
                VerticalOffset = 6,
                StaysOpen = false,
                AllowsTransparency = true,
                Child = _bindPopupBorder
            };
            _bindBtn.MouseLeftButtonUp += (s, e) => { RebuildBindPopup(); _bindPopup.IsOpen = !_bindPopup.IsOpen; };
            stack.Children.Add(_bindBtn);

            _lblPort = new TextBlock { Text = "PORT", FontSize = 10, FontWeight = FontWeights.Bold, Margin = new Thickness(2, 0, 0, 5) };
            stack.Children.Add(_lblPort);

            var portRow = new Grid { Margin = new Thickness(0, 0, 0, 10) };
            portRow.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(96) });
            portRow.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(8) });
            portRow.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });

            _portWrap = new Border { CornerRadius = new CornerRadius(14), Padding = new Thickness(10, 5, 10, 5) };
            _portBox = new TextBox { Text = "8989", FontSize = 14, FontWeight = FontWeights.Bold, BorderThickness = new Thickness(0), Background = System.Windows.Media.Brushes.Transparent, VerticalContentAlignment = VerticalAlignment.Center };
            _portBox.KeyDown += (s, e) => { if (e.Key == Key.Enter) ApplyNetwork(); };
            _portWrap.Child = _portBox;
            Grid.SetColumn(_portWrap, 0);
            portRow.Children.Add(_portWrap);

            var presets = new StackPanel { Orientation = Orientation.Horizontal, VerticalAlignment = VerticalAlignment.Center };
            foreach (int p in new[] { 8989, 8080, 3000, 80 })
            {
                int cap = p;
                var chip = new Border
                {
                    CornerRadius = new CornerRadius(13),
                    Padding = new Thickness(10, 6, 10, 6),
                    Margin = new Thickness(0, 0, 5, 0),
                    Cursor = Cursors.Hand,
                    Child = new TextBlock { Text = cap.ToString(), FontSize = 11.5, FontWeight = FontWeights.Bold }
                };
                chip.MouseLeftButtonUp += (s, e) => { _portBox.Text = cap.ToString(); ApplyNetwork(); };
                _portChips.Add(chip);
                presets.Children.Add(chip);
            }
            Grid.SetColumn(presets, 2);
            portRow.Children.Add(presets);
            stack.Children.Add(portRow);

            var actions = new Grid();
            actions.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            actions.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(8) });
            actions.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });

            _applyBtn = new Border { Height = 38, CornerRadius = new CornerRadius(15), Cursor = Cursors.Hand };
            _applyText = new TextBlock { Text = "Apply", FontSize = 12.5, FontWeight = FontWeights.Bold, HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center };
            _applyBtn.Child = _applyText;
            _applyBtn.MouseLeftButtonUp += (s, e) => ApplyNetwork();
            Grid.SetColumn(_applyBtn, 0);
            actions.Children.Add(_applyBtn);

            _fwBtn = new Border { Height = 38, CornerRadius = new CornerRadius(15), Cursor = Cursors.Hand, ToolTip = "Allow TCP port in Windows Firewall (UAC)" };
            _fwText = new TextBlock { Text = "Firewall +", FontSize = 12.5, FontWeight = FontWeights.Bold, HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center };
            _fwBtn.Child = _fwText;
            _fwBtn.MouseLeftButtonUp += (s, e) => AddFirewallRule();
            Grid.SetColumn(_fwBtn, 2);
            actions.Children.Add(_fwBtn);
            stack.Children.Add(actions);

            _errText = new TextBlock { FontSize = 11, FontWeight = FontWeights.SemiBold, TextWrapping = TextWrapping.Wrap, Margin = new Thickness(2, 8, 2, 0), Visibility = Visibility.Collapsed };
            stack.Children.Add(_errText);

            _netCard.Child = stack;
            return _netCard;
        }

        private Border BuildTestConfigCard()
        {
            _cfgCard = new Border { CornerRadius = new CornerRadius(26), Padding = new Thickness(18, 14, 18, 16) };
            var stack = new StackPanel();

            _cfgTitle = new TextBlock { Text = "Test Config", FontSize = 15, FontWeight = FontWeights.ExtraBold, Margin = new Thickness(0, 0, 0, 10) };
            stack.Children.Add(_cfgTitle);

            // Streams
            _lblStreams = new TextBlock { Text = "STREAMS", FontSize = 10, FontWeight = FontWeights.Bold, Margin = new Thickness(2, 0, 0, 5) };
            stack.Children.Add(_lblStreams);
            var sRow = new StackPanel { Orientation = Orientation.Horizontal, Margin = new Thickness(0, 0, 0, 10) };
            foreach (int v in new[] { 1, 4, 8, 16 })
            {
                int cap = v;
                var chip = MakeOptChip(cap.ToString(), () => { _server.Config.Streams = cap; RefreshConfigChips(); });
                _streamChips[cap] = chip;
                sRow.Children.Add(chip);
            }
            stack.Children.Add(sRow);

            // Duration & Chunk side-by-side
            var row2 = new Grid();
            row2.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            row2.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(10) });
            row2.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });

            var durStack = new StackPanel();
            _lblDuration = new TextBlock { Text = "PHASE DURATION", FontSize = 10, FontWeight = FontWeights.Bold, Margin = new Thickness(2, 0, 0, 5) };
            durStack.Children.Add(_lblDuration);
            var dRow = new StackPanel { Orientation = Orientation.Horizontal };
            foreach (int v in new[] { 5, 10, 15, 20 })
            {
                int cap = v;
                var chip = MakeOptChip(cap + "s", () => { _server.Config.Duration = cap; RefreshConfigChips(); });
                _durChips[cap] = chip;
                dRow.Children.Add(chip);
            }
            durStack.Children.Add(dRow);
            Grid.SetColumn(durStack, 0);
            row2.Children.Add(durStack);

            var chunkStack = new StackPanel();
            _lblChunk = new TextBlock { Text = "CHUNK SIZE", FontSize = 10, FontWeight = FontWeights.Bold, Margin = new Thickness(2, 0, 0, 5) };
            chunkStack.Children.Add(_lblChunk);
            var cRow = new StackPanel { Orientation = Orientation.Horizontal };
            foreach (int v in new[] { 16, 32, 64 })
            {
                int cap = v;
                var chip = MakeOptChip(cap + "M", () => { _server.Config.DlChunkMb = cap; RefreshConfigChips(); });
                _chunkChips[cap] = chip;
                cRow.Children.Add(chip);
            }
            chunkStack.Children.Add(cRow);
            Grid.SetColumn(chunkStack, 2);
            row2.Children.Add(chunkStack);

            stack.Children.Add(row2);
            _cfgCard.Child = stack;
            return _cfgCard;
        }

        private Border MakeOptChip(string label, Action onClick)
        {
            var b = new Border
            {
                CornerRadius = new CornerRadius(14),
                Padding = new Thickness(11, 6, 11, 6),
                Margin = new Thickness(0, 0, 5, 0),
                Cursor = Cursors.Hand,
                Child = new TextBlock { Text = label, FontSize = 11.5, FontWeight = FontWeights.Bold }
            };
            b.MouseLeftButtonUp += (s, e) => onClick();
            return b;
        }

        private Border BuildAccessCard()
        {
            _accessCard = new Border { CornerRadius = new CornerRadius(26), Padding = new Thickness(18, 16, 18, 16), Margin = new Thickness(0, 0, 0, 12) };

            var g = new Grid();
            g.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            g.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(14) });
            g.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

            var left = new StackPanel();
            _accessTitle = new TextBlock { Text = "URLs", FontSize = 15, FontWeight = FontWeights.ExtraBold, Margin = new Thickness(0, 0, 0, 8) };
            left.Children.Add(_accessTitle);

            var sv = new ScrollViewer { MaxHeight = 148, VerticalScrollBarVisibility = ScrollBarVisibility.Auto };
            _urlList = new StackPanel();
            sv.Content = _urlList;
            left.Children.Add(sv);
            Grid.SetColumn(left, 0);
            g.Children.Add(left);

            var qrStack = new StackPanel { HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center };
            _qrFrame = new Border { Width = 136, Height = 136, CornerRadius = new CornerRadius(18), Background = System.Windows.Media.Brushes.White, Padding = new Thickness(9) };
            _qrCanvas = new Canvas { Width = 118, Height = 118 };
            _qrFrame.Child = _qrCanvas;
            qrStack.Children.Add(_qrFrame);

            _qrLabel = new TextBlock { Text = "", FontSize = 10.5, FontWeight = FontWeights.SemiBold, HorizontalAlignment = HorizontalAlignment.Center, Margin = new Thickness(0, 6, 0, 0) };
            qrStack.Children.Add(_qrLabel);
            Grid.SetColumn(qrStack, 2);
            g.Children.Add(qrStack);

            _accessCard.Child = g;
            return _accessCard;
        }

        private Border BuildTelemetryCard()
        {
            _telCard = new Border { CornerRadius = new CornerRadius(26), Padding = new Thickness(18, 14, 18, 14), Margin = new Thickness(0, 0, 0, 12) };
            var stack = new StackPanel();

            var top = new Grid { Margin = new Thickness(0, 0, 0, 8) };
            top.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            top.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(8) });
            top.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });

            _txPill = new Border { CornerRadius = new CornerRadius(16), Padding = new Thickness(13, 8, 13, 8) };
            var txS = new DockPanel();
            var txLbl = new TextBlock { Text = "↓ TX", FontSize = 11, FontWeight = FontWeights.Bold, VerticalAlignment = VerticalAlignment.Center };
            _txVal = new TextBlock { Text = "0.0 Mbps", FontSize = 16, FontWeight = FontWeights.Black, HorizontalAlignment = HorizontalAlignment.Right };
            DockPanel.SetDock(txLbl, Dock.Left);
            txS.Children.Add(txLbl);
            txS.Children.Add(_txVal);
            _txPill.Child = txS;
            Grid.SetColumn(_txPill, 0);
            top.Children.Add(_txPill);

            _rxPill = new Border { CornerRadius = new CornerRadius(16), Padding = new Thickness(13, 8, 13, 8) };
            var rxS = new DockPanel();
            var rxLbl = new TextBlock { Text = "↑ RX", FontSize = 11, FontWeight = FontWeights.Bold, VerticalAlignment = VerticalAlignment.Center };
            _rxVal = new TextBlock { Text = "0.0 Mbps", FontSize = 16, FontWeight = FontWeights.Black, HorizontalAlignment = HorizontalAlignment.Right };
            DockPanel.SetDock(rxLbl, Dock.Left);
            rxS.Children.Add(rxLbl);
            rxS.Children.Add(_rxVal);
            _rxPill.Child = rxS;
            Grid.SetColumn(_rxPill, 2);
            top.Children.Add(_rxPill);

            stack.Children.Add(top);

            _sparkCanvas = new Canvas { Height = 64, ClipToBounds = true };
            stack.Children.Add(_sparkCanvas);

            _telCard.Child = stack;
            return _telCard;
        }

        private Border BuildHistoryCard()
        {
            _histCard = new Border { CornerRadius = new CornerRadius(26), Padding = new Thickness(18, 14, 18, 14) };
            var g = new Grid();
            g.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
            g.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });

            var hdr = new Grid { Margin = new Thickness(0, 0, 0, 8) };
            hdr.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            hdr.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

            _histTitle = new TextBlock { Text = "Recent Tests", FontSize = 15, FontWeight = FontWeights.ExtraBold, VerticalAlignment = VerticalAlignment.Center };
            Grid.SetColumn(_histTitle, 0);
            hdr.Children.Add(_histTitle);

            _clearHistText = new TextBlock { Text = "Clear", FontSize = 11.5, FontWeight = FontWeights.Bold };
            _clearHistBtn = new Border
            {
                CornerRadius = new CornerRadius(12),
                Padding = new Thickness(11, 5, 11, 5),
                VerticalAlignment = VerticalAlignment.Center,
                Cursor = Cursors.Hand,
                Child = _clearHistText
            };
            _clearHistBtn.MouseLeftButtonDown += (s, e) => { e.Handled = true; _server.ClearRecentTests(); RefreshRecentTests(); };
            _clearHistBtn.MouseEnter += (s, e) => _clearHistBtn.Opacity = 0.85;
            _clearHistBtn.MouseLeave += (s, e) => _clearHistBtn.Opacity = 1.0;
            Grid.SetColumn(_clearHistBtn, 1);
            hdr.Children.Add(_clearHistBtn);
            Grid.SetRow(hdr, 0);
            g.Children.Add(hdr);

            var sv = new ScrollViewer { VerticalScrollBarVisibility = ScrollBarVisibility.Auto };
            _histList = new StackPanel();
            sv.Content = _histList;
            Grid.SetRow(sv, 1);
            g.Children.Add(sv);

            _histCard.Child = g;
            return _histCard;
        }

        private static bool DetectWindowsDarkMode()
        {
            try
            {
                object val = Registry.GetValue(
                    @"HKEY_CURRENT_USER\Software\Microsoft\Windows\CurrentVersion\Themes\Personalize",
                    "AppsUseLightTheme", 0);
                if (val is int) return ((int)val) == 0;
            }
            catch { }
            return true;
        }

        private void OnSystemPreferenceChanged(object sender, UserPreferenceChangedEventArgs e)
        {
            if (e.Category == UserPreferenceCategory.General || e.Category == UserPreferenceCategory.Color)
            {
                bool dark = DetectWindowsDarkMode();
                if (dark != _isDark)
                {
                    _isDark = dark;
                    Dispatcher.BeginInvoke(new Action(ApplyTheme));
                }
            }
        }

        private static string GetSettingsFilePath()
        {
            string dir = System.IO.Path.Combine(
                Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData),
                "MaterialSpeed");
            if (!System.IO.Directory.Exists(dir)) System.IO.Directory.CreateDirectory(dir);
            return System.IO.Path.Combine(dir, "settings.ini");
        }

        private void LoadSavedSettings()
        {
            try
            {
                string path = GetSettingsFilePath();
                if (!System.IO.File.Exists(path)) return;
                foreach (string line in System.IO.File.ReadAllLines(path))
                {
                    int eq = line.IndexOf('=');
                    if (eq <= 0) continue;
                    string k = line.Substring(0, eq).Trim();
                    string v = line.Substring(eq + 1).Trim();
                    int n;
                    if (k == "palette" && !string.IsNullOrEmpty(v)) _paletteKey = v;
                    else if (k == "title" && !string.IsNullOrEmpty(v)) _server.Config.PageTitle = v;
                    else if (k == "badge") _server.Config.ServerBadge = v;
                    else if (k == "unit" && (v == "mbps" || v == "mbs")) _server.Config.DefaultUnit = v;
                    else if (k == "streams" && int.TryParse(v, out n)) _server.Config.Streams = n;
                    else if (k == "duration" && int.TryParse(v, out n)) _server.Config.Duration = n;
                    else if (k == "chunk" && int.TryParse(v, out n)) _server.Config.DlChunkMb = n;
                }
            }
            catch { }
        }

        private void SaveSettings()
        {
            try
            {
                string[] lines =
                {
                    "palette=" + _paletteKey,
                    "title=" + (_server.Config.PageTitle ?? "MaterialSpeed"),
                    "badge=" + (_server.Config.ServerBadge ?? ""),
                    "unit=" + (_server.Config.DefaultUnit ?? "mbps"),
                    "streams=" + _server.Config.Streams,
                    "duration=" + _server.Config.Duration,
                    "chunk=" + _server.Config.DlChunkMb
                };
                System.IO.File.WriteAllLines(GetSettingsFilePath(), lines);
            }
            catch { }
        }

        private void SyncConfigToServer()
        {
            _server.Config.Palette = _paletteKey;
        }

        private void RefreshUnitChips()
        {
            foreach (var kv in _unitChips)
            {
                bool active = kv.Key == _server.Config.DefaultUnit;
                kv.Value.Background = active ? _pal.Brush(_pal.Primary) : _pal.Brush(_pal.SurfaceLow);
                kv.Value.CornerRadius = active ? new CornerRadius(10) : new CornerRadius(14);
                var tb = kv.Value.Child as TextBlock;
                if (tb != null) tb.Foreground = active ? _pal.Brush(_pal.OnPrimary) : _pal.Brush(_pal.OnSurfaceVariant);
            }
        }

        private void PopulateInterfaces()
        {
            string prev = _selectedBind != null ? _selectedBind.Ip : null;
            _bindOptions = NetworkHelper.GetBindOptions();
            _selectedBind = _bindOptions.Count > 0 ? _bindOptions[0] : null;
            if (prev != null)
            {
                for (int i = 0; i < _bindOptions.Count; i++)
                    if (_bindOptions[i].Ip == prev) { _selectedBind = _bindOptions[i]; break; }
            }
            if (_selectedBind != null && _bindText != null) _bindText.Text = _selectedBind.Label;
        }

        private void RebuildBindPopup()
        {
            _bindPopupList.Children.Clear();
            _bindPopupBorder.Background = _pal.Brush(_pal.SurfaceHigh);
            foreach (BindOption opt in _bindOptions)
            {
                BindOption cap = opt;
                bool active = _selectedBind != null && _selectedBind.Ip == cap.Ip;
                var item = new Border
                {
                    CornerRadius = new CornerRadius(12),
                    Padding = new Thickness(12, 9, 12, 9),
                    Margin = new Thickness(0, 1, 0, 1),
                    Cursor = Cursors.Hand,
                    Background = active ? _pal.Brush(_pal.PrimaryContainer) : System.Windows.Media.Brushes.Transparent,
                    Child = new TextBlock
                    {
                        Text = cap.Label,
                        FontSize = 12.5,
                        FontWeight = active ? FontWeights.Bold : FontWeights.SemiBold,
                        Foreground = active ? _pal.Brush(_pal.OnPrimaryContainer) : _pal.Brush(_pal.OnSurface)
                    }
                };
                item.MouseEnter += (s, e) => { if (!active) item.Background = _pal.Brush(_pal.SurfaceHighest); };
                item.MouseLeave += (s, e) => { if (!active) item.Background = System.Windows.Media.Brushes.Transparent; };
                item.MouseLeftButtonUp += (s, e) =>
                {
                    _selectedBind = cap;
                    _bindText.Text = cap.Label;
                    _bindPopup.IsOpen = false;
                    ApplyNetwork();
                };
                _bindPopupList.Children.Add(item);
            }
        }

        private void AutoStartServer()
        {
            int port = 8989;
            for (int i = 0; i < 10; i++)
            {
                try
                {
                    _server.Start("0.0.0.0", port);
                    _portBox.Text = port.ToString();
                    ShowError(null);
                    UpdateStatusUi();
                    RefreshUrlList();
                    return;
                }
                catch { port++; }
            }
            ShowError("Ports 8989-8998 busy. Pick another port.");
            UpdateStatusUi();
        }

        private void ToggleServer()
        {
            if (_server.IsRunning) { _server.Stop(); ShowError(null); UpdateStatusUi(); }
            else ApplyNetwork();
        }

        private void ApplyNetwork()
        {
            int port;
            if (!int.TryParse(_portBox.Text.Trim(), out port) || port < 1 || port > 65535)
            {
                ShowError("Invalid port (1-65535).");
                return;
            }
            string ip = _selectedBind != null ? _selectedBind.Ip : "0.0.0.0";
            try { _server.Start(ip, port); ShowError(null); }
            catch (Exception ex) { ShowError(ex.Message); }
            UpdateStatusUi();
            RefreshUrlList();
        }

        private void ShowError(string msg)
        {
            _errText.Text = msg ?? "";
            _errText.Visibility = string.IsNullOrEmpty(msg) ? Visibility.Collapsed : Visibility.Visible;
        }

        private void AddFirewallRule()
        {
            int port;
            if (!int.TryParse(_portBox.Text.Trim(), out port) || port < 1 || port > 65535) return;
            try
            {
                Process.Start(new ProcessStartInfo
                {
                    FileName = "netsh",
                    Arguments = string.Format("advfirewall firewall add rule name=\"MaterialSpeed TCP {0}\" dir=in action=allow protocol=TCP localport={0}", port),
                    Verb = "runas",
                    UseShellExecute = true,
                    WindowStyle = ProcessWindowStyle.Hidden
                });
            }
            catch { }
        }

        private void UpdateStatusUi()
        {
            bool run = _server.IsRunning;
            if (run)
            {
                _statusLabel.Text = string.Format("Running  ·  {0}:{1}", _server.BindIp, _server.Port);
                _toggleText.Text = "Stop Server";
                _toggleIcon.Data = Geometry.Parse("M6 6 H18 V18 H6 Z");
                _toggleBtn.CornerRadius = new CornerRadius(16);
                _statusPill.Background = _pal.Brush(_pal.PrimaryContainer);
                _statusLabel.Foreground = _pal.Brush(_pal.OnPrimaryContainer);
                _statusDot.Fill = _pal.Brush(_pal.Primary);
                _toggleBtn.Background = _pal.Brush(_pal.TertiaryContainer);
                _toggleText.Foreground = _pal.Brush(_pal.OnTertiaryContainer);
                _toggleIcon.Fill = _pal.Brush(_pal.OnTertiaryContainer);
            }
            else
            {
                _statusLabel.Text = "Stopped";
                _toggleText.Text = "Start Server";
                _toggleIcon.Data = Geometry.Parse("M8 5 V19 L19 12 Z");
                _toggleBtn.CornerRadius = new CornerRadius(24);
                _statusPill.Background = _pal.Brush(_pal.SurfaceHigh);
                _statusLabel.Foreground = _pal.Brush(_pal.OnSurfaceVariant);
                _statusDot.Fill = _pal.Brush(_pal.OnSurfaceVariant);
                _toggleBtn.Background = _pal.Brush(_pal.Primary);
                _toggleText.Foreground = _pal.Brush(_pal.OnPrimary);
                _toggleIcon.Fill = _pal.Brush(_pal.OnPrimary);
            }
        }

        private void RefreshConfigChips()
        {
            StyleChipDict(_streamChips, _server.Config.Streams);
            StyleChipDict(_durChips, _server.Config.Duration);
            StyleChipDict(_chunkChips, _server.Config.DlChunkMb);
        }

        private void StyleChipDict(Dictionary<int, Border> dict, int activeVal)
        {
            foreach (var kv in dict)
            {
                bool active = kv.Key == activeVal;
                kv.Value.Background = active ? _pal.Brush(_pal.Primary) : _pal.Brush(_pal.SurfaceLow);
                kv.Value.CornerRadius = active ? new CornerRadius(10) : new CornerRadius(14);
                var tb = kv.Value.Child as TextBlock;
                if (tb != null) tb.Foreground = active ? _pal.Brush(_pal.OnPrimary) : _pal.Brush(_pal.OnSurfaceVariant);
            }
        }

        private void RefreshUrlList()
        {
            _urlList.Children.Clear();
            int port = _server.IsRunning ? _server.Port : 8989;
            int p;
            if (!_server.IsRunning && int.TryParse(_portBox.Text.Trim(), out p)) port = p;
            string ip = _server.IsRunning ? _server.BindIp : (_selectedBind != null ? _selectedBind.Ip : "0.0.0.0");

            var urls = NetworkHelper.GetReachableUrls(ip, port);
            if (urls.Count == 0) return;
            if (string.IsNullOrEmpty(_selectedQrUrl) || !urls.Contains(_selectedQrUrl)) _selectedQrUrl = urls[0];

            foreach (string url in urls)
            {
                string cap = url;
                bool sel = cap == _selectedQrUrl;
                var row = new Border
                {
                    CornerRadius = new CornerRadius(14),
                    Padding = new Thickness(12, 7, 7, 7),
                    Margin = new Thickness(0, 0, 0, 6),
                    Background = sel ? _pal.Brush(_pal.SecondaryContainer) : _pal.Brush(_pal.SurfaceLow),
                    Cursor = Cursors.Hand
                };
                var g = new Grid();
                g.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
                g.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
                g.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

                var txt = new TextBlock
                {
                    Text = cap,
                    FontSize = 12.5,
                    FontWeight = FontWeights.Bold,
                    VerticalAlignment = VerticalAlignment.Center,
                    Foreground = sel ? _pal.Brush(_pal.OnSecondaryContainer) : _pal.Brush(_pal.OnSurface),
                    TextTrimming = TextTrimming.CharacterEllipsis
                };
                Grid.SetColumn(txt, 0);
                g.Children.Add(txt);

                var copyBtn = new Border
                {
                    CornerRadius = new CornerRadius(10),
                    Padding = new Thickness(8, 4, 8, 4),
                    Margin = new Thickness(6, 0, 4, 0),
                    Background = _pal.Brush(_pal.SurfaceHigh),
                    Cursor = Cursors.Hand,
                    Child = new TextBlock { Text = "Copy", FontSize = 11, FontWeight = FontWeights.Bold, Foreground = _pal.Brush(_pal.OnSurface) }
                };
                copyBtn.MouseLeftButtonUp += (s, e) => { e.Handled = true; try { Clipboard.SetText(cap); } catch { } };
                Grid.SetColumn(copyBtn, 1);
                g.Children.Add(copyBtn);

                var openBtn = new Border
                {
                    CornerRadius = new CornerRadius(10),
                    Padding = new Thickness(8, 4, 8, 4),
                    Background = _pal.Brush(_pal.Primary),
                    Cursor = Cursors.Hand,
                    Child = new TextBlock { Text = "Open ↗", FontSize = 11, FontWeight = FontWeights.Bold, Foreground = _pal.Brush(_pal.OnPrimary) }
                };
                openBtn.MouseLeftButtonUp += (s, e) => { e.Handled = true; OpenUrl(cap); };
                Grid.SetColumn(openBtn, 2);
                g.Children.Add(openBtn);

                row.MouseLeftButtonUp += (s, e) => { _selectedQrUrl = cap; RefreshUrlList(); };
                row.Child = g;
                _urlList.Children.Add(row);
            }
            RenderQr(_selectedQrUrl);
        }

        private void RenderQr(string url)
        {
            _qrCanvas.Children.Clear();
            if (string.IsNullOrEmpty(url)) return;
            try
            {
                bool[,] m = QrEncoder.Encode(url);
                int n = m.GetLength(0);
                double cell = 118.0 / n;
                var dark = new SolidColorBrush(System.Windows.Media.Color.FromRgb(20, 18, 24));
                dark.Freeze();
                for (int y = 0; y < n; y++)
                    for (int x = 0; x < n; x++)
                    {
                        if (!m[y, x]) continue;
                        var r = new System.Windows.Shapes.Rectangle { Width = cell + 0.35, Height = cell + 0.35, Fill = dark };
                        Canvas.SetLeft(r, x * cell);
                        Canvas.SetTop(r, y * cell);
                        _qrCanvas.Children.Add(r);
                    }
                _qrLabel.Text = url.Replace("http://", "");
            }
            catch { }
        }

        private void RefreshRecentTests()
        {
            _histList.Children.Clear();
            var list = _server.GetRecentTests();
            if (list.Count == 0)
            {
                _histList.Children.Add(new TextBlock
                {
                    Text = "No tests recorded yet",
                    FontSize = 12,
                    Foreground = _pal.Brush(_pal.OnSurfaceVariant),
                    HorizontalAlignment = HorizontalAlignment.Center,
                    Margin = new Thickness(0, 26, 0, 0)
                });
                return;
            }

            foreach (var r in list)
            {
                var row = new Border
                {
                    CornerRadius = new CornerRadius(14),
                    Padding = new Thickness(12, 8, 12, 8),
                    Margin = new Thickness(0, 0, 0, 6),
                    Background = _pal.Brush(_pal.SurfaceLow)
                };
                var g = new Grid();
                g.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(60) });
                g.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
                g.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(95) });
                g.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(95) });
                g.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(82) });

                var t = new TextBlock { Text = r.Timestamp.ToString("HH:mm:ss"), FontSize = 11.5, FontWeight = FontWeights.SemiBold, Foreground = _pal.Brush(_pal.OnSurfaceVariant) };
                var ip = new TextBlock { Text = r.ClientIp, FontSize = 12, FontWeight = FontWeights.Bold, Foreground = _pal.Brush(_pal.OnSurface), TextTrimming = TextTrimming.CharacterEllipsis };
                var dl = new TextBlock { Text = string.Format("↓ {0:F1}", r.DownloadMbps), FontSize = 12.5, FontWeight = FontWeights.ExtraBold, Foreground = _pal.Brush(_pal.Primary) };
                var ul = new TextBlock { Text = string.Format("↑ {0:F1}", r.UploadMbps), FontSize = 12.5, FontWeight = FontWeights.ExtraBold, Foreground = _pal.Brush(_pal.Tertiary) };
                var pg = new TextBlock { Text = string.Format("{0:F1} / {1:F1} ms", r.PingMs, r.JitterMs), FontSize = 11, FontWeight = FontWeights.SemiBold, Foreground = _pal.Brush(_pal.OnSurfaceVariant), HorizontalAlignment = HorizontalAlignment.Right };

                Grid.SetColumn(t, 0);
                Grid.SetColumn(ip, 1);
                Grid.SetColumn(dl, 2);
                Grid.SetColumn(ul, 3);
                Grid.SetColumn(pg, 4);
                g.Children.Add(t);
                g.Children.Add(ip);
                g.Children.Add(dl);
                g.Children.Add(ul);
                g.Children.Add(pg);
                row.Child = g;
                _histList.Children.Add(row);
            }
        }

        private void OpenUrl(string url)
        {
            try { Process.Start(new ProcessStartInfo(url) { UseShellExecute = true }); }
            catch { }
        }

        private void OnTelemetryTick(object sender, EventArgs e)
        {
            DateTime now = DateTime.UtcNow;
            double dt = (now - _lastTick).TotalSeconds;
            if (dt < 0.05) return;
            _lastTick = now;

            long tx = _server.TotalTxBytes;
            long rx = _server.TotalRxBytes;
            _curTxMbps = (Math.Max(0, tx - _lastTx) * 8.0) / (dt * 1e6);
            _curRxMbps = (Math.Max(0, rx - _lastRx) * 8.0) / (dt * 1e6);
            _lastTx = tx;
            _lastRx = rx;

            _txVal.Text = FormatMbps(_curTxMbps);
            _rxVal.Text = FormatMbps(_curRxMbps);
            _streamsLabel.Text = _server.ActiveConnections + " active";

            _txHist.Add(_curTxMbps);
            _rxHist.Add(_curRxMbps);
            if (_txHist.Count > 50) _txHist.RemoveAt(0);
            if (_rxHist.Count > 50) _rxHist.RemoveAt(0);
            DrawSparkline();
        }

        private void OnWaveTick(object sender, EventArgs e)
        {
            double w = _wavyCanvas.ActualWidth;
            if (w < 20) return;

            bool run = _server.IsRunning;
            double traffic = _curTxMbps + _curRxMbps;
            _wavePhase += run ? (0.14 + Math.Min(0.42, traffic / 800.0)) : 0.0;
            double amp = run ? (traffic > 1.0 ? 6.0 : 2.8) : 0.0;

            _wavyCanvas.Children.Clear();
            var poly = new Polyline
            {
                Stroke = run ? (_curRxMbps > _curTxMbps ? _pal.Brush(_pal.Tertiary) : _pal.Brush(_pal.Primary)) : _pal.Brush(_pal.SurfaceHighest),
                StrokeThickness = 3.8,
                StrokeStartLineCap = PenLineCap.Round,
                StrokeEndLineCap = PenLineCap.Round,
                StrokeLineJoin = PenLineJoin.Round
            };
            var pts = new PointCollection();
            for (double x = 4; x <= w - 4; x += 3)
                pts.Add(new System.Windows.Point(x, 11.0 + Math.Sin((x / 28.0) * Math.PI * 2.0 - _wavePhase) * amp));
            poly.Points = pts;
            _wavyCanvas.Children.Add(poly);
        }

        private void DrawSparkline()
        {
            double w = _sparkCanvas.ActualWidth;
            double h = _sparkCanvas.ActualHeight;
            if (w < 20 || h < 20) return;
            _sparkCanvas.Children.Clear();
            if (_txHist.Count < 2) return;

            double maxV = 10.0;
            for (int i = 0; i < _txHist.Count; i++)
            {
                if (_txHist[i] > maxV) maxV = _txHist[i];
                if (_rxHist[i] > maxV) maxV = _rxHist[i];
            }
            maxV *= 1.15;

            DrawLine(_txHist, maxV, w, h, _pal.Primary);
            DrawLine(_rxHist, maxV, w, h, _pal.Tertiary);
        }

        private void DrawLine(List<double> data, double maxV, double w, double h, System.Windows.Media.Color col)
        {
            double step = w / Math.Max(1, data.Count - 1);
            var poly = new Polyline
            {
                Stroke = new SolidColorBrush(col),
                StrokeThickness = 2.4,
                StrokeLineJoin = PenLineJoin.Round,
                StrokeStartLineCap = PenLineCap.Round,
                StrokeEndLineCap = PenLineCap.Round
            };
            var area = new PointCollection();
            area.Add(new System.Windows.Point(0, h));
            for (int i = 0; i < data.Count; i++)
            {
                var pt = new System.Windows.Point(i * step, h - 4 - (data[i] / maxV) * (h - 8));
                poly.Points.Add(pt);
                area.Add(pt);
            }
            area.Add(new System.Windows.Point(w, h));
            _sparkCanvas.Children.Add(new Polygon
            {
                Points = area,
                Fill = new SolidColorBrush(System.Windows.Media.Color.FromArgb(40, col.R, col.G, col.B))
            });
            _sparkCanvas.Children.Add(poly);
        }

        private void ApplyTheme()
        {
            _pal = ThemeSystem.Get(_paletteKey, _isDark);

            _rootBorder.Background = _pal.Brush(_pal.Surface);
            _brandScallop.Fill = _pal.Brush(_pal.PrimaryContainer);
            _brandBolt.Fill = _pal.Brush(_pal.OnPrimaryContainer);
            _titleText.Foreground = _pal.Brush(_pal.OnSurface);
            _subtitlePill.Background = _pal.Brush(_pal.SecondaryContainer);
            _subtitleText.Foreground = _pal.Brush(_pal.OnSecondaryContainer);

            foreach (var kv in _paletteBtns)
            {
                bool active = kv.Key == _paletteKey;
                kv.Value.BorderBrush = active ? _pal.Brush(_pal.Primary) : System.Windows.Media.Brushes.Transparent;
                kv.Value.Background = active ? _pal.Brush(_pal.PrimaryContainer) : _pal.Brush(_pal.SurfaceLow);
                kv.Value.CornerRadius = active ? new CornerRadius(12) : new CornerRadius(16);
                var sp = kv.Value.Child as StackPanel;
                if (sp != null && sp.Children.Count > 1)
                {
                    var tb = sp.Children[1] as TextBlock;
                    if (tb != null) tb.Foreground = active ? _pal.Brush(_pal.OnPrimaryContainer) : _pal.Brush(_pal.OnSurface);
                }
            }

            _settingsBtn.Background = _pal.Brush(_pal.SurfaceContainer);
            _settingsGearIcon.Fill = _pal.Brush(_pal.OnSurface);
            StyleIcon(_trayBtn);
            StyleIcon(_minBtn);
            StyleIcon(_closeBtn);
            StyleIcon(_refreshBtn);
            _refreshBtn.Background = _pal.Brush(_pal.SurfaceHigh);

            // Settings Sheet theme
            _settingsSheet.Background = _pal.Brush(_pal.SurfaceHigh);
            _setHeader.Foreground = _pal.Brush(_pal.OnSurface);
            _setLblColor.Foreground = _pal.Brush(_pal.OnSurfaceVariant);
            _setLblTitle.Foreground = _pal.Brush(_pal.OnSurfaceVariant);
            _setTitleWrap.Background = _pal.Brush(_pal.SurfaceLow);
            _setTitleBox.Foreground = _pal.Brush(_pal.OnSurface);
            _setTitleBox.CaretBrush = _pal.Brush(_pal.Primary);
            _setLblBadge.Foreground = _pal.Brush(_pal.OnSurfaceVariant);
            _setBadgeWrap.Background = _pal.Brush(_pal.SurfaceLow);
            _setBadgeBox.Foreground = _pal.Brush(_pal.OnSurface);
            _setBadgeBox.CaretBrush = _pal.Brush(_pal.Primary);
            _setLblUnit.Foreground = _pal.Brush(_pal.OnSurfaceVariant);
            _setResetBtn.Background = _pal.Brush(_pal.SurfaceLow);
            _setResetText.Foreground = _pal.Brush(_pal.OnSurfaceVariant);
            _setDoneBtn.Background = _pal.Brush(_pal.Primary);
            _setDoneText.Foreground = _pal.Brush(_pal.OnPrimary);
            RefreshUnitChips();

            _statusCard.Background = _pal.Brush(_pal.SurfaceContainer);
            _netCard.Background = _pal.Brush(_pal.SurfaceContainer);
            _cfgCard.Background = _pal.Brush(_pal.SurfaceContainer);
            _accessCard.Background = _pal.Brush(_pal.SurfaceContainer);
            _telCard.Background = _pal.Brush(_pal.SurfaceContainer);
            _histCard.Background = _pal.Brush(_pal.SurfaceContainer);

            _streamsPill.Background = _pal.Brush(_pal.SurfaceLow);
            _streamsLabel.Foreground = _pal.Brush(_pal.OnSurfaceVariant);

            _netTitle.Foreground = _pal.Brush(_pal.OnSurface);
            _lblBind.Foreground = _pal.Brush(_pal.OnSurfaceVariant);
            _bindBtn.Background = _pal.Brush(_pal.SurfaceLow);
            _bindText.Foreground = _pal.Brush(_pal.OnSurface);
            _bindChev.Foreground = _pal.Brush(_pal.Primary);

            _lblPort.Foreground = _pal.Brush(_pal.OnSurfaceVariant);
            _portWrap.Background = _pal.Brush(_pal.SurfaceLow);
            _portBox.Foreground = _pal.Brush(_pal.OnSurface);
            _portBox.CaretBrush = _pal.Brush(_pal.Primary);

            foreach (var c in _portChips)
            {
                c.Background = _pal.Brush(_pal.SurfaceLow);
                var tb = c.Child as TextBlock;
                if (tb != null) tb.Foreground = _pal.Brush(_pal.OnSurface);
            }

            _applyBtn.Background = _pal.Brush(_pal.PrimaryContainer);
            _applyText.Foreground = _pal.Brush(_pal.OnPrimaryContainer);
            _fwBtn.Background = _pal.Brush(_pal.SecondaryContainer);
            _fwText.Foreground = _pal.Brush(_pal.OnSecondaryContainer);
            _errText.Foreground = _pal.Brush(_pal.Tertiary);

            _cfgTitle.Foreground = _pal.Brush(_pal.OnSurface);
            _lblStreams.Foreground = _pal.Brush(_pal.OnSurfaceVariant);
            _lblDuration.Foreground = _pal.Brush(_pal.OnSurfaceVariant);
            _lblChunk.Foreground = _pal.Brush(_pal.OnSurfaceVariant);

            _accessTitle.Foreground = _pal.Brush(_pal.OnSurface);
            _qrLabel.Foreground = _pal.Brush(_pal.OnSurfaceVariant);

            _txPill.Background = _pal.Brush(_pal.PrimaryContainer);
            SetFg(_txPill.Child as Panel, _pal.OnPrimaryContainer);
            _rxPill.Background = _pal.Brush(_pal.TertiaryContainer);
            SetFg(_rxPill.Child as Panel, _pal.OnTertiaryContainer);

            _histTitle.Foreground = _pal.Brush(_pal.OnSurface);
            _clearHistBtn.Background = _pal.Brush(_pal.SurfaceHigh);
            _clearHistText.Foreground = _pal.Brush(_pal.Primary);

            UpdateStatusUi();
            RefreshConfigChips();
            RefreshUrlList();
            RefreshRecentTests();
            DrawSparkline();
        }

        private void StyleIcon(Border btn)
        {
            btn.Background = _pal.Brush(_pal.SurfaceContainer);
            var vb = btn.Child as Viewbox;
            if (vb != null)
            {
                var tb = vb.Child as TextBlock;
                if (tb != null) tb.Foreground = _pal.Brush(_pal.OnSurface);
            }
        }

        private void SetFg(Panel p, System.Windows.Media.Color c)
        {
            if (p == null) return;
            var b = _pal.Brush(c);
            foreach (UIElement el in p.Children)
            {
                var tb = el as TextBlock;
                if (tb != null) tb.Foreground = b;
            }
        }

        private void LoadWindowIcon()
        {
            try
            {
                using (System.IO.Stream s = Assembly.GetExecutingAssembly().GetManifestResourceStream("MaterialSpeed.ico"))
                {
                    if (s != null)
                    {
                        var frame = BitmapFrame.Create(s, BitmapCreateOptions.PreservePixelFormat, BitmapCacheOption.OnLoad);
                        Icon = frame;
                    }
                }
            }
            catch { }
        }

        private void SetupTrayIcon()
        {
            try
            {
                System.Drawing.Icon trayIco = null;
                using (System.IO.Stream s = Assembly.GetExecutingAssembly().GetManifestResourceStream("MaterialSpeed.ico"))
                {
                    if (s != null) trayIco = new System.Drawing.Icon(s, 32, 32);
                }
                if (trayIco == null)
                {
                    trayIco = System.Drawing.Icon.ExtractAssociatedIcon(Assembly.GetExecutingAssembly().Location);
                }
                _trayIcon = new System.Windows.Forms.NotifyIcon
                {
                    Icon = trayIco,
                    Text = "MaterialSpeed Server",
                    Visible = false
                };
                var menu = new System.Windows.Forms.ContextMenuStrip();
                menu.Items.Add("Open", null, (s, e) => RestoreFromTray());
                menu.Items.Add("Open in Browser", null, (s, e) => { if (!string.IsNullOrEmpty(_selectedQrUrl)) OpenUrl(_selectedQrUrl); });
                menu.Items.Add("Exit", null, (s, e) => Close());
                _trayIcon.ContextMenuStrip = menu;
                _trayIcon.DoubleClick += (s, e) => RestoreFromTray();
            }
            catch { }
        }

        private void RestoreFromTray()
        {
            Show();
            WindowState = WindowState.Normal;
            Activate();
            if (_trayIcon != null) _trayIcon.Visible = false;
        }

        private static string FormatMbps(double mbps)
        {
            if (mbps >= 1000) return string.Format("{0:F0} Mbps", mbps);
            return string.Format("{0:F1} Mbps", mbps);
        }
    }
}
