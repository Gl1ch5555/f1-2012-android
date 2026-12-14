
(() => {
  'use strict';

  let STATE = null;
  let TELEMETRY = null;
  let ACTIVE_TAB = 'home';
  let ACTIVE_LOG = 'telemetry';

  const hasBridge = () => typeof window.AndroidBridge !== 'undefined';

  window.act = function(name, arg1, arg2) {
    if (!hasBridge()) return;
    switch (name) {
      case 'play': window.AndroidBridge.play(); break;
      case 'selectRuntime': window.AndroidBridge.selectRuntime(); break;
      case 'useInstalledRuntime': window.AndroidBridge.useInstalledRuntime(); break;
      case 'selectRenderer': window.AndroidBridge.selectRenderer(arg1); break;
      case 'selectFolder': window.AndroidBridge.selectGameFolder(); break;
      case 'selectArchive': window.AndroidBridge.selectLocalArchive(); break;
      case 'probeDriver': window.AndroidBridge.probeDriver(); break;
      case 'toggleStretch': window.AndroidBridge.toggleStretch(); break;
      case 'toggleTelemetryLogging': window.AndroidBridge.toggleTelemetryLogging(); break;
      case 'openSaves': window.AndroidBridge.openSavesMenu(); break;
      case 'exportZip': window.AndroidBridge.exportDiagnostics(2); break;
      case 'exportGithub': window.AndroidBridge.exportDiagnostics(1); break;
      case 'resetOptions': window.AndroidBridge.resetOptions(); break;
      case 'setOption': window.AndroidBridge.setOption(arg1, arg2); break;
      case 'applyProfile': window.AndroidBridge.applyProfile(arg1); break;
    }
  };

  window.switchTab = function(tab) {
    ACTIVE_TAB = tab;
    document.querySelectorAll('.tab-pane').forEach(el => {
      el.classList.toggle('active', el.id === 'tab-' + tab);
    });
    document.querySelectorAll('.nav-btn').forEach(btn => {
      btn.classList.toggle('active', btn.dataset.tab === tab);
    });
    if (tab === 'telemetry') {
      refreshTelemetry(true);
      refreshLog();
    }
  };

  window.selectLog = function(id) {
    ACTIVE_LOG = id;
    document.querySelectorAll('.log-tab[data-log]').forEach(b => {
      b.classList.toggle('active', b.dataset.log === id);
    });
    refreshLog();
  };

  window.refreshLog = function() {
    if (!hasBridge()) return;
    const txt = window.AndroidBridge.readLogTail(ACTIVE_LOG);
    const pre = document.getElementById('logPre');
    pre.textContent = txt || 'Лог пуст.';
    pre.scrollTop = pre.scrollHeight;
  };

  window.refreshTelemetry = function() {
    if (!hasBridge()) return;
    try {
      const raw = window.AndroidBridge.getTelemetryJson();
      if (raw) {
        TELEMETRY = JSON.parse(raw);
        renderTelemetry();
      }
    } catch (e) { console.error(e); }
  };

  window.onNativeState = function(jsonStr) {
    try {
      STATE = typeof jsonStr === 'string' ? JSON.parse(jsonStr) : jsonStr;
      renderState();
    } catch (e) { console.error(e); }
  };

  window.onNativeTelemetry = function(jsonStr) {
    try {
      TELEMETRY = typeof jsonStr === 'string' ? JSON.parse(jsonStr) : jsonStr;
      renderTelemetry();
    } catch (e) { console.error(e); }
  };

  const byId = id => document.getElementById(id);

  function dialog(title, message, submit, handler) {
    byId('modalTitle').textContent = title;
    byId('modalBody').innerHTML = '';
    if (message) {
      const p = document.createElement('p');
      p.textContent = message;
      byId('modalBody').appendChild(p);
    }
    byId('modalFoot').innerHTML = '';
    if (handler) {
      const b = document.createElement('button');
      b.className = 'btn btn-primary';
      b.textContent = submit;
      b.onclick = () => { closeModal(); handler(); };
      byId('modalFoot').appendChild(b);
    }
    const cancel = document.createElement('button');
    cancel.className = 'btn';
    cancel.textContent = 'Закрыть';
    cancel.onclick = closeModal;
    byId('modalFoot').appendChild(cancel);
    byId('modalBack').classList.add('show');
    byId('modalBack').querySelector('.modal-head button').focus();
  }

  // IDs and labels are data, not JS literals. In particular a driver can contain quotes.
  function choice(title, selected, click, remove) {
    const row = document.createElement('div');
    row.style.display = 'flex';
    row.style.padding = 0;
    const b = document.createElement('button');
    b.className = 'modal-choice' + (selected ? ' selected' : '');
    b.textContent = title + (selected ? '  ✓' : '');
    b.onclick = () => { closeModal(); click(); };
    row.appendChild(b);
    if (remove) {
      const del = document.createElement('button');
      del.className = 'btn btn-danger';
      del.setAttribute('aria-label', 'Удалить ' + title);
      del.textContent = '×';
      del.onclick = () => dialog('Удалить драйвер?', title, 'Удалить', remove);
      row.appendChild(del);
    }
    byId('modalBody').appendChild(row);
  }

  window.confirmReset = () => dialog('Сброс графики', 'Вернуть все параметры графики к исходным значениям?', 'Сбросить', () => act('resetOptions'));

  function openOptionModal(opt) {
    dialog(opt.title);
    opt.values.forEach((v, i) => choice(opt.labels[i], opt.value === v, () => act('setOption', opt.key, v)));
  }

  window.closeModal = function() {
    byId('modalBack').classList.remove('show');
    byId('modalBody').innerHTML = '';
  };

  window.handleBack = function() {
    if (byId('modalBack').classList.contains('show')) closeModal();
    else if (ACTIVE_TAB !== 'home') switchTab('home');
    else return false;
    return true;
  };
  document.addEventListener('keydown', e => { if (e.key === 'Escape') handleBack(); });

  function renderControls() {
    const box = byId('touchOptions');
    if (!STATE.touch || !hasBridge() || !window.AndroidBridge.setTouchOption) return;
    const opts = STATE.touch;
    const signature = JSON.stringify(opts);
    if (signature === box.dataset.state) return;
    box.dataset.state = signature;
    box.innerHTML = '';
    for (const [key, label] of [['tilt','Руль наклоном'],['haptics','Вибрация'],['hide_with_gamepad','Скрывать с геймпадом']]) {
      const b = document.createElement('button');
      b.className = 'opt-row';
      b.setAttribute('aria-pressed', String(!!opts[key]));
      b.innerHTML = '<span class="opt-title">' + label + '</span><b class="opt-val">' + (opts[key] ? 'Вкл' : 'Выкл') + '</b>';
      b.onclick = () => AndroidBridge.setTouchOption(key, opts[key] ? 0 : 1);
      box.appendChild(b);
    }
    for (const [key, label, min, max] of [['opacity','Видимость кнопок',15,100],['tilt_sensitivity','Чувствительность наклона',50,250]]) {
      const row = document.createElement('label');
      row.className = 'opt-row touch-range';
      row.innerHTML = '<span>' + label + '</span><b class="opt-val"></b><input type="range">';
      const input = row.querySelector('input');
      input.min = min;
      input.max = max;
      input.value = opts[key];
      input.oninput = () => { row.querySelector('b').textContent = input.value + '%'; };
      input.oninput();
      input.onchange = () => AndroidBridge.setTouchOption(key, Number(input.value));
      box.appendChild(row);
    }
  }

  function esc(s) {
    return String(s == null ? '' : s).replace(/[&<>"]/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]));
  }

  function renderRenderer(busy) {
    const modes = STATE.renderers || [
      {id: 'vulkan', name: 'Vulkan', available: true},
      {id: 'gles-native-experimental', name: 'OpenGL ES • эксперимент', available: false,
       reason: 'Игровой рендер OpenGL ES недоступен.'}
    ];
    const selected = modes.find(m => m.id === STATE.renderer && m.available) || modes[0];
    const box = byId('rendererChoices');
    const signature = JSON.stringify([modes, selected.id, busy, !!STATE.rendererFallback]);
    byId('rendererActive').textContent = selected.name;
    byId('rendererFallback').hidden = !STATE.rendererFallback;
    byId('gfxVulkan').hidden = selected.id !== 'vulkan';
    if (signature === box.dataset.state) return;
    box.dataset.state = signature;
    box.innerHTML = '';
    for (const m of modes) {
      const b = document.createElement('button');
      const active = selected.id === m.id;
      b.className = 'backend-option';
      b.dataset.renderer = m.id;
      b.setAttribute('aria-pressed', String(active));
      b.disabled = busy || !m.available || active && !STATE.rendererFallback;
      const name = document.createElement('b');
      name.textContent = m.name;
      const desc = document.createElement('span');
      desc.textContent = active ? (STATE.rendererFallback ? 'Подтвердить Vulkan' : 'Выбран') : m.available ? 'Выбрать' : m.reason;
      b.append(name, desc);
      b.onclick = () => act('selectRenderer', m.id);
      box.appendChild(b);
    }
  }

  function renderOutputPass(busy) {
    const group = byId('outputPasses');
    const option = (STATE.options || []).find(o => o.key === 'output_pass');
    if (!option) { group.replaceChildren(); return; }
    const selected = option.value;
    const sig = JSON.stringify([selected, busy]);
    if (group.dataset.state === sig) return;
    group.dataset.state = sig;
    group.replaceChildren();
    for (const [value,name,caption] of [
      ['raster','Растр','Гамма Xbox • по умолчанию'],
      ['compute','Compute','Гамма Xbox • сравнение с R2'],
      ['raw','Без LUT','Растр • диагностика цвета']
    ]) {
      const button = document.createElement('button');
      button.type = 'button';
      button.className = 'present-card';
      button.dataset.outputPass = value;
      button.setAttribute('aria-pressed', String(value === selected));
      button.disabled = !!busy;
      const title = document.createElement('b');
      title.textContent = name;
      const label = document.createElement('small');
      label.textContent = caption;
      button.append(title,label);
      button.onclick = () => { if (!button.disabled && value !== selected) act('setOption','output_pass',value); };
      group.appendChild(button);
    }
  }

  function renderState() {
    if (!STATE) return;
    document.getElementById('calVer').textContent = 'v' + STATE.version;
    document.getElementById('sysVerTag').textContent = 'v' + STATE.version;
    const filesReady = !!STATE.hasXex;
    const runtimeReady = !!STATE.runtimeReady;
    const ready = filesReady && runtimeReady;
    const supported = STATE.runtimeSupported !== false;
    const busy = !!STATE.busy || !!STATE.installingArchive;
    const installing = !!STATE.installingArchive;
    byId('stripInfo').textContent = STATE.deviceModel || '—';
    byId('calDot').className = busy || !ready ? 'warn' : '';
    byId('homeReadyTitle').textContent = installing ? 'Установка' : busy ? 'Подождите' : ready ? 'Готово к запуску' : !supported ? 'Требуется ARM64' : runtimeReady ? 'Импорт игры' : 'Установка Paddock';
    byId('rowXex').textContent = filesReady ? 'Найден' : 'Не найден';
    byId('rowFolder').textContent = STATE.gameFolder || 'f1-2012-android';
    byId('rowStatus').textContent = STATE.importStatus || '';
    byId('rowStatus').hidden = installing;
    byId('importNote').hidden = !runtimeReady || filesReady || busy;
    byId('runtimeNote').hidden = runtimeReady || busy;
    if (!supported) byId('runtimeNote').textContent = 'Требуется устройство ARM64 с 64-битным Android и Vulkan.';
    const reuse = !!STATE.installedDonor && !runtimeReady && supported;
    byId('btnInstalled').hidden = !reuse || installing;
    byId('btnInstalled').disabled = busy || !reuse;
    byId('btnRuntime').hidden = installing;
    byId('btnRuntime').classList.toggle('primary', !runtimeReady && !reuse);
    byId('btnRuntime').disabled = busy || !supported;
    byId('btnRuntime').textContent = runtimeReady ? 'Проверить APK снова' : 'Выбрать оригинальный APK';
    byId('btnProbe').disabled = busy || !runtimeReady;
    byId('progressBox').hidden = !installing;
    const pct = Math.max(0, Math.min(100, Number(STATE.progressPercent) || 0));
    byId('progressText').textContent = STATE.progressText || 'Распаковка…';
    byId('progressPct').textContent = pct + '%';
    byId('progressFill').value = pct;
    byId('btnPlay').hidden = !ready || installing;
    byId('btnFolder').classList.toggle('primary', runtimeReady && !filesReady);
    byId('btnFolder').textContent = filesReady ? 'Импорт другой папки' : 'Импорт папки';
    ['btnFolder','btnArchive'].forEach(id => byId(id).hidden = installing);
    ['btnPlay','btnFolder','btnArchive'].forEach(id => byId(id).disabled = busy);
    const profileIndex = ['Battery','Balanced','Performance','Quality'].indexOf(STATE.profileName);
    const profile = ['Экономия','Баланс','FPS','Качество'][profileIndex] || 'Свой';
    byId('homeDriverTag').textContent = STATE.driverName || 'Системный';
    renderOutputPass(!!STATE.busy);
    byId('homeProfile').textContent = 'Профиль: ' + profile;
    byId('gfxProfileTag').textContent = profile;
    byId('gfxStretchVal').textContent = (STATE.stretch ? 'На весь экран' : 'Оригинал 16:9') + ' ›';
    byId('telLogToggleVal').textContent = (STATE.telemetryLogging !== false ? 'ВКЛ' : 'ВЫКЛ') + ' ›';
    renderControls();
    renderRenderer(busy);
    const signature = JSON.stringify([STATE.options, STATE.hasPresetBackup, profile]);
    if (byId('optionsContainer').dataset.state === signature) return;
    byId('optionsContainer').dataset.state = signature;

    // Presets
    const presets = [
      { idx: 0, label: 'БАТАРЕЯ' },
      { idx: 1, label: 'БАЛАНС' },
      { idx: 2, label: 'FPS' },
      { idx: 3, label: 'КАЧЕСТВО' },
      { idx: 4, label: 'ВОССТАНОВИТЬ' }
    ];
    const pGrid = document.getElementById('presetGrid');
    pGrid.innerHTML = '';
    for (const p of presets) {
      if (p.idx === 4 && !STATE.hasPresetBackup) continue;
      const b = document.createElement('button');
      b.type = 'button';
      b.className = 'preset-btn';
      b.textContent = p.label;
      b.classList.toggle('active', profileIndex === p.idx);
      b.onclick = () => act('applyProfile', p.idx);
      pGrid.appendChild(b);
    }

    // Options
    const oc = document.getElementById('optionsContainer');
    oc.innerHTML = '';
    for (const opt of (STATE.options || []).filter(o => o.key !== 'output_pass')) {
      const row = document.createElement('button');
      row.className = 'opt-row';
      row.innerHTML = `
        <div>
          <div class="opt-title">${esc(opt.title)}</div>
          <div class="opt-sub">--${esc(opt.cvar)}=${esc(opt.value || 'auto')}</div>
        </div>
        <div class="opt-val">${esc(opt.label)} ›</div>
      `;
      row.onclick = () => openOptionModal(opt);
      oc.appendChild(row);
    }
  }

  function renderTelemetry() {
    if (!TELEMETRY) return;
    const cpu = TELEMETRY.cpu || {};
    const gpu = TELEMETRY.gpu || {};
    const mem = TELEMETRY.memory || {};

    const cpuPct = cpu.usagePercent >= 0 ? cpu.usagePercent + '%' : '—';
    const bigMhz = cpu.bigAvgMhz > 0 ? cpu.bigAvgMhz + ' MHz' : (cpu.maxClockMhz ? cpu.maxClockMhz + ' MHz' : '—');
    const tempStr = cpu.maxTempC > 0 ? cpu.maxTempC + '°C' : '—';

    document.getElementById('calCpuTxt').textContent = `CPU ${cpuPct} • ${tempStr}`;
    document.getElementById('rowDisk').textContent = mem.storageFreeGb != null ? `${mem.storageFreeGb} / ${mem.storageTotalGb} ГБ` : '—';

    document.getElementById('homeGpuName').textContent = gpu.gpu || 'VULKAN GPU';
    document.getElementById('homeGpuApi').textContent = gpu.vulkan ? ('VULKAN ' + gpu.vulkan) : 'VULKAN';
    // Telemetry Tab
    document.getElementById('telCpuBadge').textContent = `${cpuPct} • ${cpu.coreCount || 0} ЯДЕР`;
    document.getElementById('telSoc').textContent = `${cpu.soc || '—'} (${cpu.abi || 'arm64'})`;
    document.getElementById('telBigMask').textContent = cpu.bigCoreMask ? `[${cpu.bigCoreMask}]` : 'ВСЕ ЯДРА';
    document.getElementById('telCpuTemp').textContent = tempStr;
    document.getElementById('telRam').textContent = `${mem.usedMb || 0} / ${mem.totalMb || 0} МБ (своб. ${mem.availMb || 0} МБ)`;

    const cGrid = document.getElementById('coreGrid');
    cGrid.innerHTML = '';
    for (const c of (cpu.cores || [])) {
      const pct = c.maxMhz > 0 ? Math.min(100, Math.round((c.curMhz * 100) / c.maxMhz)) : 0;
      const box = document.createElement('div');
      box.className = 'core-box ' + (c.cluster === 'BIG' ? 'big' : '');
      box.innerHTML = `
        <div class="core-top">
          <span>CPU${c.id} · ${c.cluster}</span>
          <span>${c.online ? (pct + '%') : 'OFF'}</span>
        </div>
        <div class="core-mhz">${c.online ? (c.curMhz + ' MHz') : 'OFFLINE'}</div>
        <div class="core-bar"><div class="core-bar-fill" style="width:${pct}%"></div></div>
      `;
      cGrid.appendChild(box);
    }

    const compat = gpu.compatible === true;
    const gBadge = document.getElementById('telGpuCompat');
    gBadge.textContent = compat ? 'СОВМЕСТИМ ✓' : (gpu.compatible === false ? 'ОГРАНИЧЕН' : 'НЕТ ТЕСТА');
    gBadge.style.color = compat ? 'var(--ok)' : 'var(--warn)';

    document.getElementById('telGpuName').textContent = gpu.gpu || 'недоступно';
    document.getElementById('telVkApi').textContent = gpu.vulkan || '—';
    document.getElementById('telVkDriver').textContent = gpu.driverName ? `${gpu.selectedDriver} (${gpu.driverName})` : (gpu.selectedDriver || 'Системный');
    const gClk = gpu.clockMhz > 0 ? `${gpu.clockMhz} MHz` : 'n/a';
    const gBusy = gpu.busyPercent >= 0 ? `${gpu.busyPercent}%` : 'n/a';
    document.getElementById('telGpuClock').textContent = (gpu.clockMhz > 0 || gpu.busyPercent >= 0) ? `${gClk} • ${gBusy}` : 'Sysfs закрыт (без root)';
    document.getElementById('telDescSets').textContent = gpu.maxBoundDescriptorSets || '—';

    const bcRow = document.getElementById('bcRow');
    bcRow.innerHTML = '';
    const fmts = gpu.textureFormats || {};
    for (const k of ['BC1', 'BC2', 'BC3', 'BC4', 'BC5']) {
      if (k in fmts) {
        const chip = document.createElement('span');
        chip.className = 'bc-chip ' + (fmts[k] ? 'ok' : 'no');
        chip.textContent = `${k}: ${fmts[k] ? 'HW' : 'CPU'}`;
        bcRow.appendChild(chip);
      }
    }
  }

  // Boot
  if (hasBridge()) {
    try {
      const s = window.AndroidBridge.getStateJson();
      if (s) onNativeState(s);
    } catch (e) { console.error(e); }
    refreshTelemetry();
    refreshLog();
    setInterval(() => {
      if (!document.hidden && (ACTIVE_TAB === 'home' || ACTIVE_TAB === 'telemetry')) refreshTelemetry();
    }, 2500);
  }
})();
