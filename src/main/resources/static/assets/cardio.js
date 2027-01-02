(() => {
  const profiles = {
    treadmill: ['Treadmill', /treadmill/i, 'grade'],
    bike: [
      'Stationary bike',
      /stationary.*(bike|cycling)|cycling.*stationary|recumbent|spin bike/i,
      'resistance',
      'rpm',
      'watts',
    ],
    elliptical: ['Elliptical', /elliptical/i, 'resistance', 'grade'],
    rower: ['Rowing machine', /rowing|rower/i, 'resistance', 'spm', 'watts'],
    stairs: ['Stair climber', /stair|step mill/i, 'level', 'floors'],
    cycling: ['Outdoor cycling', /cycling|bike/i, 'gain', 'rpm', 'watts'],
    run: ['Outdoor run or walk', /run|walk|jog|hiking/i, 'gain'],
    other: ['Other cardio', /.*/],
  };
  const fields = {
    speed: ['Speed (km/h)', 0.01, 500],
    grade: ['Incline (%)', -100, 100],
    resistance: ['Resistance', 0, 10000],
    rpm: ['Cadence (rpm)', 0, 500],
    watts: ['Power (W)', 0, 10000],
    spm: ['Strokes/min', 0, 300],
    level: ['Level', 0, 1000],
    floors: ['Floors', 0, 100000],
    gain: ['Elevation gain (m)', 0, 100000],
    calories: ['Calories (kcal)', 0, 100000],
    avgHr: ['Avg HR (bpm)', 1, 300],
    maxHr: ['Max HR (bpm)', 1, 300],
  };
  const clock = (value) =>
    /^\d{1,7}(:[0-5]\d){0,2}$/.test(value.trim()) ? value.split(':').reduce((sum, n) => sum * 60 + Number(n), 0) : 0;
  function element(parent, tag, text = '', className = '') {
    const child = document.createElement(tag);
    child.textContent = text;
    child.className = className;
    parent.append(child);
    return child;
  }
  function metricInputs(parent, keys, values) {
    const grid = element(parent, 'div', '', 'cardio-grid');
    for (const key of keys) {
      const [label, min, max] = fields[key];
      const input = element(element(grid, 'label', label), 'input');
      Object.assign(input, { type: 'number', inputMode: 'decimal', min, max, step: 0.01, value: values[key] ?? '' });
      input.dataset.metric = key;
      input.addEventListener('input', () => {
        if (input.value) values[key] = input.valueAsNumber;
        else delete values[key];
      });
    }
  }
  const editors = new WeakMap();
  function initialize(root) {
    const hidden = root.querySelector('[data-cardio-json]');
    const scope = root.closest('.past-exercise,form');
    const name = () =>
      scope.querySelector('input[type=search],input[name$=".name"]')?.value || root.dataset.exercise || '';
    const suggest = () => Object.keys(profiles).find((key) => profiles[key][1].test(name()));
    let saved;
    try {
      saved = JSON.parse(hidden.value || 'null');
    } catch {
      saved = null;
    }
    const data = { profile: suggest(), values: {}, groups: [] };
    if (saved && Object.hasOwn(profiles, saved.profile)) {
      data.profile = saved.profile;
      data.values = saved.values || {};
      data.groups = saved.groups || [];
    }
    const container = root.parentElement;
    const duration = container.querySelector('[data-duration]');
    const distance = container.querySelector('[data-distance]');
    root.replaceChildren(hidden);
    const overview = element(root, 'output', '', 'cardio-overview');
    const details = element(root, 'details', '', 'cardio-settings');
    element(details, 'summary', 'Activity details');
    const selector = element(element(details, 'label', 'Activity type'), 'select');
    for (const [key, [title]] of Object.entries(profiles)) selector.add(new Option(title, key));
    const settings = element(details, 'div');
    const totals = element(details, 'div');
    const draw = () => {
      selector.value = data.profile;
      settings.replaceChildren();
      const keys = ['speed', ...profiles[data.profile].slice(2)];
      metricInputs(settings, keys, data.values);
      totals.replaceChildren();
      metricInputs(totals, ['avgHr', 'maxHr', 'calories'], data.values);
      details.querySelector('summary').textContent = profiles[data.profile][0] + ' · optional details';
    };
    function sync() {
      if (root.hidden) return;
      const low = totals.querySelector('[data-metric=avgHr]');
      low.setCustomValidity(
        data.values.avgHr > data.values.maxHr ? 'Average heart rate cannot exceed maximum heart rate.' : '',
      );
      const speed = data.values.speed;
      const km = distance.valueAsNumber;
      const seconds = clock(duration.value);
      duration.required = !(km > 0 && speed > 0);
      const time = seconds || Math.round((km * 3600) / speed);
      const length = km || (time * speed) / 3600;
      const parts = [];
      if (time > 0 && length > 0) {
        if (!seconds) parts.push('Calculated time ' + formatClock(time));
        if (!km)
          parts.push('Est. ' + Number(length.toFixed(3)) + ' km', formatClock(Math.round(time / length)) + ' /km');
        else parts.push(Number(((length * 3600) / time).toFixed(2)) + ' km/h');
        if (data.profile === 'treadmill' && data.values.grade != null)
          parts.push('Est. ' + Math.round(length * 10 * Math.max(0, data.values.grade)) + ' m gain');
      }
      overview.textContent = parts.join(' · ');
      hidden.value = JSON.stringify(data);
    }
    function changeProfile(profile) {
      if (data.profile === profile) return;
      data.profile = profile;
      for (const key of Object.keys(data.values))
        if (!['speed', 'avgHr', 'maxHr', 'calories', ...profiles[profile].slice(2)].includes(key))
          delete data.values[key];
      draw();
      sync();
    }
    selector.addEventListener('change', () => changeProfile(selector.value));
    container.addEventListener('input', sync);
    draw();
    return { sync, select: () => changeProfile(suggest()) };
  }
  function update(container, mode) {
    const root = container.querySelector('[data-cardio]');
    if (!root) return;
    root.hidden = mode !== 'CARDIO';
    root.querySelectorAll('input,select,button').forEach((el) => (el.disabled = root.hidden));
    if (root.hidden) {
      container.querySelector('[data-duration]').required = true;
      return;
    }
    if (!editors.has(root)) editors.set(root, initialize(root));
    editors.get(root).sync();
  }
  document.addEventListener('tracking-mode', (event) => update(event.target, event.detail));
  document.addEventListener('exercise-selected', ({ target }) => {
    target
      .closest('.past-exercise,form')
      ?.querySelectorAll('[data-cardio]')
      .forEach((root) => editors.get(root)?.select());
  });
  document.querySelectorAll('[data-measurements]').forEach((node) => update(node, node.dataset.currentMode));
})();
