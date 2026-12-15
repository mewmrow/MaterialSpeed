'use strict';
'require view';
'require form';
'require rpc';
'require uci';
'require poll';
'require ui';

var callStatus = rpc.declare({
	object: 'luci.materialspeed',
	method: 'status',
	expect: {}
});

var callClearResults = rpc.declare({
	object: 'luci.materialspeed',
	method: 'clear_results',
	expect: {}
});

var callNetworkDump = rpc.declare({
	object: 'network.interface',
	method: 'dump',
	expect: { interface: [] }
});

function formatBytes(b) {
	b = Number(b) || 0;
	if (b >= 1073741824) return (b / 1073741824).toFixed(2) + ' GB';
	return (b / 1048576).toFixed(1) + ' MB';
}

function collectLanIps(ifaces) {
	var ips = [];
	(ifaces || []).forEach(function (iface) {
		if (!iface['ipv4-address'] || iface.interface === 'loopback') return;
		iface['ipv4-address'].forEach(function (addr) {
			if (addr.address && ips.indexOf(addr.address) === -1) {
				ips.push({ ip: addr.address, name: iface.interface });
			}
		});
	});
	return ips;
}

return view.extend({
	load: function () {
		return Promise.all([
			uci.load('materialspeed'),
			callStatus().catch(function () { return {}; }),
			callNetworkDump().catch(function () { return []; })
		]);
	},

	render: function (data) {
		var initialStatus = data[1] || {};
		var lanIps = collectLanIps(data[2]);
		var m, s, o;

		var statusTextEl = E('span', { 'class': 'label' }, _('Checking...'));
		var trafficEl = E('span', {}, '—');
		var linksEl = E('div', { 'style': 'display:flex;flex-wrap:wrap;gap:6px;margin-top:4px;' });
		var resultsBodyEl = E('div', { 'class': 'table cbi-section-table' });

		function renderStatus(st) {
			st = st || {};
			var running = !!st.running;
			var port = st.port || uci.get('materialspeed', 'main', 'port') || '8989';
			var bind = st.bind || uci.get('materialspeed', 'main', 'bind') || '0.0.0.0';

			statusTextEl.className = running ? 'label notice' : 'label warning';
			statusTextEl.textContent = running
				? _('Running') + ' (' + bind + ':' + port + ')'
				: _('Stopped');

			trafficEl.textContent =
				'TX ' + (Number(st.txMbps) || 0).toFixed(1) + ' Mbps (' + formatBytes(st.totalTxBytes) + ')  |  ' +
				'RX ' + (Number(st.rxMbps) || 0).toFixed(1) + ' Mbps (' + formatBytes(st.totalRxBytes) + ')  |  ' +
				(st.activeConnections || 0) + ' ' + _('active');

			linksEl.innerHTML = '';
			var urls = [];
			if (bind === '0.0.0.0') {
				if (window.location.hostname) {
					urls.push('http://' + window.location.hostname + ':' + port);
				}
				lanIps.forEach(function (entry) {
					var u = 'http://' + entry.ip + ':' + port;
					if (urls.indexOf(u) === -1) urls.push(u);
				});
			} else {
				urls.push('http://' + bind + ':' + port);
			}

			urls.forEach(function (u) {
				linksEl.appendChild(E('a', {
					'class': 'btn cbi-button cbi-button-action',
					'href': u,
					'target': '_blank',
					'rel': 'noopener'
				}, u + ' ↗'));
			});

			resultsBodyEl.innerHTML = '';
			resultsBodyEl.appendChild(E('div', { 'class': 'tr table-titles' }, [
				E('div', { 'class': 'th' }, _('Time')),
				E('div', { 'class': 'th' }, _('Client IP')),
				E('div', { 'class': 'th' }, _('Download')),
				E('div', { 'class': 'th' }, _('Upload')),
				E('div', { 'class': 'th' }, _('Ping / Jitter'))
			]));

			var tests = Array.isArray(st.recentTests) ? st.recentTests : [];
			if (!tests.length) {
				resultsBodyEl.appendChild(E('div', { 'class': 'tr placeholder' }, [
					E('div', { 'class': 'td' }, E('em', {}, _('No tests recorded yet')))
				]));
			} else {
				tests.forEach(function (r) {
					resultsBodyEl.appendChild(E('div', { 'class': 'tr' }, [
						E('div', { 'class': 'td' }, r.time || '—'),
						E('div', { 'class': 'td' }, r.ip || '—'),
						E('div', { 'class': 'td' }, (Number(r.dl) || 0).toFixed(1) + ' Mbps'),
						E('div', { 'class': 'td' }, (Number(r.ul) || 0).toFixed(1) + ' Mbps'),
						E('div', { 'class': 'td' }, (Number(r.ping) || 0).toFixed(1) + ' / ' + (Number(r.jitter) || 0).toFixed(2) + ' ms')
					]));
				});
			}
		}

		renderStatus(initialStatus);

		poll.add(function () {
			return callStatus().then(renderStatus).catch(function () {});
		}, 2);

		m = new form.Map('materialspeed', _('MaterialSpeed'),
			_('Local network speedtest server with an embedded Material 3 Expressive web interface.'));

		/* Live Status Section (native LuCI cbi-section) */
		s = m.section(form.NamedSection, 'main', 'materialspeed', _('Server Status'));
		s.anonymous = false;
		s.addremove = false;

		o = s.option(form.DummyValue, '_status', _('Service'));
		o.rawhtml = true;
		o.cfgvalue = function () { return statusTextEl; };

		o = s.option(form.DummyValue, '_traffic', _('Live Traffic'));
		o.rawhtml = true;
		o.cfgvalue = function () { return trafficEl; };

		o = s.option(form.DummyValue, '_links', _('Speedtest URL'));
		o.rawhtml = true;
		o.cfgvalue = function () { return linksEl; };

		/* Network & Appearance Settings */
		s = m.section(form.NamedSection, 'main', 'materialspeed', _('Configuration'));
		s.anonymous = false;
		s.addremove = false;

		o = s.option(form.Flag, 'enabled', _('Enable'));
		o.rmempty = false;

		o = s.option(form.Value, 'bind', _('Bind Address'));
		o.value('0.0.0.0', _('0.0.0.0 (All interfaces)'));
		lanIps.forEach(function (entry) {
			o.value(entry.ip, entry.ip + ' (' + entry.name + ')');
		});
		o.value('127.0.0.1', '127.0.0.1 (Loopback)');
		o.default = '0.0.0.0';
		o.datatype = 'ip4addr';

		o = s.option(form.Value, 'port', _('Port'));
		o.datatype = 'port';
		o.default = '8989';

		o = s.option(form.ListValue, 'palette', _('Accent Color'));
		o.value('violet', _('Violet'));
		o.value('blue', _('Blue'));
		o.value('teal', _('Teal'));
		o.value('coral', _('Coral'));
		o.value('green', _('Green'));
		o.default = 'violet';

		o = s.option(form.Value, 'title', _('Web Page Title'));
		o.default = 'MaterialSpeed';
		o.placeholder = 'MaterialSpeed';

		o = s.option(form.Value, 'badge', _('Web Server Badge'));
		o.placeholder = 'Auto (OpenWrt · hostname)';
		o.rmempty = true;

		o = s.option(form.ListValue, 'default_unit', _('Default Speed Unit'));
		o.value('mbps', 'Mbps');
		o.value('mbs', 'MB/s');
		o.default = 'mbps';

		o = s.option(form.ListValue, 'streams', _('Parallel Streams'));
		o.value('1', '1');
		o.value('4', '4');
		o.value('8', '8');
		o.value('16', '16');
		o.default = '8';

		o = s.option(form.ListValue, 'duration', _('Phase Duration'));
		o.value('5', '5 s');
		o.value('10', '10 s');
		o.value('15', '15 s');
		o.value('20', '20 s');
		o.default = '10';

		o = s.option(form.ListValue, 'dl_chunk_mb', _('Download Chunk Size'));
		o.value('16', '16 MB');
		o.value('32', '32 MB');
		o.value('64', '64 MB');
		o.default = '32';

		return m.render().then(function (mapEl) {
			var clearBtn = E('button', {
				'class': 'btn cbi-button cbi-button-negative',
				'style': 'float:right;',
				'click': ui.createHandlerFn(this, function () {
					return callClearResults().then(function () {
						return callStatus().then(renderStatus);
					});
				})
			}, _('Clear'));

			var histSection = E('div', { 'class': 'cbi-section' }, [
				E('h3', {}, [_('Recent Tests'), clearBtn]),
				resultsBodyEl
			]);

			mapEl.appendChild(histSection);
			return mapEl;
		});
	}
});
