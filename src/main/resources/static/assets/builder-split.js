(() => {
  const list = document.querySelector('[data-sessions]');
  if (!list) return;
  const form = list.closest('form');
  const add = form.querySelector('[data-add]');
  const rotate = form.querySelector('[data-rotate]');
  const field = (card, key) => card.querySelector(`[data-field="${key}"]`);
  const cards = () => Array.from(list.children);
  const isCardio = (card) => field(card, 'kind').value === 'cardio';

  function update() {
    const sessions = cards();
    const low = form.elements.minVisits.valueAsNumber;
    const high = form.elements.maxVisits.valueAsNumber;
    const cardio = sessions.filter(isCardio).length;
    const training = sessions.filter((card) => !isCardio(card));
    const combined =
      training.length === 2 &&
      training.every(
        (card, index) =>
          field(card, 'focus').value === ['Push + Legs', 'Pull + Legs'][index] &&
          !field(card, 'required').value &&
          field(card, 'kind').value === 'strength',
      );
    const n = sessions.length;
    form.elements.days.value = n;
    form.querySelector('[data-summary]').textContent = n === 1 ? '1 session' : n + ' sessions';
    form.elements.maxVisits.setCustomValidity(low > high ? 'Raise the maximum or lower the minimum visits.' : '');
    const conflict = cardio > high || (training.length && cardio >= high);
    form.elements.minVisits.setCustomValidity(conflict ? 'Allow a visit for training or remove a cardio session.' : '');
    const advice = [];
    if (low > high) advice.push('The minimum exceeds the maximum. Adjust the weekly visits.');
    else if (conflict) advice.push('Cardio takes every visit. Increase the maximum or remove a cardio session.');
    else {
      if (combined) advice.push('Legs are shared between push and pull to fit two strength sessions.');
      if (training.length && cardio)
        advice.push(`Keep ${cardio} cardio ${cardio === 1 ? 'session' : 'sessions'} each week.`);
      if (training.length && n > low)
        advice.push(
          cardio
            ? 'Rotate the strength sessions across visits, continuing next week.'
            : 'Rotate the sessions in order, continuing next week.',
        );
      else if (n < high) advice.push('Repeat the rotation on extra visits, or add another session.');
      else advice.push('Review each session before generating your routine.');
    }
    form.querySelector('[data-guidance]').textContent = advice.join(' ');
    if (add) add.disabled = n >= 7;
    rotate.hidden = !add || !combined || n >= 7;
    sessions.forEach((card, i) => {
      card.querySelector('.split-number').textContent = i + 1;
      card.querySelector('.split-toggle').textContent = card.open ? 'Close' : 'Edit';
      card.querySelectorAll('[data-field]').forEach((input) => (input.name = input.dataset.field + i));
      const cardioDay = isCardio(card);
      card.querySelector('[data-lower]').hidden = cardioDay;
      const min = field(card, 'minimum');
      min.disabled = cardioDay;
      const max = field(card, 'minutes');
      max.setCustomValidity(
        !cardioDay && min.valueAsNumber > max.valueAsNumber ? 'Enter a maximum at least as long as the minimum.' : '',
      );
      card.querySelector('[data-duration]').textContent = cardioDay ? 'Minutes' : 'Max minutes';
      card.querySelector('[data-movements]').textContent = cardioDay ? 'Cardio activity' : 'Required movements';
      const required = field(card, 'required');
      required.required = cardioDay;
      required.placeholder = cardioDay ? 'e.g. treadmill' : 'Optional';
      required.setCustomValidity(cardioDay && required.value.includes(',') ? 'Enter one cardio activity.' : '');
      const range = !cardioDay && min.value && min.value !== max.value ? min.value + '–' : '';
      const kind = field(card, 'kind').selectedOptions[0].textContent;
      card.querySelector('[data-title]').textContent = field(card, 'focus').value.trim() || kind;
      card.querySelector('[data-description]').textContent = [
        range + (max.value || '?') + ' min',
        required.value.trim(),
      ]
        .filter(Boolean)
        .join(' · ');
      const remove = card.querySelector('[data-remove]');
      if (remove) {
        remove.hidden = n === 1;
        remove.setAttribute('aria-label', 'Remove session ' + (i + 1));
      }
    });
  }

  function append(source, focus) {
    if (list.children.length >= 7) return;
    const card = source.cloneNode(true);
    if (isCardio(card)) {
      field(card, 'kind').value = 'training';
      field(card, 'minimum').value = '';
    }
    field(card, 'focus').value = focus;
    field(card, 'required').value = '';
    card.open = !focus;
    list.append(card);
    update();
    (card.open ? field(card, 'focus') : card.querySelector('summary')).focus();
  }

  list.addEventListener(
    'toggle',
    (event) => {
      if (event.target.matches('.split-card'))
        event.target.querySelector('.split-toggle').textContent = event.target.open ? 'Close' : 'Edit';
    },
    true,
  );
  list.addEventListener(
    'invalid',
    (event) => {
      event.target.closest('details').open = true;
    },
    true,
  );
  form.addEventListener('input', update);
  add?.addEventListener('click', () => append(list.lastElementChild, ''));
  rotate.addEventListener('click', () => {
    const [push, pull] = cards().filter((card) => !isCardio(card));
    field(push, 'focus').value = 'Push';
    field(pull, 'focus').value = 'Pull';
    append(pull, 'Legs');
  });
  list.addEventListener('click', (event) => {
    const remove = event.target.closest('[data-remove]');
    if (!remove || list.children.length <= 1) return;
    remove.closest('details').remove();
    update();
    add.focus();
  });
  update();
})();
