if (!document.body.dataset.theme) {
  document.body.dataset.theme = localStorage.getItem('appearance') || 'system';
} else {
  localStorage.setItem('appearance', document.body.dataset.theme);
}

const mobileMenuButton = document.querySelector('.menu-toggle');
const sidebar = document.querySelector('.sidebar');
const closeMobileMenu = () => {
  sidebar?.classList.remove('menu-open');
  mobileMenuButton?.setAttribute('aria-expanded', 'false');
  mobileMenuButton?.setAttribute('aria-label', 'Open navigation menu');
};

mobileMenuButton?.addEventListener('click', () => {
  const isOpen = sidebar.classList.toggle('menu-open');
  mobileMenuButton.setAttribute('aria-expanded', String(isOpen));
  mobileMenuButton.setAttribute('aria-label', isOpen ? 'Close navigation menu' : 'Open navigation menu');
  if (isOpen) sidebar.querySelector('nav a')?.focus();
});

sidebar?.querySelectorAll('nav a').forEach((link) => link.addEventListener('click', closeMobileMenu));
document.addEventListener('keydown', (event) => {
  if (event.key === 'Escape' && sidebar?.classList.contains('menu-open')) {
    closeMobileMenu();
    mobileMenuButton?.focus();
  }
});
document.addEventListener('click', (event) => {
  if (sidebar?.classList.contains('menu-open') && !sidebar.contains(event.target)) closeMobileMenu();
});

document.querySelector('#theme-mode')?.addEventListener('change', (event) => {
  const mode = event.target.value.toLowerCase();
  document.body.dataset.theme = mode;
  localStorage.setItem('appearance', mode);
});

document.querySelectorAll('.rep-range-inputs').forEach((fields) => {
  const minReps = fields.querySelector('input[name="minReps"]');
  const maxReps = fields.querySelector('input[name="maxReps"]');
  const validateRange = () => {
    const invalidRange =
      !minReps.disabled &&
      minReps.value !== '' &&
      maxReps.value !== '' &&
      Number(minReps.value) > Number(maxReps.value);
    maxReps.setCustomValidity(invalidRange ? 'Maximum reps must be at least the minimum reps.' : '');
  };

  minReps.addEventListener('input', validateRange);
  maxReps.addEventListener('input', validateRange);
  const form = fields.closest('form');
  form.addEventListener('submit', (event) => {
    validateRange();
    if (!maxReps.disabled && maxReps.validationMessage) {
      event.preventDefault();
      maxReps.reportValidity();
    }
  });
});

const formatClock = (totalSeconds) => {
  const hours = Math.floor(totalSeconds / 3600);
  const minutes = Math.floor((totalSeconds % 3600) / 60);
  const seconds = totalSeconds % 60;
  const pad = (value) => String(value).padStart(2, '0');
  return hours > 0 ? `${pad(hours)}:${pad(minutes)}:${pad(seconds)}` : `${pad(minutes)}:${pad(seconds)}`;
};

const workoutClock = document.querySelector('[data-workout-clock]');
if (workoutClock) {
  const display = workoutClock.querySelector('[data-workout-clock-value]');
  const elapsedAtLoad = Number(workoutClock.dataset.elapsedSeconds);
  const isRunning = workoutClock.dataset.status === 'IN_PROGRESS';
  const loadedAt = Date.now();
  const updateWorkoutClock = () => {
    const elapsed = elapsedAtLoad + (isRunning ? Math.floor((Date.now() - loadedAt) / 1000) : 0);
    display.textContent = formatClock(elapsed);
  };
  updateWorkoutClock();
  if (isRunning) window.setInterval(updateWorkoutClock, 1000);
}

const restTimer = document.querySelector('[data-rest-timer]');
if (restTimer) {
  const workoutId = restTimer.dataset.workoutId;
  const storageKey = `workout-rest-timer:${workoutId}`;
  const url = new URL(window.location.href);
  const remainingMillis = Number(restTimer.dataset.restRemainingMillis);
  if (url.searchParams.has('restStartedAt')) {
    if (remainingMillis > 0) {
      localStorage.setItem(storageKey, JSON.stringify({ expiresAt: Date.now() + remainingMillis }));
    } else {
      localStorage.removeItem(storageKey);
    }
    url.searchParams.delete('restSeconds');
    url.searchParams.delete('restStartedAt');
    window.history.replaceState({}, '', url);
  }

  const countdown = restTimer.querySelector('[data-rest-countdown]');
  const cancelButton = restTimer.querySelector('[data-cancel-rest]');
  const updateRestTimer = () => {
    const timer = JSON.parse(localStorage.getItem(storageKey) || 'null');
    if (!timer) {
      restTimer.hidden = true;
      return;
    }
    const remaining = Math.ceil((timer.expiresAt - Date.now()) / 1000);
    if (remaining <= 0) {
      localStorage.removeItem(storageKey);
      restTimer.hidden = true;
      return;
    }
    restTimer.hidden = false;
    countdown.textContent = formatClock(remaining);
  };
  cancelButton.addEventListener('click', () => {
    localStorage.removeItem(storageKey);
    restTimer.hidden = true;
  });
  updateRestTimer();
  window.setInterval(updateRestTimer, 250);
}

document.querySelectorAll('[data-finish-workout]').forEach((form) => {
  form.addEventListener('submit', () => {
    const workoutId = workoutClock?.dataset.workoutId;
    if (workoutId) localStorage.removeItem(`workout-rest-timer:${workoutId}`);
  });
});

const showExercisePreview = async (id) => {
  const previewDialog = document.querySelector('.exercise-preview');
  const previewContent = previewDialog.querySelector('.exercise-preview-content');
  const request = new AbortController();
  previewDialog.addEventListener('close', () => request.abort(), { once: true });
  previewContent.textContent = 'Loading exercise…';
  previewDialog.showModal();
  try {
    const response = await fetch(`/exercise/${id}/preview`, {
      signal: request.signal,
      redirect: 'error',
    });
    if (!response.ok) throw new Error('Exercise unavailable');
    const details = await response.text();
    if (!request.signal.aborted) previewContent.innerHTML = details;
  } catch {
    if (!request.signal.aborted) previewContent.textContent = 'Could not load exercise details. Close and try again.';
  }
};

const initExercisePicker = (picker) => {
  const search = picker.querySelector('.exercise-picker-search');
  const selected = picker.querySelector('input[type="hidden"]');
  const results = picker.querySelector('.exercise-picker-results');
  const currentExerciseId = search.form?.elements.namedItem('currentExerciseId')?.value;
  const details = picker.querySelector('.exercise-details-link');

  const updateDetails = (button, id, name) => {
    button.hidden = !id;
    button.dataset.previewId = id;
    button.setAttribute('aria-label', `View details for ${name}`);
  };

  let debounce;
  let activeRequest;

  const showMessage = (message) => {
    results.replaceChildren();
    const note = document.createElement('div');
    note.className = 'exercise-picker-message';
    note.textContent = message;
    results.append(note);
  };

  const searchExercises = async (query) => {
    if (results.hidden) return;
    activeRequest = new AbortController();
    try {
      const response = await fetch(`/api/exercises/search?q=${encodeURIComponent(query)}`, {
        headers: { Accept: 'application/json' },
        signal: activeRequest.signal,
      });
      if (!response.ok) throw new Error('Exercise search failed');
      const exercises = (await response.json()).filter((exercise) => String(exercise.id) !== currentExerciseId);
      if (search.value.trim() !== query) return;
      results.replaceChildren();
      if (!exercises.length) {
        showMessage('No matching exercises found.');
        return;
      }
      exercises.forEach((exercise) => {
        const option = document.createElement('button');
        option.type = 'button';
        option.className = 'exercise-picker-option';
        option.dataset.exerciseId = exercise.id;
        option.dataset.suggestion = exercise.suggestion;
        option.textContent = exercise.name;
        const row = document.createElement('div');
        row.className = 'exercise-picker-result';
        const preview = details.cloneNode();
        preview.textContent = 'Details';
        updateDetails(preview, exercise.id, exercise.name);
        row.append(option, preview);
        results.append(row);
      });
    } catch (error) {
      if (error.name !== 'AbortError') showMessage('Search failed. Please try again.');
    }
  };

  const queueSearch = () => {
    clearTimeout(debounce);
    activeRequest?.abort();
    const query = search.value.trim();
    results.hidden = false;
    search.setAttribute('aria-expanded', 'true');
    if (query.length < 2) {
      showMessage('Type at least 2 characters to search.');
      return;
    }
    showMessage('Searching…');
    debounce = setTimeout(() => searchExercises(query), 180);
  };

  search.addEventListener('focus', (event) => {
    if (!results.contains(event.relatedTarget)) queueSearch();
  });
  search.addEventListener('input', () => {
    selected.value = '';
    details.hidden = true;
    search.setCustomValidity('Search for and select an exercise.');
    queueSearch();
  });
  picker.addEventListener('keydown', (event) => {
    if (event.key === 'Escape') {
      event.preventDefault();
      search.focus();
      results.hidden = true;
      search.setAttribute('aria-expanded', 'false');
    } else if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
      event.preventDefault();
      if (results.hidden) return queueSearch();
      const selector = event.target.matches('.exercise-details-link')
        ? '.exercise-details-link'
        : '.exercise-picker-option';
      const options = [...results.querySelectorAll(selector)];
      const down = event.key === 'ArrowDown';
      const index = event.target === search ? (down ? -1 : options.length) : options.indexOf(event.target);
      (options[index + (down ? 1 : -1)] || search).focus();
    }
  });
  picker.addEventListener('click', (event) => {
    const option = event.target.closest('.exercise-picker-option');
    if (!option) return;
    search.value = option.textContent.trim();
    selected.value = option.dataset.exerciseId;
    updateDetails(details, selected.value, search.value);
    picker.dispatchEvent(new CustomEvent('exercise-selected', { bubbles: true, detail: option.dataset.suggestion }));
    search.setCustomValidity('');
    results.hidden = true;
    search.setAttribute('aria-expanded', 'false');
  });
  if (!selected.value) search.setCustomValidity('Search for and select an exercise.');
};

document.querySelectorAll('[data-exercise-picker]').forEach(initExercisePicker);

document.addEventListener('click', (event) => {
  const trigger = event.target.closest('[data-preview-id]');
  if (trigger) return showExercisePreview(trigger.dataset.previewId);
  if (event.target.closest('.exercise-preview')) return;
  document.querySelectorAll('[data-exercise-picker]').forEach((picker) => {
    if (!picker.contains(event.target)) {
      picker.querySelector('.exercise-picker-results').hidden = true;
      picker.querySelector('.exercise-picker-search').setAttribute('aria-expanded', 'false');
    }
  });
});

const pastWorkout = document.querySelector('[data-past-workout]');
if (pastWorkout) {
  const exercises = pastWorkout.querySelector('[data-exercises]');
  const template = pastWorkout.querySelector('[data-new-exercise]').content;
  const renumber = () => {
    pastWorkout.querySelector('[type="submit"]').disabled = !exercises.childElementCount;
    exercises.querySelectorAll('.past-exercise').forEach((exercise, index) => {
      exercise.querySelector('[data-exercise-number]').textContent = `EXERCISE ${index + 1}`;
      exercise.querySelectorAll('input, select').forEach((input) => {
        input.name = input.name.replace(/^exercises\[\d+\]/, `exercises[${index}]`);
      });
      exercise.querySelectorAll('.past-set').forEach((set, number) => {
        set.querySelector('.set-count').textContent = number + 1;
        set.querySelector('[data-remove-set]').setAttribute('aria-label', `Remove set ${number + 1}`);
        set.querySelectorAll('input, select').forEach((input) => {
          input.name = input.name.replace(/sets\[\d+\]/, `sets[${number}]`);
        });
      });
    });
  };

  exercises.addEventListener('change', (event) => {
    const first = event.target;
    if (!first.matches('.past-set:first-child input[name$=".weight"]') || !first.validity.valid) return;
    first
      .closest('.past-sets')
      .querySelectorAll('input[name$=".weight"]')
      .forEach((weight) => {
        if (!weight.disabled && !weight.value) weight.value = first.value;
      });
  });

  pastWorkout.addEventListener('click', (event) => {
    const button = event.target.closest('button');
    if (!button) return;
    const exercise = button.closest('.past-exercise');
    if (button.hasAttribute('data-add-exercise')) {
      const item = template.firstElementChild.cloneNode(true);
      exercises.append(item);
      item.dispatchEvent(new Event('exercise-added', { bubbles: true }));
      initExercisePicker(item.querySelector('[data-exercise-picker]'));
      item.querySelector('input[type="search"]').focus();
    } else if (button.hasAttribute('data-remove-exercise')) {
      exercise.remove();
    } else if (button.hasAttribute('data-add-set')) {
      const sets = exercise.querySelector('.past-sets');
      const set = (sets.lastElementChild || template.querySelector('.past-set')).cloneNode(true);
      const selected = sets.lastElementChild?.querySelector('[data-mode]');
      if (selected) set.querySelector('[data-mode]').value = selected.value;
      sets.append(set);
      set.dispatchEvent(new Event('exercise-added', { bubbles: true }));
      set.querySelector('input:enabled').focus();
    } else if (button.hasAttribute('data-remove-set')) {
      button.closest('.past-set').remove();
    } else return;
    renumber();
  });

  renumber();
}
