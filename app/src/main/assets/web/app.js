(() => {
  const $ = (sel) => document.querySelector(sel);
  const $$ = (sel) => Array.from(document.querySelectorAll(sel));

  let termMode = 'chroot';
  let termHistory = [];
  let histIdx = -1;
  let currentPath = '/root';
  let editingPath = '';
  let pollTimer = null;

  const toast = (msg) => {
    const el = $('#toast');
    el.textContent = msg;
    el.classList.remove('hidden');
    clearTimeout(toast._t);
    toast._t = setTimeout(() => el.classList.add('hidden'), 2800);
  };

  async function api(path, opts = {}) {
    const res = await fetch(path, {
      credentials: 'same-origin',
      headers: {
        ...(opts.body && typeof opts.body === 'string' ? { 'Content-Type': 'application/json' } : {}),
        ...(opts.headers || {}),
      },
      ...opts,
    });
    if (res.status === 401 && path !== '/api/login') {
      showLogin();
      throw new Error('Unauthorized');
    }
    return res;
  }

  function showLogin() {
    clearInterval(pollTimer);
    $('#app-shell').classList.add('hidden');
    $('#login-screen').classList.remove('hidden');
  }

  function showApp() {
    $('#login-screen').classList.add('hidden');
    $('#app-shell').classList.remove('hidden');
    refreshStatus();
    refreshLogs();
    loadFiles(currentPath);
    clearInterval(pollTimer);
    pollTimer = setInterval(() => {
      refreshStatus();
      if ($('#tab-logs').classList.contains('active')) refreshLogs();
    }, 2000);
  }

  $('#login-form').addEventListener('submit', async (e) => {
    e.preventDefault();
    const errEl = $('#login-error');
    errEl.classList.add('hidden');
    try {
      const res = await api('/api/login', {
        method: 'POST',
        body: JSON.stringify({ password: $('#login-password').value }),
      });
      const data = await res.json();
      if (!res.ok) {
        errEl.textContent = data.error || 'Login gagal';
        errEl.classList.remove('hidden');
        return;
      }
      $('#login-password').value = '';
      showApp();
    } catch (err) {
      errEl.textContent = err.message;
      errEl.classList.remove('hidden');
    }
  });

  $('#logout-btn').addEventListener('click', async () => {
    await api('/api/logout', { method: 'POST' }).catch(() => {});
    showLogin();
  });

  // Navigation
  const titles = {
    overview: ['Overview', 'Monitoring realtime & kontrol Linux chroot'],
    terminal: ['Terminal', 'Eksekusi perintah di Linux chroot atau Android root'],
    files: ['File Manager', 'Kelola, edit, upload & download file di dalam rootfs'],
    apps: ['Deploy & Apps', 'Deploy web via file/Git & jalankan Bot WA / API 24/7'],
    packages: ['Services & Stack', 'Install satu klik stack server VPS'],
    toolbox: ['Toolbox', 'Cron, port aktif, proses, backup, timezone & services.sh'],
    tunnel: ['Tunnel Publik', 'Cloudflare Tunnel, Tailscale & Ngrok'],
    logs: ['Logs', 'Riwayat aktivitas PocketVPS'],
  };

  $$('.nav-btn').forEach((btn) => {
    btn.addEventListener('click', () => {
      const tab = btn.dataset.tab;
      $$('.nav-btn').forEach((b) => b.classList.toggle('active', b === btn));
      $$('.tab').forEach((t) => t.classList.toggle('active', t.id === `tab-${tab}`));
      $('#page-title').textContent = titles[tab][0];
      $('#page-sub').textContent = titles[tab][1];
      if (tab === 'logs') refreshLogs();
      if (tab === 'files') loadFiles(currentPath);
      if (tab === 'toolbox') refreshToolbox();
    });
  });

  function formatUptime(sec) {
    const d = Math.floor(sec / 86400);
    const h = Math.floor((sec % 86400) / 3600);
    const m = Math.floor((sec % 3600) / 60);
    return `${d > 0 ? d + 'h ' : ''}${h}j ${m}m`;
  }

  function formatBytes(b) {
    if (b < 1024) return `${b} B`;
    if (b < 1048576) return `${(b / 1024).toFixed(1)} KB`;
    if (b < 1073741824) return `${(b / 1048576).toFixed(1)} MB`;
    return `${(b / 1073741824).toFixed(2)} GB`;
  }

  function formatSpeed(kbps) {
    if (!kbps) return '0.0 KB/s';
    return kbps >= 1024 ? `${(kbps / 1024).toFixed(2)} MB/s` : `${kbps.toFixed(1)} KB/s`;
  }

  function drawSpark(el, values, color) {
    if (!values || values.length < 2) { el.innerHTML = ''; return; }
    const w = 120, h = 28;
    const pts = values.map((v, i) => {
      const x = (i / (values.length - 1)) * w;
      const y = h - (Math.max(0, Math.min(100, v)) / 100) * (h - 2) - 1;
      return `${x.toFixed(1)},${y.toFixed(1)}`;
    }).join(' ');
    el.innerHTML = `<polyline fill="none" stroke="${color}" stroke-width="2" points="${pts}" />`;
  }

  function pill(label, cls) {
    const s = document.createElement('span');
    s.className = `pill ${cls}`;
    s.textContent = label;
    return s;
  }

  let stacksRendered = false;

  async function refreshStatus() {
    try {
      const res = await api('/api/status');
      if (!res.ok) return;
      const d = await res.json();
      const m = d.metrics;
      const r = d.rootfs;
      const t = d.tunnel;

      $('#side-ip').textContent = `${m.primaryIp}:${d.webPort}`;
      $('#busy-badge').classList.toggle('hidden', !d.busy);
      $('#busy-badge').textContent = d.busyMessage || 'Memproses...';

      $('#stat-cpu').textContent = `${m.cpuPercent.toFixed(1)}%`;
      $('#bar-cpu').style.width = `${Math.min(100, m.cpuPercent)}%`;
      drawSpark($('#spark-cpu'), m.cpuHistory, '#22d3ee');

      const ramPct = m.ramTotalMb > 0 ? (m.ramUsedMb / m.ramTotalMb) * 100 : 0;
      $('#stat-ram').textContent = `${m.ramUsedMb} / ${m.ramTotalMb} MB (${ramPct.toFixed(0)}%)`;
      $('#bar-ram').style.width = `${Math.min(100, ramPct)}%`;
      drawSpark($('#spark-ram'), m.ramHistory, '#10b981');

      const stPct = m.storageTotalGb > 0 ? (m.storageUsedGb / m.storageTotalGb) * 100 : 0;
      $('#stat-storage').textContent = `${m.storageUsedGb.toFixed(1)} / ${m.storageTotalGb.toFixed(1)} GB`;
      $('#bar-storage').style.width = `${Math.min(100, stPct)}%`;
      $('#stat-rootfs-size').textContent = `Sisa: ${(m.storageFreeGb || 0).toFixed(1)} GB • Rootfs: ${r.sizeMb} MB`;

      $('#stat-bat').textContent = `${m.batteryPercent}% • ${m.batteryTempC.toFixed(1)}°C`;
      $('#stat-bat-sub').textContent = `${m.isCharging ? 'Mengisi daya' : 'Baterai'} • ${m.batteryHealth || 'Normal'}${m.thermalWarning ? ' • SUHU TINGGI!' : ''}`;
      $('#stat-bat-power').textContent = `${m.batteryVoltageMv ? (m.batteryVoltageMv / 1000).toFixed(2) + 'V' : '-'} • ${m.batteryCurrentMa || 0} mA • ${(m.batteryPowerW || 0).toFixed(1)}W`;

      $('#stat-net-speed').textContent = `↓ ${formatSpeed(m.rxSpeedKbps)}`;
      $('#stat-net-up').textContent = `↑ ${formatSpeed(m.txSpeedKbps)}`;
      $('#stat-net-total').textContent = `Total: ↓ ${(m.rxTotalMb || 0).toFixed(1)} MB · ↑ ${(m.txTotalMb || 0).toFixed(1)} MB`;

      const pills = $('#status-pills');
      pills.innerHTML = '';
      pills.append(
        d.activeRuntime === 'proot'
          ? pill(`Mode: PRoot (Non-Root)`, d.prootAvailable ? 'ok' : 'err')
          : pill(`Root: ${d.root.available ? d.root.manager : 'Non-root'}`, d.root.available ? 'ok' : 'err'),
        pill(`${d.activeRuntime === 'proot' ? 'PRoot' : 'Chroot'}: ${r.mounted ? 'Ready' : (r.installed ? 'Terpasang' : 'Belum ada')}`, r.mounted ? 'ok' : 'warn'),
        pill(`SSH :${d.sshPort} ${r.sshRunning ? 'ON' : 'OFF'}`, r.sshRunning ? 'ok' : 'warn'),
        pill(`Web :${d.webPort} ON`, 'ok'),
        pill(`Tunnel: ${t.running ? 'ON' : 'OFF'}`, t.running ? 'ok' : 'warn'),
      );

      $('#host-info').innerHTML = '';
      const infoRows = [
        ['Distro', `${r.distro} (${r.arch || '-'})`],
        ['Device', m.deviceModel],
        ['Android', m.androidVersion],
        ['Kernel', m.kernelVersion],
        ['CPU / Load', `${m.cpuCores} core • ${(m.loadAvg1m || 0).toFixed(2)} / ${(m.loadAvg5m || 0).toFixed(2)}${m.cpuFreqMhz ? ' • ' + m.cpuFreqMhz + ' MHz' : ''}`],
        ['RAM / Swap', `Sisa ${m.ramAvailMb || 0} MB${m.swapTotalMb ? ' • Swap ' + m.swapUsedMb + '/' + m.swapTotalMb + ' MB' : ''}`],
        ['Uptime', formatUptime(m.uptimeSeconds)],
        ['Jaringan', m.networkType],
        ['IP Lokal', (m.localIps || []).join(', ') || m.primaryIp],
        ['SSH Cmd', `ssh root@${m.primaryIp} -p ${d.sshPort}`],
      ];
      infoRows.forEach(([k, v]) => {
        const dt = document.createElement('dt'); dt.textContent = k;
        const dd = document.createElement('dd'); dd.className = 'mono'; dd.textContent = v;
        $('#host-info').append(dt, dd);
      });

      // Live Installer Console in Services & Stack tab
      if (d.installConsole) {
        const ic = d.installConsole;
        $('#inst-title').textContent = ic.title || 'Console Installer';
        const badge = $('#inst-badge');
        if (ic.running) {
          badge.className = 'pill warn';
          badge.textContent = 'BERJALAN...';
        } else if (ic.exitCode === 0) {
          badge.className = 'pill ok';
          badge.textContent = 'OK (0)';
        } else if (ic.exitCode !== null && ic.exitCode !== undefined) {
          badge.className = 'pill err';
          badge.textContent = `ERROR (${ic.exitCode})`;
        } else {
          badge.className = 'pill';
          badge.textContent = 'SIAP';
        }
        const box = $('#inst-console');
        box.innerHTML = '';
        if (!ic.lines || !ic.lines.length) {
          const empty = document.createElement('div');
          empty.className = 'muted';
          empty.textContent = 'Output live saat memasang Node.js, Python, Nginx, Redis, atau cloudflared tampil di sini.';
          box.append(empty);
        } else {
          ic.lines.forEach((l) => {
            const div = document.createElement('div');
            div.className = `cl-${l.kind || 'out'}`;
            div.textContent = l.text;
            box.append(div);
          });
          box.scrollTop = box.scrollHeight;
        }
      }

      // Tunnel info
      $('#tun-status').textContent = t.statusText;
      if (t.publicUrl) {
        $('#tun-url-box').classList.remove('hidden');
        $('#tun-url').textContent = t.publicUrl;
        $('#tun-url').href = t.publicUrl;
      } else {
        $('#tun-url-box').classList.add('hidden');
      }
      $('#ts-status').textContent = t.tailscaleInstalled ? (t.tailscaleIp || 'Terpasang') : 'Belum terpasang';
      $('#ng-status').textContent = t.ngrokInstalled ? 'Terpasang' : 'Belum terpasang';

      if (d.stacks) {
        const grid = $('#stack-grid');
        grid.innerHTML = '';
        d.stacks.forEach((s) => {
          const card = document.createElement('div');
          card.className = 'card';
          if (s.installed) card.style.borderColor = 'rgba(16,185,129,.55)';
          const row = document.createElement('div');
          row.className = 'row-between';
          const h = document.createElement('h3'); h.style.margin = '0'; h.textContent = s.title;
          row.append(h);
          if (s.installed) row.append(pill('TERPASANG', 'ok'));
          const p = document.createElement('p'); p.className = 'muted small'; p.textContent = s.description;
          const pkgs = document.createElement('div');
          pkgs.className = 'mono small';
          pkgs.style.color = s.installed ? '#10b981' : '#8b9bb4';
          pkgs.textContent = s.installed
            ? `Versi: ${s.version} · ${s.packages.join(' · ')}`
            : s.packages.join(' · ');
          const actions = document.createElement('div');
          actions.className = 'btn-row';
          const btn = document.createElement('button');
          btn.className = s.installed ? 'btn ghost' : 'btn primary';
          btn.textContent = s.installed ? 'Terpasang' : 'Install Stack';
          btn.disabled = !!s.installed || !!d.busy;
          if (s.installed) btn.style.opacity = '0.55';
          btn.onclick = () => serviceAction({ action: 'install_stack', stackId: s.id });
          actions.append(btn);
          if (s.installed) {
            const up = document.createElement('button');
            up.className = 'btn ghost small';
            up.textContent = 'Perbarui';
            up.disabled = !!d.busy;
            up.onclick = () => serviceAction({ action: 'install_stack', stackId: s.id });
            actions.append(up);
          }
          card.append(row, p, pkgs, actions);
          grid.append(card);
        });
      }

      // Render deployed apps list
      const appsBox = $('#apps-list');
      if (appsBox) {
        appsBox.innerHTML = '';
        const apps = d.deployedApps || [];
        if (!apps.length) {
          const empty = document.createElement('div');
          empty.className = 'muted small';
          empty.textContent = 'Belum ada app terdeploy.';
          appsBox.append(empty);
        } else {
          apps.forEach((a) => {
            const card = document.createElement('div');
            card.className = 'card';
            if (a.running) card.style.borderColor = 'rgba(16,185,129,.5)';
            const top = document.createElement('div'); top.className = 'row-between';
            const title = document.createElement('h3'); title.style.margin = '0'; title.textContent = a.name;
            top.append(title, pill(a.running ? 'AKTIF' : 'MATI', a.running ? 'ok' : 'warn'));
            const meta = document.createElement('div'); meta.className = 'muted small mono';
            meta.textContent = `${a.typeLabel} · ${a.sourceKind}${a.port ? ' · :' + a.port : ''}${a.pid ? ' · PID ' + a.pid : ''}`;
            const pth = document.createElement('div'); pth.className = 'muted small mono'; pth.textContent = a.path;
            const btns = document.createElement('div'); btns.className = 'btn-row';
            const toggle = document.createElement('button');
            toggle.className = `btn small ${a.running ? 'danger' : 'ok'}`;
            toggle.textContent = a.running ? 'Stop' : 'Start';
            toggle.onclick = () => appAction(a.slug, a.running ? 'stop' : 'start');
            btns.append(toggle);
            if (a.sourceKind === 'git') {
              const pull = document.createElement('button'); pull.className = 'btn ghost small'; pull.textContent = 'Pull';
              pull.onclick = () => appAction(a.slug, 'pull');
              btns.append(pull);
            }
            const logBtn = document.createElement('button'); logBtn.className = 'btn ghost small'; logBtn.textContent = 'Log';
            logBtn.onclick = () => appAction(a.slug, 'logs');
            const del = document.createElement('button'); del.className = 'btn danger small'; del.textContent = 'Hapus';
            del.onclick = () => { if (confirm(`Hapus ${a.name}?`)) appAction(a.slug, 'delete'); };
            btns.append(logBtn, del);
            card.append(top, meta, pth, btns);
            appsBox.append(card);
          });
        }
      }
    } catch (_) {}
  }

  async function serviceAction(payload) {
    try {
      const res = await api('/api/service', { method: 'POST', body: JSON.stringify(payload) });
      const data = await res.json();
      toast(data.message || data.error || (res.ok ? 'Berhasil' : 'Gagal'));
      setTimeout(refreshStatus, 600);
    } catch (e) {
      toast(e.message);
    }
  }

  async function appAction(slug, action) {
    try {
      const res = await api('/api/apps/action', { method: 'POST', body: JSON.stringify({ slug, action }) });
      const data = await res.json();
      toast(data.message || data.error || 'Selesai');
      if (action === 'logs') {
        document.querySelector('[data-tab="packages"]')?.click();
      }
      setTimeout(refreshStatus, 600);
    } catch (e) {
      toast(e.message);
    }
  }

  $$('[data-action]').forEach((btn) => {
    btn.addEventListener('click', () => serviceAction({ action: btn.dataset.action }));
  });
  $('#refresh-btn').addEventListener('click', () => { refreshStatus(); refreshLogs(); });
  $('#btn-quick-tun').addEventListener('click', () => serviceAction({ action: 'start_quick_tunnel', targetUrl: $('#tun-target').value.trim() }));
  $('#btn-named-tun').addEventListener('click', () => serviceAction({ action: 'start_named_tunnel', token: $('#tun-token').value.trim() }));
  $('#btn-deploy-git')?.addEventListener('click', async () => {
    const payload = {
      name: $('#dep-name').value.trim(),
      type: $('#dep-type').value,
      repoUrl: $('#dep-url').value.trim(),
      branch: $('#dep-branch').value.trim() || 'main',
      port: parseInt($('#dep-port').value, 10) || 8081,
    };
    const res = await api('/api/apps/deploy-git', { method: 'POST', body: JSON.stringify(payload) });
    const data = await res.json();
    toast(data.message || data.error || 'Deploy dimulai');
    if (res.ok) document.querySelector('[data-tab="packages"]')?.click();
  });
  $('#dep-file-input')?.addEventListener('change', async (e) => {
    const file = e.target.files[0];
    if (!file) return;
    const name = $('#dep-file-name').value.trim() || file.name.replace(/\.[^.]+$/, '');
    const type = $('#dep-type').value || 'static';
    const port = parseInt($('#dep-port').value, 10) || 8081;
    toast(`Mengupload & deploy ${file.name}...`);
    const res = await api(
      `/api/apps/deploy-file?name=${encodeURIComponent(name)}&fileName=${encodeURIComponent(file.name)}&type=${encodeURIComponent(type)}&port=${port}`,
      { method: 'PUT', body: file },
    );
    const data = await res.json();
    toast(data.ok ? 'Deploy file berhasil!' : (data.message || data.error || 'Gagal deploy'));
    e.target.value = '';
    refreshStatus();
  });
  $('#btn-wabot-tpl')?.addEventListener('click', async () => {
    const name = $('#dep-file-name').value.trim() || 'bot-wa';
    const res = await api('/api/apps/template-wabot', { method: 'POST', body: JSON.stringify({ name }) });
    const data = await res.json();
    toast(data.message || data.error || 'Template Bot WA dibuat');
    if (res.ok) document.querySelector('[data-tab="packages"]')?.click();
  });

  // Terminal
  $$('[data-mode]').forEach((chip) => {
    chip.addEventListener('click', () => {
      termMode = chip.dataset.mode;
      $$('[data-mode]').forEach((c) => c.classList.toggle('active', c === chip));
      $('#term-prompt').textContent = termMode === 'chroot' ? 'root@pocketvps:~#' : 'android-root:/#';
    });
  });

  $$('[data-cmd]').forEach((chip) => {
    chip.addEventListener('click', () => {
      $('#term-input').value = chip.dataset.cmd;
      $('#term-input').focus();
    });
  });

  $('#term-clear').addEventListener('click', () => { $('#term-output').textContent = ''; });

  $('#term-input').addEventListener('keydown', (e) => {
    if (e.key === 'ArrowUp' && termHistory.length) {
      histIdx = Math.max(0, histIdx - 1);
      $('#term-input').value = termHistory[histIdx];
    } else if (e.key === 'ArrowDown' && termHistory.length) {
      histIdx = Math.min(termHistory.length, histIdx + 1);
      $('#term-input').value = termHistory[histIdx] || '';
    }
  });

  $('#term-form').addEventListener('submit', async (e) => {
    e.preventDefault();
    const cmd = $('#term-input').value.trim();
    if (!cmd) return;
    termHistory.push(cmd);
    histIdx = termHistory.length;
    $('#term-input').value = '';
    const out = $('#term-output');
    out.textContent += `${$('#term-prompt').textContent} ${cmd}\n`;
    out.scrollTop = out.scrollHeight;
    try {
      const res = await api('/api/terminal', {
        method: 'POST',
        body: JSON.stringify({ mode: termMode, command: cmd }),
      });
      const data = await res.json();
      out.textContent += `${data.output || data.error || ''}\n[exit ${data.exitCode ?? '?'}]\n\n`;
      out.scrollTop = out.scrollHeight;
    } catch (err) {
      out.textContent += `Error: ${err.message}\n\n`;
    }
  });

  // File Manager
  async function loadFiles(path, searchQuery = '') {
    currentPath = path || '/';
    $('#fm-path').value = currentPath;
    try {
      const endpoint = searchQuery
        ? `/api/files/search?path=${encodeURIComponent(currentPath)}&q=${encodeURIComponent(searchQuery)}`
        : `/api/files?path=${encodeURIComponent(currentPath)}`;
      const res = await api(endpoint);
      if (!res.ok) return;
      const data = await res.json();
      currentPath = data.path;
      $('#fm-path').value = currentPath;
      const tbody = $('#fm-body');
      tbody.innerHTML = '';
      (data.files || []).forEach((f) => {
        const tr = document.createElement('tr');
        const tdName = document.createElement('td');
        const link = document.createElement('button');
        link.className = `file-link ${f.type === 'dir' ? '' : 'file'}`;
        link.textContent = f.type === 'dir' ? `📁 ${f.name}/` : f.name;
        link.onclick = () => {
          if (f.type === 'dir') loadFiles(f.path);
          else openEditor(f.path);
        };
        tdName.append(link);

        const tdSize = document.createElement('td'); tdSize.className = 'mono'; tdSize.textContent = f.type === 'dir' ? '-' : formatBytes(f.size);
        const tdMode = document.createElement('td'); tdMode.className = 'mono small muted'; tdMode.textContent = f.mode;
        const tdAct = document.createElement('td');
        const grp = document.createElement('div');
        grp.className = 'act-group';

        const ren = document.createElement('button');
        ren.className = 'btn ghost small';
        ren.textContent = 'Rename';
        ren.onclick = async () => {
          const nn = prompt('Nama baru:', f.name);
          if (!nn || nn === f.name) return;
          const parent = f.path.includes('/') ? f.path.slice(0, f.path.lastIndexOf('/')) || '/' : '/';
          const newPath = parent === '/' ? `/${nn}` : `${parent}/${nn}`;
          const rr = await api('/api/files/rename', { method: 'POST', body: JSON.stringify({ oldPath: f.path, newPath }) });
          const rj = await rr.json();
          toast(rj.ok ? 'Nama diubah' : (rj.message || rj.error || 'Gagal rename'));
          loadFiles(currentPath);
        };
        grp.append(ren);

        const chm = document.createElement('button');
        chm.className = 'btn ghost small';
        chm.textContent = 'Chmod';
        chm.onclick = async () => {
          const m = prompt('Mode octal (mis. 644, 755, 600):', f.type === 'dir' ? '755' : '644');
          if (!m) return;
          const cr = await api('/api/files/chmod', { method: 'POST', body: JSON.stringify({ path: f.path, mode: m }) });
          const cj = await cr.json();
          toast(cj.ok ? `Chmod ${m} diterapkan` : (cj.message || cj.error || 'Gagal chmod'));
          loadFiles(currentPath);
        };
        grp.append(chm);

        const lower = (f.name || '').toLowerCase();
        const isArc = lower.endsWith('.zip') || lower.endsWith('.tar.gz') || lower.endsWith('.tgz') || lower.endsWith('.tar.xz') || lower.endsWith('.tar');
        const arcBtn = document.createElement('button');
        arcBtn.className = isArc ? 'btn ok small' : 'btn ghost small';
        arcBtn.textContent = isArc ? 'Extract' : 'Zip';
        arcBtn.onclick = async () => {
          const ar = await api(isArc ? '/api/files/extract' : '/api/files/zip', { method: 'POST', body: JSON.stringify({ path: f.path }) });
          const aj = await ar.json();
          toast(aj.message || aj.error || (aj.ok ? 'Selesai' : 'Gagal'));
          loadFiles(currentPath);
        };
        grp.append(arcBtn);

        if (f.type !== 'dir') {
          const dl = document.createElement('a');
          dl.className = 'btn ghost small';
          dl.textContent = 'Unduh';
          dl.href = `/api/files/download?path=${encodeURIComponent(f.path)}`;
          grp.append(dl);
        }

        const del = document.createElement('button');
        del.className = 'btn danger small';
        del.textContent = 'Hapus';
        del.onclick = async () => {
          if (!confirm(`Hapus ${f.path}?`)) return;
          const dr = await api(`/api/files?path=${encodeURIComponent(f.path)}`, { method: 'DELETE' });
          const dj = await dr.json();
          toast(dj.ok ? 'Dihapus' : (dj.message || 'Gagal hapus'));
          loadFiles(currentPath);
        };
        grp.append(del);

        tdAct.append(grp);
        tr.append(tdName, tdSize, tdMode, tdAct);
        tbody.append(tr);
      });
    } catch (_) {}
  }

  $$('[data-bm]').forEach((b) => {
    b.addEventListener('click', () => {
      $('#fm-search').value = '';
      loadFiles(b.dataset.bm);
    });
  });
  $('#fm-go').addEventListener('click', () => loadFiles($('#fm-path').value));
  $('#fm-search-btn')?.addEventListener('click', () => loadFiles($('#fm-path').value, $('#fm-search').value.trim()));
  $('#fm-up').addEventListener('click', () => {
    const p = currentPath.replace(/\/+$/, '');
    const parent = p.includes('/') ? p.slice(0, p.lastIndexOf('/')) || '/' : '/';
    $('#fm-search').value = '';
    loadFiles(parent);
  });
  $('#fm-newfile')?.addEventListener('click', async () => {
    const name = prompt('Nama file baru (mis. .env / index.html):');
    if (!name) return;
    const target = `${currentPath.replace(/\/+$/, '')}/${name}`;
    await api('/api/files/write', { method: 'POST', body: JSON.stringify({ path: target, content: '' }) });
    loadFiles(currentPath);
    openEditor(target);
  });
  $('#fm-mkdir').addEventListener('click', async () => {
    const name = prompt('Nama folder baru:');
    if (!name) return;
    const target = `${currentPath.replace(/\/+$/, '')}/${name}`;
    await api('/api/files/mkdir', { method: 'POST', body: JSON.stringify({ path: target }) });
    loadFiles(currentPath);
  });
  $('#fm-upload').addEventListener('change', async (e) => {
    const file = e.target.files[0];
    if (!file) return;
    const target = `${currentPath.replace(/\/+$/, '')}/${file.name}`;
    toast(`Mengupload ${file.name}...`);
    const res = await api(`/api/files/upload?path=${encodeURIComponent(target)}`, { method: 'PUT', body: file });
    toast(res.ok ? 'Upload berhasil' : 'Upload gagal');
    e.target.value = '';
    loadFiles(currentPath);
  });

  async function openEditor(path) {
    editingPath = path;
    $('#editor-title').textContent = path;
    const res = await api(`/api/files/read?path=${encodeURIComponent(path)}`);
    const data = await res.json();
    if (!res.ok) { toast(data.error || 'Gagal membaca file'); return; }
    $('#editor-text').value = data.content || '';
    $('#editor-modal').classList.remove('hidden');
  }
  $('#editor-close').addEventListener('click', () => $('#editor-modal').classList.add('hidden'));
  $('#editor-save').addEventListener('click', async () => {
    const res = await api('/api/files/write', {
      method: 'POST',
      body: JSON.stringify({ path: editingPath, content: $('#editor-text').value }),
    });
    toast(res.ok ? 'File tersimpan' : 'Gagal menyimpan file');
    if (res.ok) $('#editor-modal').classList.add('hidden');
  });

  // Toolbox
  let crondState = false;
  async function refreshToolbox() {
    try {
      const res = await api('/api/toolbox/status');
      if (!res.ok) return;
      const d = await res.json();
      crondState = !!d.crondRunning;
      $('#tb-tz').textContent = d.timezone || '-';
      $('#tb-crond-btn').textContent = crondState ? 'Stop crond' : 'Start crond';
      $('#tb-startup').value = d.startupScript || '';

      const cronList = $('#tb-cron-list');
      cronList.innerHTML = '';
      (d.cronJobs || []).forEach((j) => {
        const row = document.createElement('div');
        row.className = 'row-between';
        row.style.padding = '6px 8px';
        row.style.borderBottom = '1px solid #243047';
        const info = document.createElement('div');
        info.className = 'mono small';
        info.textContent = `${j.schedule}  ${j.command}`;
        const del = document.createElement('button');
        del.className = 'btn danger small';
        del.textContent = 'Hapus';
        del.onclick = () => toolboxAction({ action: 'delete_cron', raw: j.raw });
        row.append(info, del);
        cronList.append(row);
      });

      const portsBody = $('#tb-ports-body');
      portsBody.innerHTML = '';
      (d.ports || []).slice(0, 30).forEach((p) => {
        const tr = document.createElement('tr');
        [p.proto, `:${p.port}`, p.address, p.process].forEach((val, idx) => {
          const td = document.createElement('td');
          td.className = idx === 1 ? 'mono cl-step' : 'mono small';
          td.textContent = val;
          tr.append(td);
        });
        portsBody.append(tr);
      });

      const procsBody = $('#tb-procs-body');
      procsBody.innerHTML = '';
      (d.processes || []).slice(0, 25).forEach((p) => {
        const tr = document.createElement('tr');
        const tdPid = document.createElement('td'); tdPid.className = 'mono small'; tdPid.textContent = String(p.pid);
        const tdMem = document.createElement('td'); tdMem.className = 'mono small'; tdMem.textContent = p.mem;
        const tdCmd = document.createElement('td'); tdCmd.className = 'mono small'; tdCmd.textContent = p.command;
        const tdAct = document.createElement('td');
        const grp = document.createElement('div'); grp.className = 'act-group';
        const k1 = document.createElement('button'); k1.className = 'btn ghost small'; k1.textContent = 'TERM';
        k1.onclick = () => toolboxAction({ action: 'kill_pid', pid: p.pid, force: false });
        const k2 = document.createElement('button'); k2.className = 'btn danger small'; k2.textContent = 'KILL';
        k2.onclick = () => toolboxAction({ action: 'kill_pid', pid: p.pid, force: true });
        grp.append(k1, k2);
        tdAct.append(grp);
        tr.append(tdPid, tdMem, tdCmd, tdAct);
        procsBody.append(tr);
      });
    } catch (_) {}
  }

  async function toolboxAction(payload) {
    try {
      const res = await api('/api/toolbox/action', { method: 'POST', body: JSON.stringify(payload) });
      const data = await res.json();
      toast(data.message || data.error || (res.ok ? 'Selesai' : 'Gagal'));
      if (['backup', 'clean_cache', 'netdiag', 'set_timezone'].includes(payload.action)) {
        document.querySelector('[data-tab="packages"]')?.click();
      } else {
        setTimeout(refreshToolbox, 400);
      }
    } catch (e) {
      toast(e.message);
    }
  }

  $$('[data-tb]').forEach((b) => b.addEventListener('click', () => toolboxAction({ action: b.dataset.tb })));
  $$('[data-tz]').forEach((b) => b.addEventListener('click', () => toolboxAction({ action: 'set_timezone', timezone: b.dataset.tz })));
  $('#tb-refresh')?.addEventListener('click', refreshToolbox);
  $('#tb-crond-btn')?.addEventListener('click', () => toolboxAction({ action: 'toggle_crond', enable: !crondState }));
  $('#tb-cron-add')?.addEventListener('click', () => {
    toolboxAction({ action: 'add_cron', schedule: $('#tb-cron-sched').value.trim(), command: $('#tb-cron-cmd').value.trim() });
    $('#tb-cron-cmd').value = '';
  });
  $('#tb-startup-save')?.addEventListener('click', () => toolboxAction({ action: 'save_startup', content: $('#tb-startup').value }));

  // Logs
  async function refreshLogs() {
    try {
      const res = await api('/api/logs');
      if (!res.ok) return;
      const data = await res.json();
      const text = (data.logs || []).map((l) => {
        const dt = new Date(l.timestamp).toLocaleTimeString();
        return `[${dt}] [${l.level}] [${l.source}] ${l.message}`;
      }).join('\n');
      const el = $('#logs-output');
      el.textContent = text || '(belum ada log)';
      el.scrollTop = el.scrollHeight;
    } catch (_) {}
  }
  $('#logs-clear').addEventListener('click', async () => {
    await api('/api/logs/clear', { method: 'POST' });
    refreshLogs();
  });

  // Boot check
  api('/api/status').then((r) => { if (r.ok) showApp(); else showLogin(); }).catch(showLogin);
})();
