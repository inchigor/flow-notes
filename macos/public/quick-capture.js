const captureForm = document.querySelector("#captureForm");
const captureInput = document.querySelector("#captureInput");
const captureHeader = document.querySelector("#captureHeader");
const dismissCaptureButton = document.querySelector("#dismissCapture");
const captureWordCount = document.querySelector("#captureWordCount");
const saveCaptureButton = document.querySelector("#saveCapture");
const addChecklistButton = document.querySelector("#addChecklist");
const captureTagSuggestions = document.querySelector("#captureTagSuggestions");

let isSaving = false;
let knownTags = [];
const tagState = { token: null, items: [], active: -1 };

function updateCaptureControls() {
  const pruned = globalThis.flowChecklists?.pruneEmpty(captureInput.value) ?? captureInput.value;
  const text = (globalThis.flowChecklists?.wordText(captureInput.value) ?? captureInput.value).trim();
  const count = text ? text.split(/\s+/u).length : 0;
  captureWordCount.textContent = flowLocale.count(count, "word");
  saveCaptureButton.disabled = isSaving || !pruned.trim();
}

function hideCaptureTagSuggestions() {
  captureTagSuggestions.hidden = true;
  captureTagSuggestions.replaceChildren();
  tagState.token = null;
  tagState.items = [];
  tagState.active = -1;
}

function setActiveCaptureTag(index) {
  if (!tagState.items.length) return;
  tagState.active = index < 0 ? tagState.items.length - 1 : index % tagState.items.length;
  [...captureTagSuggestions.children].forEach((item, itemIndex) => {
    item.classList.toggle("active", itemIndex === tagState.active);
    item.setAttribute("aria-selected", String(itemIndex === tagState.active));
  });
}

function applyCaptureTag(index = tagState.active) {
  if (index < 0) return false;
  const tag = tagState.items[index];
  if (!tag || !tagState.token) return false;
  const next = globalThis.flowTags.insert(captureInput.value, tagState.token, tag.label);
  captureInput.value = next.text;
  captureInput.setSelectionRange(next.caret, next.caret);
  updateCaptureControls();
  hideCaptureTagSuggestions();
  captureInput.focus();
  return true;
}

function updateCaptureTagSuggestions() {
  if (!globalThis.flowTags || document.activeElement !== captureInput) {
    hideCaptureTagSuggestions();
    return;
  }

  const result = globalThis.flowTags.suggestions(
    captureInput.value,
    captureInput.selectionStart ?? captureInput.value.length,
    knownTags,
  );
  if (!result.token || !result.items.length) {
    hideCaptureTagSuggestions();
    return;
  }

  tagState.token = result.token;
  tagState.items = result.items;
  tagState.active = -1;
  captureTagSuggestions.replaceChildren();
  result.items.forEach((tag, index) => {
    const button = document.createElement("button");
    button.type = "button";
    button.className = "tag-suggestion";
    button.setAttribute("role", "option");
    button.setAttribute("aria-selected", "false");
    button.textContent = `#${tag.label}`;
    const count = document.createElement("span");
    count.className = "tag-count";
    count.textContent = String(tag.count);
    button.append(count);
    button.addEventListener("mousedown", (event) => event.preventDefault());
    button.addEventListener("click", (event) => {
      event.preventDefault();
      applyCaptureTag(index);
    });
    captureTagSuggestions.append(button);
  });
  captureTagSuggestions.hidden = false;
}

function handleCaptureTagKeydown(event) {
  if (captureTagSuggestions.hidden) return false;
  if (event.key === "ArrowDown") {
    event.preventDefault();
    setActiveCaptureTag(tagState.active + 1);
    return true;
  }
  if (event.key === "ArrowUp") {
    event.preventDefault();
    setActiveCaptureTag(tagState.active - 1);
    return true;
  }
  if (event.key === "Enter" && !event.shiftKey) {
    if (tagState.active < 0) return false;
    event.preventDefault();
    event.stopPropagation();
    return applyCaptureTag();
  }
  if (event.key === "Tab") {
    event.preventDefault();
    event.stopPropagation();
    return applyCaptureTag(tagState.active < 0 ? 0 : tagState.active);
  }
  if (event.key === "Escape") {
    event.preventDefault();
    hideCaptureTagSuggestions();
    return true;
  }
  return false;
}

async function refreshKnownTags() {
  if (!getTauriInvoke() || !globalThis.flowTags) return;
  try {
    knownTags = globalThis.flowTags.collectTags(await invokeTauri("get_notes"));
    updateCaptureTagSuggestions();
  } catch (error) {
    console.error(error);
  }
}

function getTauriInvoke() {
  return window.__TAURI__?.core?.invoke || null;
}

function getTauriListen() {
  return window.__TAURI__?.event?.listen || null;
}

async function invokeTauri(command, args = {}) {
  const invoke = getTauriInvoke();

  if (!invoke) {
    throw new Error("Tauri invoke is not available");
  }

  return invoke(command, args);
}

function applyNoteTextSize(size) {
  const allowed = new Set(["small", "default", "large"]);
  const normalized = allowed.has(size) ? size : "default";
  document.documentElement.dataset.noteTextSize = normalized;
}

async function loadNoteTextSize() {
  if (!getTauriInvoke()) {
    return;
  }

  const settings = await invokeTauri("get_settings");
  applyNoteTextSize(settings.note_text_size || "default");
}

async function setupNoteTextSizeListener() {
  const listen = getTauriListen();

  if (!listen) {
    return;
  }

  await listen("note-text-size-changed", (event) => {
    applyNoteTextSize(event.payload);
  });
}

function focusCaptureInput({ clear = false } = {}) {
  if (clear) {
    captureInput.value = "";
  }

  captureInput.focus();
  updateCaptureControls();
  const cursor = captureInput.value.length;
  captureInput.setSelectionRange(cursor, cursor);
}

async function hideCaptureWindow({ clearDraft = false } = {}) {
  if (clearDraft) {
    captureInput.value = "";
    updateCaptureControls();
  }

  try {
    await invokeTauri("hide_quick_capture");
  } catch (error) {
    console.error(error);
  }
}

async function saveCapture(event) {
  event.preventDefault();

  if (isSaving) {
    return;
  }

  const text = (globalThis.flowChecklists?.pruneEmpty(captureInput.value) ?? captureInput.value).trim();

  if (!text) {
    await hideCaptureWindow({ clearDraft: true });
    return;
  }

  isSaving = true;
  updateCaptureControls();

  try {
    await invokeTauri("create_note", { text });
    hideCaptureTagSuggestions();
    await hideCaptureWindow({ clearDraft: true });
  } catch (error) {
    console.error(error);
  } finally {
    isSaving = false;
    updateCaptureControls();
  }
}

captureForm.addEventListener("submit", saveCapture);
globalThis.flowImages?.composer({
  area: captureForm,
  input: captureInput,
  button: document.querySelector("#chooseImage"),
  enabled: () => !isSaving,
  onBusy: (busy) => {
    isSaving = busy;
    if (busy) document.querySelector("#captureImageStatus").textContent = "";
    updateCaptureControls();
  },
  onSaved: (_note, draft) => hideCaptureWindow({ clearDraft: captureInput.value === draft }),
  onError: () => {
    const status = document.querySelector("#captureImageStatus");
    status.textContent = t("Could not save this image");
  },
});
captureInput.addEventListener("input", () => {
  updateCaptureControls();
  updateCaptureTagSuggestions();
});
addChecklistButton?.addEventListener("click", () => {
  if (!globalThis.flowChecklists) return;
  const next = globalThis.flowChecklists.insertAtCaret(
    captureInput.value,
    captureInput.selectionStart ?? captureInput.value.length,
    captureInput.selectionEnd ?? captureInput.value.length,
  );
  captureInput.value = next.text;
  captureInput.setSelectionRange(next.caret, next.caret);
  updateCaptureControls();
  hideCaptureTagSuggestions();
  captureInput.focus();
  captureInput.setSelectionRange(next.caret, next.caret);
});
captureInput.addEventListener("click", updateCaptureTagSuggestions);

captureHeader.addEventListener("mousedown", (event) => {
  if (event.button !== 0 || event.target.closest("button")) {
    return;
  }

  event.preventDefault();
  invokeTauri("start_quick_capture_drag").catch((error) => {
    console.error(error);
  });
});

dismissCaptureButton.addEventListener("click", () => {
  hideCaptureWindow({ clearDraft: false });
});

captureInput.addEventListener("keydown", (event) => {
  if (handleCaptureTagKeydown(event)) return;

  if (event.key === "Escape") {
    event.preventDefault();
    hideCaptureWindow({ clearDraft: true });
    return;
  }

  if (event.key === "Enter" && !event.shiftKey) {
    const next = globalThis.flowChecklists?.continueOnEnter(
      captureInput.value,
      captureInput.selectionStart ?? captureInput.value.length,
      captureInput.selectionEnd ?? captureInput.value.length,
    );
    if (next) {
      event.preventDefault();
      captureInput.value = next.text;
      captureInput.setSelectionRange(next.caret, next.caret);
      updateCaptureControls();
      hideCaptureTagSuggestions();
      return;
    }
    event.preventDefault();
    captureForm.requestSubmit();
  }
});

document.addEventListener("keydown", (event) => {
  if (event.key === "Escape") {
    event.preventDefault();
    hideCaptureWindow({ clearDraft: true });
  }
});

async function setupFocusListener() {
  const listen = getTauriListen();

  if (!listen) {
    focusCaptureInput();
    return;
  }

  await listen("quick-capture-focus", () => {
    focusCaptureInput({ clear: false });
    refreshKnownTags();
  });

  focusCaptureInput({ clear: false });
  refreshKnownTags();
}

loadNoteTextSize().catch((error) => {
  console.error(error);
});

setupNoteTextSizeListener().catch((error) => {
  console.error(error);
});

setupFocusListener().catch((error) => {
  console.error(error);
  focusCaptureInput({ clear: false });
});

window.addEventListener("flow-language", updateCaptureControls);
