(() => {
  const timed = (type) => type === 'TIMED' || type === 'CARDIO';
  const bodyweight = (type) => ['BODYWEIGHT', 'ADDED', 'ASSISTED', 'BAND'].includes(type);
  const showField = (label, visible) => {
    label.hidden = !visible;
    label.querySelector('input, select').disabled = !visible;
  };

  function durationSeconds(input) {
    if (!/^\d{1,7}(:[0-5]\d){0,2}$/.test(input.trim())) return 0;
    const seconds = input.split(':').reduce((sum, part) => sum * 60 + Number(part), 0);
    return seconds <= 2147483647 ? seconds : 0;
  }

  function updatePace(fields) {
    const output = fields.querySelector('[data-pace]');
    if (!output) return;
    const km = fields.querySelector('[data-distance]').valueAsNumber;
    const seconds = durationSeconds(fields.querySelector('[data-duration]').value);
    output.textContent = km > 0 && seconds > 0 ? formatClock(Math.round(seconds / km)) + ' /km' : '';
  }

  function updateFields(fields, reset = false) {
    const item = fields.closest('.past-exercise');
    const type = item?.querySelector('[data-tracking]').value || fields.dataset.measurements;
    if (item) item.querySelector('[data-add-set]').textContent = type === 'CARDIO' ? '＋ Add activity' : '＋ Add set';
    const mode = fields.querySelector('[data-mode]');
    if (reset && bodyweight(type)) mode.value = type;
    const selected = bodyweight(type) ? mode.value : type;
    fields.querySelectorAll('[data-for]').forEach((label) => {
      showField(label, label.dataset.for.split(' ').includes(selected));
    });
    fields.dataset.currentMode = selected;
    const weight = fields.querySelector('input[name$="weight"]');
    if (weight) weight.min = selected === 'ADDED' ? weight.step : 0;
    updatePace(fields);
    fields.dispatchEvent(new CustomEvent('tracking-mode', { bubbles: true, detail: selected }));
  }

  function updatePlan(plan) {
    const type = plan.querySelector('[data-tracking]').value;
    plan.querySelectorAll('[data-plan]').forEach((label) => {
      const visible = { reps: !timed(type), time: timed(type), sets: type !== 'CARDIO' };
      showField(label, visible[label.dataset.plan]);
    });
    const target = plan.querySelector('[name="target"]');
    if (timed(type) && !target.value) target.value = type === 'TIMED' ? '1:00' : '20:00';
  }

  function updateType(selector) {
    const plan = selector.closest('.plan-fields');
    if (plan) updatePlan(plan);
    const item = selector.closest('.past-exercise');
    if (item) item.querySelectorAll('[data-measurements]').forEach((fields) => updateFields(fields, true));
  }

  document.querySelectorAll('.plan-fields').forEach(updatePlan);
  document.querySelectorAll('[data-measurements]').forEach((fields) => updateFields(fields));
  document.addEventListener('exercise-added', ({ target }) => {
    target.querySelectorAll('[data-measurements]').forEach((fields) => updateFields(fields));
  });
  document.addEventListener('exercise-selected', ({ target, detail }) => {
    const scope = target.closest('.past-exercise, form');
    const selector = scope.querySelector('[data-tracking]');
    if (!selector) return;
    selector.value = detail;
    const suggestion = scope.querySelector('[data-use-suggestion]');
    if (suggestion) suggestion.remove();
    updateType(selector);
  });
  document.querySelectorAll('[data-use-suggestion]').forEach((button) => {
    button.addEventListener('click', () => {
      const selector = button.closest('.plan-fields').querySelector('[data-tracking]');
      selector.value = button.dataset.useSuggestion;
      updateType(selector);
    });
  });
  document.addEventListener('change', ({ target }) => {
    if (target.matches('[data-tracking]')) updateType(target);
    if (target.matches('[data-mode]')) updateFields(target.closest('[data-measurements]'));
  });
  document.addEventListener('input', ({ target }) => {
    if (target.matches('[data-duration], [name="target"]')) {
      target.setCustomValidity(
        target.value && !durationSeconds(target.value) ? 'Enter positive seconds, m:ss or h:mm:ss.' : '',
      );
    }
    if (target.matches('[data-duration], [data-distance]')) updatePace(target.closest('[data-measurements]'));
  });

  document.querySelectorAll('[data-hold-timer]').forEach((timer) => {
    const button = timer.querySelector('button');
    const output = timer.querySelector('output');
    const input = timer.closest('form').querySelector('[data-duration]');
    let interval;
    function stop(message) {
      clearInterval(interval);
      interval = null;
      input.readOnly = false;
      output.textContent = message;
      button.textContent = 'Start countdown';
    }
    button.addEventListener('click', () => {
      if (interval) return stop('');
      if (!input.reportValidity()) return;
      const end = Date.now() + durationSeconds(input.value) * 1000;
      input.readOnly = true;
      button.textContent = 'Cancel countdown';
      function tick() {
        const seconds = Math.ceil((end - Date.now()) / 1000);
        if (seconds <= 0) return stop('Time’s up! Log the set when ready.');
        output.textContent = formatClock(seconds);
      }
      interval = setInterval(tick, 250);
      tick();
    });
  });
})();
