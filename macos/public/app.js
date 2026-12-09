const timeline = document.querySelector("#timeline");
const noteForm = document.querySelector("#noteForm");
const noteInput = document.querySelector("#noteInput");
const searchInput = document.querySelector("#searchInput");
const notesCount = document.querySelector("#notesCount");
const navButtons = document.querySelectorAll(".nav-button");
const sidebarToggle = document.querySelector(".sidebar-toggle");
const openSettingsButton = document.querySelector("#openSettings");
const streamTitle = document.querySelector("#streamTitle");
const streamDate = document.querySelector("#streamDate");
const jumpToDateButton = document.querySelector("#jumpToDate");
const dateDialog = document.querySelector("#dateDialog");
const dateJumpInput = document.querySelector("#dateJumpInput");
const favoritesCount = document.querySelector("#favoritesCount");
const photosCount = document.querySelector("#photosCount");
const remindersCount = document.querySelector("#remindersCount");
const tagsCount = document.querySelector("#tagsCount");
const tagFilterPanel = document.querySelector("#tagFilterPanel");
const tagFilterList = document.querySelector("#tagFilterList");
const saveNoteButton = document.querySelector("#saveNote");
const addChecklistButton = document.querySelector("#addChecklist");
const composerWordCount = document.querySelector("#composerWordCount");
const tagSuggestions = document.querySelector("#tagSuggestions");

const selectionActions = document.querySelector("#selectionActions");
const selectAllNotes = document.querySelector("#selectAllNotes");
const deleteSelectedNotes = document.querySelector("#deleteSelectedNotes");
const cancelSelection = document.querySelector("#cancelSelection");
const selectionNotice = document.querySelector("#selectionNotice");
const selectionMessage = document.querySelector("#selectionMessage");
const undoDeleteNotes = document.querySelector("#undoDeleteNotes");
const noteMenu = document.querySelector("#noteMenu");
const selectNote = document.querySelector("#selectNote");
const deleteNotesDialog = document.querySelector("#deleteNotesDialog");
const deleteNotesPrompt = document.querySelector("#deleteNotesPrompt");
const renameTagDialog = document.querySelector("#renameTagDialog");
const renameTagForm = document.querySelector("#renameTagForm");
const renameTagInput = document.querySelector("#renameTagInput");
const renameTagError = document.querySelector("#renameTagError");
const cancelRenameTag = document.querySelector("#cancelRenameTag");

const imageViewer = document.querySelector("#imageViewer");
const feedImages = globalThis.flowImages?.timelineImages(timeline);
const viewImage = globalThis.flowImages?.viewer(imageViewer);
let savingImage = false;

let selectedIds = null;
let selectionAnchor = null;
let menuNoteId = null;
let renamingTag = null;
let undoAvailable = false;
let selectionBusy = false;

let notes = [];
let inlineEditingId = null;
let reminderEditingId = null;
let currentView = "all";
let activeTag = null;
let dateJumpTimer = null;
const draftKey = "flow-notes:draft";

function getDateKey(value) {
  const date = new Date(value);
  return `${date.getFullYear()}-${date.getMonth()}-${date.getDate()}`;
}

function getStartOfDay(value) {
  const date = value ? new Date(value) : new Date();
  return new Date(date.getFullYear(), date.getMonth(), date.getDate());
}

function formatDate(value) {
  return flowLocale.date(value, { day: "numeric", month: "long", year: "numeric" });
}

function formatDayDivider(value) {
  const date = getStartOfDay(value);
  const today = getStartOfDay();
  const diffDays = Math.round((today - date) / 86400000);

  if (diffDays === 0) {
    return t("TODAY");
  }

  if (diffDays === 1) {
    return t("YESTERDAY");
  }

  if (diffDays > 1 && diffDays < 7) {
    return flowLocale.date(date, { weekday: "long" }).toLocaleUpperCase(flowLocale.locale());
  }

  return formatDate(value);
}

function formatTime(value) {
  return flowLocale.date(value, { hour: "2-digit", minute: "2-digit" });
}

function formatReminderTime(value) {
  const date = new Date(value);
  const today = getStartOfDay();
  const tomorrow = new Date(today);
  tomorrow.setDate(tomorrow.getDate() + 1);
  const day = getStartOfDay(value).getTime();
  const label = day === today.getTime() ? t("Today")
    : day === tomorrow.getTime() ? t("Tomorrow")
    : flowLocale.date(date, { day: "numeric", month: "short", year: date.getFullYear() === today.getFullYear() ? undefined : "numeric" });
  return t("Reminder {date}", { date: `${label}, ${formatTime(date)}` });
}

function toDatetimeLocalValue(value) {
  if (!value) {
    return "";
  }

  const date = new Date(value);
  const offset = date.getTimezoneOffset() * 60000;
  return new Date(date.getTime() - offset).toISOString().slice(0, 16);
}

function fromDatetimeLocalValue(value) {
  if (!value) {
    return null;
  }

  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? null : date.toISOString();
}

function autoGrowTextarea(textarea, maxHeight = 180) {
  textarea.style.height = "auto";
  textarea.style.height = `${Math.min(textarea.scrollHeight, maxHeight)}px`;
}

function pruneChecklistText(value) {
  return globalThis.flowChecklists?.pruneEmpty(value) ?? value;
}

function autoGrowInput() {
  autoGrowTextarea(noteInput, 180);
  const pruned = pruneChecklistText(noteInput.value);
  saveNoteButton.disabled = savingImage || !pruned.trim();
  const text = (globalThis.flowChecklists?.wordText(noteInput.value) ?? noteInput.value).trim();
  const count = text ? text.split(/\s+/u).length : 0;
  composerWordCount.textContent = flowLocale.count(count, "word");
}

const tagSuggestionState = {
  token: null,
  items: [],
  active: -1,
};

function hideTagSuggestions() {
  tagSuggestions.hidden = true;
  tagSuggestions.replaceChildren();
  tagSuggestionState.token = null;
  tagSuggestionState.items = [];
  tagSuggestionState.active = -1;
}

function setActiveTagSuggestion(index) {
  if (!tagSuggestionState.items.length) return;
  tagSuggestionState.active = index < 0
    ? tagSuggestionState.items.length - 1
    : index % tagSuggestionState.items.length;
  [...tagSuggestions.children].forEach((item, itemIndex) => {
    item.classList.toggle("active", itemIndex === tagSuggestionState.active);
    item.setAttribute("aria-selected", String(itemIndex === tagSuggestionState.active));
  });
}

function applyTagSuggestion(index = tagSuggestionState.active) {
  if (index < 0) return false;
  const tag = tagSuggestionState.items[index];
  if (!tag || !tagSuggestionState.token) return false;
  const next = globalThis.flowTags.insert(noteInput.value, tagSuggestionState.token, tag.label);
  noteInput.value = next.text;
  noteInput.setSelectionRange(next.caret, next.caret);
  autoGrowInput();
  saveDraft();
  hideTagSuggestions();
  noteInput.focus();
  return true;
}

function updateTagSuggestions() {
  if (!globalThis.flowTags || document.activeElement !== noteInput) {
    hideTagSuggestions();
    return;
  }

  const result = globalThis.flowTags.suggestions(
    noteInput.value,
    noteInput.selectionStart ?? noteInput.value.length,
    globalThis.flowTags.collectTags(notes),
  );

  if (!result.token || !result.items.length) {
    hideTagSuggestions();
    return;
  }

  tagSuggestionState.token = result.token;
  tagSuggestionState.items = result.items;
  tagSuggestionState.active = -1;
  tagSuggestions.replaceChildren();

  result.items.forEach((tag, index) => {
    const button = createButton(`#${tag.label}`, "tag-suggestion", `#${tag.label}`);
    button.setAttribute("role", "option");
    button.setAttribute("aria-selected", "false");
    const count = document.createElement("span");
    count.className = "tag-count";
    count.textContent = String(tag.count);
    button.append(count);
    button.addEventListener("mousedown", (event) => event.preventDefault());
    button.addEventListener("click", (event) => {
      event.preventDefault();
      applyTagSuggestion(index);
    });
    tagSuggestions.append(button);
  });

  tagSuggestions.hidden = false;
}

function handleTagSuggestionKeydown(event) {
  if (tagSuggestions.hidden) return false;
  if (event.key === "ArrowDown") {
    event.preventDefault();
    setActiveTagSuggestion(tagSuggestionState.active + 1);
    return true;
  }
  if (event.key === "ArrowUp") {
    event.preventDefault();
    setActiveTagSuggestion(tagSuggestionState.active - 1);
    return true;
  }
  if (event.key === "Enter" && !event.shiftKey && !event.metaKey && !event.ctrlKey) {
    if (tagSuggestionState.active < 0) return false;
    event.preventDefault();
    event.stopPropagation();
    return applyTagSuggestion();
  }
  if (event.key === "Tab") {
    event.preventDefault();
    event.stopPropagation();
    return applyTagSuggestion(tagSuggestionState.active < 0 ? 0 : tagSuggestionState.active);
  }
  if (event.key === "Escape") {
    event.preventDefault();
    hideTagSuggestions();
    return true;
  }
  return false;
}

function getDraft() {
  return localStorage.getItem(draftKey) || "";
}

function saveDraft() {
  localStorage.setItem(draftKey, noteInput.value);
}

function clearDraft() {
  localStorage.removeItem(draftKey);
}

function noteTagKeys(note) {
  return new Set((globalThis.flowTags?.findTags(note.text) || []).map((tag) => tag.key));
}

function getVisibleNotes() {
  const query = searchInput.value.trim().toLowerCase();

  return notes.filter((note) => {
    const matchesSearch = !query || note.text.toLowerCase().includes(query);
    if (!matchesSearch) return false;
    if (currentView === "favorites") return note.favorite;
    if (currentView === "photos") return Boolean(note.image);
    if (currentView === "reminders") return Boolean(note.remind_at);
    if (currentView === "tags") {
      const keys = noteTagKeys(note);
      return keys.size > 0 && (!activeTag || keys.has(activeTag));
    }
    return true;
  });
}

function setActiveView(view) {
  currentView = view;
  navButtons.forEach((item) => {
    const active = item.dataset.view === view;
    item.classList.toggle("active", active);
    if (active) item.setAttribute("aria-current", "page");
    else item.removeAttribute("aria-current");
  });
}

function filterByTag(tag) {
  if (!tag) return;
  clearSelection();
  hideTagSuggestions();
  activeTag = tag.key;
  searchInput.value = "";
  setActiveView("tags");
  renderNotes({ scrollMode: "if-bottom" });
}

function renderTagFilterPanel() {
  if (!tagFilterPanel || !tagFilterList) return;
  const tags = globalThis.flowTags?.collectTags(notes) || [];
  tagFilterPanel.hidden = currentView !== "tags";
  if (currentView !== "tags") return;

  tagFilterList.replaceChildren();
  if (!tags.length) {
    const empty = document.createElement("p");
    empty.className = "tag-filter-empty";
    empty.textContent = t("No tags yet.");
    tagFilterList.append(empty);
    return;
  }

  tags.forEach((tag) => {
    const row = document.createElement("div");
    row.className = "tag-filter-row";

    const button = createButton("", "tag-filter-button", `#${tag.label}`);
    button.setAttribute("aria-pressed", String(tag.key === activeTag));
    button.classList.toggle("active", tag.key === activeTag);
    button.append(document.createTextNode(`#${tag.label}`));
    const count = document.createElement("span");
    count.className = "tag-filter-count";
    count.textContent = String(tag.count);
    button.append(count);
    button.addEventListener("click", () => {
      activeTag = activeTag === tag.key ? null : tag.key;
      clearSelection();
      renderNotes({ scrollMode: "if-bottom" });
    });

    const rename = createButton("", "tag-rename-button", t("Rename tag"));
    rename.setAttribute("aria-label", t("Rename tag"));
    rename.append(createIcon("pencil"));
    rename.addEventListener("click", () => openRenameTagDialog(tag));

    row.append(button, rename);
    tagFilterList.append(row);
  });
}

function openRenameTagDialog(tag) {
  renamingTag = tag;
  renameTagInput.value = tag.label;
  renameTagError.hidden = true;
  renameTagError.textContent = "";
  renameTagDialog.showModal();
  requestAnimationFrame(() => {
    renameTagInput.focus();
    renameTagInput.select();
  });
}

async function renameTagEverywhere(tag, label) {
  const edits = notes
    .map((note) => ({ note, text: globalThis.flowTags.rename(note.text || "", tag.key, label) }))
    .filter(({ text }) => text !== null);

  let failed = 0;
  const updated = [];
  for (const { note, text } of edits) {
    try {
      updated.push(await updateNote(note.id, { text }));
    } catch (error) {
      console.error(error);
      failed += 1;
    }
  }

  const byId = new Map(updated.map((note) => [note.id, note]));
  notes = notes.map((note) => byId.get(note.id) || note);
  if (activeTag === tag.key && failed < edits.length) activeTag = globalThis.flowTags.normalize(label);
  renderNotes({ scrollMode: "preserve" });
  renderTagFilterPanel();
  showSelectionNotice(
    () => failed ? t("Could not rename the tag in some notes.") : t("Tag renamed."),
    { undo: false },
  );
}

function localDateValue(date = new Date()) {
  const offset = date.getTimezoneOffset() * 60000;
  return new Date(date.getTime() - offset).toISOString().slice(0, 10);
}

function findJumpTarget(visibleNotes, value) {
  const selected = new Date(`${value}T00:00:00`);
  if (Number.isNaN(selected.getTime())) return null;
  return visibleNotes.find((note) => getStartOfDay(note.created_at) >= selected)
    || visibleNotes[visibleNotes.length - 1]
    || null;
}

function jumpToDate(value) {
  const target = findJumpTarget(getVisibleNotes(), value);
  if (!target) {
    showSelectionNotice(() => t("No notes on this date."));
    return;
  }

  const element = [...timeline.children].find((row) => row.dataset?.noteId === target.id);
  if (!element) return;
  clearSelection();
  element.scrollIntoView({ behavior: "smooth", block: "center" });
  element.classList.add("note-jump-target");
  clearTimeout(dateJumpTimer);
  dateJumpTimer = setTimeout(() => element.classList.remove("note-jump-target"), 1900);
}

function openDateDialog() {
  dateJumpInput.value = localDateValue();
  dateDialog.returnValue = "";
  dateDialog.showModal();
  requestAnimationFrame(() => dateJumpInput.focus());
}

function setComposerDraft({ restoreDraft = true } = {}) {
  noteInput.value = restoreDraft ? getDraft() : "";
  autoGrowInput();
}

function focusComposer() {
  noteInput.focus();
  noteInput.setSelectionRange(noteInput.value.length, noteInput.value.length);
}

function createButton(label, className, title) {
  const button = document.createElement("button");
  button.type = "button";
  button.className = className;
  button.textContent = label;
  button.title = title;
  return button;
}

function createIcon(name) {
  const icon = document.createElementNS("http://www.w3.org/2000/svg", "svg");
  icon.setAttribute("class", "ui-icon");
  icon.setAttribute("viewBox", "0 0 24 24");
  icon.setAttribute("aria-hidden", "true");
  icon.setAttribute("focusable", "false");

  const symbol = document.createElementNS("http://www.w3.org/2000/svg", "use");
  symbol.setAttribute("href", `/icons.svg#${name}`);
  icon.append(symbol);
  return icon;
}

async function copyText(text) {
  const field = document.createElement("textarea");
  field.value = text;
  field.setAttribute("readonly", "");
  field.style.position = "fixed";
  field.style.opacity = "0";
  document.body.append(field);
  field.select();
  let copied = false;
  try {
    copied = document.execCommand("copy");
  } catch (error) {
    console.error(error);
  }
  field.remove();
  if (copied) return true;

  const clipboard = globalThis.navigator?.clipboard;
  if (!clipboard?.writeText) return false;
  try {
    await clipboard.writeText(text);
    return true;
  } catch (error) {
    console.error(error);
    return false;
  }
}

function isTimelineAtBottom(threshold = 80) {
  return timeline.scrollHeight - timeline.clientHeight - timeline.scrollTop <= threshold;
}

function scrollTimelineToBottom({ smooth = false } = {}) {
  timeline.scrollTo({
    top: timeline.scrollHeight,
    behavior: smooth ? "smooth" : "auto",
  });
}

function closeNoteMenu() {
  noteMenu.hidden = true;
  menuNoteId = null;
}

function selectTimelineNote(id, { range = false, toggle = false } = {}) {
  const visible = getVisibleNotes().map((note) => note.id);
  const previousAnchor = visible.indexOf(selectionAnchor);
  const target = visible.indexOf(id);
  if (selectionBusy || target === -1) return;

  inlineEditingId = null;
  reminderEditingId = null;
  selectedIds ??= new Set();
  if (range && previousAnchor !== -1) {
    if (!toggle) selectedIds.clear();
    for (const id of visible.slice(Math.min(previousAnchor, target), Math.max(previousAnchor, target) + 1)) {
      selectedIds.add(id);
    }
  } else {
    if (toggle && selectedIds.has(id)) selectedIds.delete(id);
    else selectedIds.add(id);
    selectionAnchor = id;
  }
  closeNoteMenu();
  renderNotes();
}

function clearSelection() {
  selectedIds = null;
  selectionAnchor = null;
  closeNoteMenu();
}

let selectionNoticeText;
function showSelectionNotice(message, { undo = undoAvailable } = {}) {
  selectionNoticeText = message;
  selectionNotice.hidden = false;
  selectionMessage.textContent = message();
  undoDeleteNotes.hidden = !undo;
}

async function deleteSelection() {
  if (selectionBusy || !selectedIds?.size) return;
  selectionBusy = true;
  const ids = [...selectedIds];
  deleteSelectedNotes.disabled = true;
  try {
    const deleted = await invokeTauri("delete_notes", { ids });
    const removed = new Set(deleted);
    notes = notes.filter((note) => !removed.has(note.id));
    clearSelection();
    if (deleted.length) {
      undoAvailable = true;
      showSelectionNotice(() => t("Deleted {count}.", { count: flowLocale.locale() === "ru-RU" ? deleted.length : flowLocale.count(deleted.length, "note") }));
    }
  } catch (error) {
    showSelectionNotice(() => t("Could not delete the selected notes."));
    console.error(error);
  } finally {
    selectionBusy = false;
    renderNotes();
  }
}

async function undoSelectionDeletion() {
  if (selectionBusy || !undoAvailable) return;
  selectionBusy = true;
  undoDeleteNotes.disabled = true;
  deleteSelectedNotes.disabled = true;
  try {
    await invokeTauri("undo_delete_notes");
    undoAvailable = false;
    notes = await getNotes();
    showSelectionNotice(() => t("Notes restored."));
  } catch (error) {
    showSelectionNotice(() => undoAvailable ? t("Could not undo deletion.") : t("Notes restored. Refresh the app to see them."));
    console.error(error);
  } finally {
    selectionBusy = false;
    undoDeleteNotes.disabled = false;
    renderNotes();
  }
}

function wireNoteSelection(item, note) {
  let preserveTextMenu = false;
  item.addEventListener("pointerdown", (event) => {
    if (event.button === 2 || (event.button === 0 && event.ctrlKey)) {
      preserveTextMenu = window.getSelection()?.isCollapsed === false;
    }
  });
  item.addEventListener("mousedown", (event) => {
    if (event.button === 0 && event.shiftKey && !event.target.closest("textarea, input")) {
      event.preventDefault();
    }
  });
  item.addEventListener("click", (event) => {
    if ((!selectedIds && !event.metaKey && !event.shiftKey) ||
        event.target.closest("button, textarea, input") ||
        (!event.metaKey && !event.shiftKey && window.getSelection()?.isCollapsed === false)) return;
    event.preventDefault();
    event.stopPropagation();
    selectTimelineNote(note.id, { range: event.shiftKey, toggle: event.metaKey || !event.shiftKey });
  }, true);
  item.addEventListener("contextmenu", (event) => {
    if (event.target.closest("textarea, input") || preserveTextMenu) return;
    event.preventDefault();
    window.getSelection()?.removeAllRanges?.();
    menuNoteId = note.id;
    noteMenu.hidden = false;
    noteMenu.style.left = `${Math.max(4, Math.min(event.clientX, window.innerWidth - noteMenu.offsetWidth - 4))}px`;
    noteMenu.style.top = `${Math.max(4, Math.min(event.clientY, window.innerHeight - noteMenu.offsetHeight - 4))}px`;
    selectNote.focus();
  });
  item.addEventListener("keydown", (event) => {
    if (event.target !== item || ![" ", "Enter"].includes(event.key)) return;
    event.preventDefault();
    selectTimelineNote(note.id, { range: event.shiftKey, toggle: !event.shiftKey });
    [...timeline.children].find((row) => row.dataset?.noteId === note.id)?.focus();
  });
}

function renderNotes({ scrollMode = "preserve", smooth = false } = {}) {
  const allTags = globalThis.flowTags?.collectTags(notes) || [];
  if (currentView === "tags" && activeTag && !allTags.some((tag) => tag.key === activeTag)) {
    activeTag = null;
  }
  const visibleNotes = getVisibleNotes();
  const distanceFromBottom = Math.max(0, timeline.scrollHeight - timeline.clientHeight - timeline.scrollTop);
  const wasAtBottom = isTimelineAtBottom();

  const visibleIds = new Set(visibleNotes.map((note) => note.id));
  if (selectedIds) {
    selectedIds = new Set([...selectedIds].filter((id) => visibleIds.has(id)));
  }
  closeNoteMenu();
  feedImages?.reset();
  timeline.replaceChildren();
  timeline.classList.toggle("selecting", selectedIds !== null);
  selectionActions.hidden = selectedIds === null;
  selectAllNotes.disabled = selectionBusy || !visibleNotes.length;
  deleteSelectedNotes.disabled = selectionBusy || !selectedIds?.size;
  cancelSelection.disabled = selectionBusy;
  notesCount.textContent = selectedIds ? t("{count} selected", { count: selectedIds.size }) :
    flowLocale.count(visibleNotes.length, "note");
  favoritesCount.textContent = notes.filter((note) => note.favorite).length;
  if (photosCount) photosCount.textContent = notes.filter((note) => note.image).length;
  if (remindersCount) remindersCount.textContent = notes.filter((note) => note.remind_at).length;
  if (tagsCount) tagsCount.textContent = allTags.length;
  renderTagFilterPanel();
  const selectedTag = activeTag ? allTags.find((tag) => tag.key === activeTag) : null;
  streamTitle.textContent = searchInput.value.trim()
    ? t("Search results")
    : selectedTag ? `#${selectedTag.label}`
    : currentView === "favorites" ? t("Favorites")
    : currentView === "photos" ? t("Photos")
    : currentView === "reminders" ? t("Reminders")
    : currentView === "tags" ? t("Tags")
    : t("All Notes");
  const today = new Date();
  streamDate.dateTime = today.toISOString();
  streamDate.textContent = new Intl.DateTimeFormat(flowLocale.locale(), {
    weekday: "short", day: "numeric", month: "long",
  }).format(today);

  if (visibleNotes.length === 0) {
    const empty = document.createElement("div");
    empty.className = "empty-state";

    if (notes.length === 0) {
      const mark = document.createElement("img");
      mark.className = "empty-mark";
      mark.src = "/flow-notes.png";
      mark.alt = "";
      mark.width = 48;
      mark.height = 48;

      const title = document.createElement("p");
      title.className = "empty-title";
      title.textContent = t("A fresh page.");

      const subtitle = document.createElement("p");
      subtitle.className = "empty-subtitle";
      subtitle.textContent = t("Room for whatever is on your mind.");

      empty.append(mark, title, subtitle);
    } else {
      const query = searchInput.value.trim();
      let titleKey = "No notes found.";
      let icon = "search";
      if (!query) {
        if (currentView === "favorites") {
          titleKey = "No favorites yet.";
          icon = "star";
        } else if (currentView === "photos") {
          titleKey = "No photo notes yet.";
          icon = "photo";
        } else if (currentView === "reminders") {
          titleKey = "No reminders yet.";
          icon = "bell";
        } else if (currentView === "tags" && activeTag) {
          titleKey = "No notes with this tag.";
          icon = "tag";
        } else if (currentView === "tags") {
          titleKey = "No tagged notes yet.";
          icon = "tag";
        }
      }
      const title = document.createElement("p");
      title.className = "empty-title";
      title.textContent = t(titleKey);
      empty.append(createIcon(icon), title);
    }

    timeline.append(empty);
    return;
  }

  let currentDate = "";

  visibleNotes.forEach((note) => {
    const dateKey = getDateKey(note.created_at);

    if (dateKey !== currentDate) {
      currentDate = dateKey;
      const divider = document.createElement("div");
      divider.className = "date-divider";
      divider.textContent = formatDayDivider(note.created_at);
      timeline.append(divider);
    }

    const item = document.createElement("article");
    item.className = "note";
    item.dataset.noteId = note.id;
    if (selectedIds) {
      item.tabIndex = 0;
      item.setAttribute("role", "checkbox");
      item.setAttribute("aria-checked", String(selectedIds.has(note.id)));
      item.classList.toggle("selected", selectedIds.has(note.id));
    }
    wireNoteSelection(item, note);

    const time = document.createElement("time");
    time.className = "note-time";
    time.dateTime = note.created_at;
    time.textContent = formatTime(note.created_at);

    const body = createNoteBody(note);
    const actions = document.createElement("div");
    actions.className = "note-actions";

    const reminder = createButton("", "icon-button reminder", "Reminder");
    reminder.setAttribute("aria-label", t("Reminder"));
    reminder.append(createIcon("bell"));
    reminder.classList.toggle("active", Boolean(note.remind_at));
    reminder.setAttribute("aria-expanded", String(reminderEditingId === note.id));
    reminder.addEventListener("click", (event) => {
      event.preventDefault();
      event.stopPropagation();
      toggleReminderPicker(note);
    });

    const favoriteTitle = note.favorite ? t("Remove from favorites") : t("Add to favorites");
    const favorite = createButton("", "icon-button favorite", favoriteTitle);
    favorite.setAttribute("aria-label", favoriteTitle);
    favorite.append(createIcon("star"));
    favorite.setAttribute("aria-pressed", String(note.favorite));
    favorite.classList.toggle("active", note.favorite);
    favorite.addEventListener("click", (event) => {
      event.preventDefault();
      event.stopPropagation();
      toggleFavorite(note);
    });

    const copy = createButton("", "icon-button", "Copy");
    copy.setAttribute("aria-label", t("Copy"));
    copy.append(createIcon("copy"));
    copy.addEventListener("click", async (event) => {
      event.preventDefault();
      event.stopPropagation();
      if (await copyText(note.text)) showSelectionNotice(() => t("Copied."), { undo: false });
    });

    const edit = createButton("", "icon-button", "Edit");
    edit.setAttribute("aria-label", t("Edit"));
    edit.append(createIcon("pencil"));
    edit.addEventListener("click", (event) => {
      event.preventDefault();
      event.stopPropagation();
      startInlineEdit(note);
    });

    const remove = createButton("", "icon-button danger", "Delete");
    remove.setAttribute("aria-label", t("Delete"));
    remove.append(createIcon("x"));
    remove.addEventListener("click", (event) => {
      event.preventDefault();
      event.stopPropagation();
      removeNote(note);
    });

    actions.append(reminder, favorite);
    if (note.text) actions.append(copy);
    actions.append(edit, remove);
    item.append(time, body, actions);
    timeline.append(item);
  });

  requestAnimationFrame(() => {
    if (scrollMode === "always") {
      scrollTimelineToBottom({ smooth });
      return;
    }

    if (scrollMode === "if-bottom" && wasAtBottom) {
      scrollTimelineToBottom({ smooth });
      return;
    }

    if (scrollMode === "preserve") {
      timeline.scrollTop = Math.max(0, timeline.scrollHeight - timeline.clientHeight - distanceFromBottom);
    }
  });
}

function createNoteBody(note) {
  const body = document.createElement("div");
  body.className = "note-body";
  if (note.image && feedImages) {
    const thumbnail = createButton("", "image-thumbnail", t("Open image"));
    thumbnail.setAttribute("aria-label", t("Open image"));
    thumbnail.append(createIcon("photo"));
    const image = document.createElement("img");
    image.alt = "";
    image.hidden = true;
    thumbnail.append(image);
    thumbnail.addEventListener("click", () => {
      if (selectedIds) selectTimelineNote(note.id, { toggle: true });
      else viewImage(note.image);
    });
    feedImages.add(note.image, thumbnail, image);
    body.append(thumbnail);
  }
  if (note.text || inlineEditingId === note.id) body.append(createNoteText(note));

  if (note.remind_at) {
    const reminder = document.createElement("p");
    reminder.className = "note-reminder";
    reminder.textContent = formatReminderTime(note.remind_at);
    body.append(reminder);
  }

  if (reminderEditingId === note.id) {
    body.append(createReminderPicker(note));
  }

  return body;
}

function findNoteLinks(value) {
  const addresses = /https?:\/\/[^\s<>"“”«»\p{Cc}]+/giu;
  const brackets = { ")": "(", "]": "[", "}": "{" };
  const links = [];

  for (const match of value.matchAll(addresses)) {
    if (match.index > 0 && /[\p{L}\p{N}_+.-]/u.test(value[match.index - 1])) continue;
    let address = match[0].replace(/[.,;:!?…']+$/u, "");
    while (brackets[address.slice(-1)]) {
      const closing = address.slice(-1);
      const opening = brackets[closing];
      const balance = [...address].reduce((count, char) =>
        count + (char === opening ? 1 : char === closing ? -1 : 0), 0);
      if (balance >= 0) break;
      address = address.slice(0, -1).replace(/[.,;:!?…']+$/u, "");
    }

    let url;
    try {
      url = new URL(address);
    } catch {
      continue;
    }
    if (!["http:", "https:"].includes(url.protocol) || !url.hostname) continue;

    links.push({
      start: match.index,
      end: match.index + address.length,
      text: address,
      url: url.href,
    });
  }

  return links;
}

function appendNoteLink(element, link) {
  // Keep navigation out of the WebView, including its native link menu.
  const node = document.createElement("span");
  node.className = "note-link";
  node.setAttribute("role", "link");
  node.tabIndex = selectedIds ? -1 : 0;
  node.textContent = link.text;
  const open = () => invokeTauri("open_note_url", { url: link.url }).catch(console.error);
  node.addEventListener("click", () => {
    if (selectedIds) return;
    if (window.getSelection()?.isCollapsed !== false) open();
  });
  node.addEventListener("keydown", (event) => {
    if (event.key === "Enter" && !selectedIds && !event.metaKey && !event.shiftKey) {
      event.preventDefault();
      open();
    }
  });
  node.addEventListener("dblclick", (event) => event.stopPropagation());
  element.append(node);
}

function appendNoteTag(element, tag, onTag) {
  const node = document.createElement("span");
  node.className = "note-tag";
  node.setAttribute("role", "link");
  node.tabIndex = selectedIds ? -1 : 0;
  node.textContent = `#${tag.label}`;
  node.addEventListener("click", (event) => {
    if (selectedIds) return;
    event.preventDefault();
    event.stopPropagation();
    onTag?.(tag);
  });
  node.addEventListener("keydown", (event) => {
    if (event.key === "Enter" && !selectedIds) {
      event.preventDefault();
      event.stopPropagation();
      onTag?.(tag);
    }
  });
  node.addEventListener("dblclick", (event) => event.stopPropagation());
  element.append(node);
}

function appendNoteText(element, value, { onTag = null } = {}) {
  const links = findNoteLinks(value);
  const tags = globalThis.flowTags?.findTags(value) || [];
  const ranges = [
    ...links.map((link) => ({ ...link, type: "link" })),
    ...tags.map((tag) => ({ ...tag, type: "tag" })),
  ].sort((left, right) => left.start - right.start);
  let offset = 0;

  for (const range of ranges) {
    if (range.start < offset) continue;
    if (range.start > offset) element.append(document.createTextNode(value.slice(offset, range.start)));
    if (range.type === "link") appendNoteLink(element, range);
    else appendNoteTag(element, range, onTag);
    offset = range.end;
  }

  element.append(document.createTextNode(value.slice(offset)));
}
async function toggleChecklist(note, item) {
  if (selectedIds || !globalThis.flowChecklists) return;
  const next = globalThis.flowChecklists.toggle(note.text, item);
  if (!next || next === note.text) return;
  try {
    const updated = await updateNote(note.id, { text: next });
    notes = notes.map((candidate) => candidate.id === updated.id ? updated : candidate);
  } catch (error) {
    console.error(error);
  }
  renderNotes({ scrollMode: "preserve" });
}

function createNoteText(note) {
  if (inlineEditingId !== note.id) {
    const items = globalThis.flowChecklists?.findItems(note.text) || [];
    if (!items.length) {
      const text = document.createElement("p");
      text.className = "note-text";
      appendNoteText(text, note.text, { onTag: filterByTag });
      text.addEventListener("dblclick", () => { if (!selectedIds) startInlineEdit(note); });
      return text;
    }

    const container = document.createElement("div");
    container.className = "note-text note-checklist-text";
    const plainLines = [];
    const flushPlain = () => {
      if (!plainLines.length) return;
      const plain = document.createElement("div");
      plain.className = "note-text-line";
      appendNoteText(plain, plainLines.join("\n"), { onTag: filterByTag });
      container.append(plain);
      plainLines.length = 0;
    };

    for (const line of globalThis.flowChecklists.lines(note.text)) {
      if (!line.item) {
        plainLines.push(line.text);
        continue;
      }
      flushPlain();
      const checkItem = globalThis.flowChecklists.findItems(
        note.text.slice(line.start, line.contentEnd),
      )[0];
      const row = document.createElement("label");
      row.className = `checklist-item${line.item.checked ? " done" : ""}`;
      const input = document.createElement("input");
      input.type = "checkbox";
      input.className = "checklist-toggle";
      input.checked = line.item.checked;
      input.disabled = Boolean(selectedIds);
      input.addEventListener("change", () => {
        if (checkItem) toggleChecklist(note, {
          ...checkItem,
          markerStart: note.text.slice(0, line.start).length + checkItem.markerStart,
        });
      });
      const content = document.createElement("span");
      content.className = `checklist-content${line.item.checked ? " done" : ""}`;
      appendNoteText(
        content,
        note.text.slice(line.start + line.item.contentStart, line.contentEnd),
        { onTag: filterByTag },
      );
      row.append(input, content);
      row.addEventListener("dblclick", (event) => event.stopPropagation());
      container.append(row);
    }
    flushPlain();

    const progress = globalThis.flowChecklists.progress(note.text);
    if (progress) {
      const progressElement = document.createElement("div");
      progressElement.className = "note-checklist-progress";
      progressElement.textContent = t("{done} of {total} done", progress);
      container.append(progressElement);
    }
    container.addEventListener("dblclick", () => { if (!selectedIds) startInlineEdit(note); });
    return container;
  }

  const editor = document.createElement("textarea");
  editor.className = "inline-editor";
  editor.setAttribute("aria-label", t("Edit note"));
  editor.value = note.text;
  editor.rows = 1;
  const wrapper = document.createElement("div");
  wrapper.className = "inline-editor-wrap";
  const suggestions = document.createElement("div");
  suggestions.className = "tag-suggestions inline-tag-suggestions";
  suggestions.setAttribute("role", "listbox");
  suggestions.setAttribute("aria-label", t("Tags"));
  suggestions.hidden = true;
  const state = { token: null, items: [], active: -1 };

  function hideInlineSuggestions() {
    suggestions.hidden = true;
    suggestions.replaceChildren();
    state.token = null;
    state.items = [];
    state.active = -1;
  }

  function applyInlineSuggestion(index = state.active) {
    if (index < 0) return false;
    const tag = state.items[index];
    if (!tag || !state.token) return false;
    const next = globalThis.flowTags.insert(editor.value, state.token, tag.label);
    editor.value = next.text;
    editor.setSelectionRange(next.caret, next.caret);
    autoGrowTextarea(editor, 260);
    hideInlineSuggestions();
    editor.focus();
    return true;
  }

  function setActiveInlineSuggestion(index) {
    if (!state.items.length) return;
    state.active = index < 0 ? state.items.length - 1 : index % state.items.length;
    [...suggestions.children].forEach((item, itemIndex) => {
      item.classList.toggle("active", itemIndex === state.active);
      item.setAttribute("aria-selected", String(itemIndex === state.active));
    });
  }

  function updateInlineSuggestions() {
    if (!globalThis.flowTags || document.activeElement !== editor) {
      hideInlineSuggestions();
      return;
    }
    const result = globalThis.flowTags.suggestions(
      editor.value,
      editor.selectionStart ?? editor.value.length,
      globalThis.flowTags.collectTags(notes),
    );
    if (!result.token || !result.items.length) {
      hideInlineSuggestions();
      return;
    }
    state.token = result.token;
    state.items = result.items;
    state.active = -1;
    suggestions.replaceChildren();
    result.items.forEach((tag, index) => {
      const button = createButton(`#${tag.label}`, "tag-suggestion", `#${tag.label}`);
      button.setAttribute("role", "option");
      button.setAttribute("aria-selected", "false");
      const count = document.createElement("span");
      count.className = "tag-count";
      count.textContent = String(tag.count);
      button.append(count);
      button.addEventListener("mousedown", (event) => event.preventDefault());
      button.addEventListener("click", (event) => {
        event.preventDefault();
        applyInlineSuggestion(index);
      });
      suggestions.append(button);
    });
    suggestions.hidden = false;
  }

  editor.addEventListener("input", () => {
    autoGrowTextarea(editor, 260);
    updateInlineSuggestions();
  });
  editor.addEventListener("click", updateInlineSuggestions);
  editor.addEventListener("keydown", (event) => {
    if (!suggestions.hidden) {
      if (event.key === "ArrowDown") {
        event.preventDefault();
        setActiveInlineSuggestion(state.active + 1);
        return;
      }
      if (event.key === "ArrowUp") {
        event.preventDefault();
        setActiveInlineSuggestion(state.active - 1);
        return;
      }
      if (event.key === "Enter" && !event.shiftKey && !event.metaKey && !event.ctrlKey) {
        if (state.active >= 0 && applyInlineSuggestion()) {
          event.preventDefault();
          event.stopPropagation();
          return;
        }
      }
      if (event.key === "Tab") {
        event.preventDefault();
        applyInlineSuggestion(state.active < 0 ? 0 : state.active);
        return;
      }
      if (event.key === "Escape") {
        event.preventDefault();
        hideInlineSuggestions();
        return;
      }
    }
    if (event.key === "Enter" && !event.shiftKey && !event.metaKey && !event.ctrlKey) {
      const next = globalThis.flowChecklists?.continueOnEnter(
        editor.value,
        editor.selectionStart ?? editor.value.length,
        editor.selectionEnd ?? editor.value.length,
      );
      if (next) {
        event.preventDefault();
        event.stopPropagation();
        editor.value = next.text;
        editor.setSelectionRange(next.caret, next.caret);
        autoGrowTextarea(editor, 260);
        hideInlineSuggestions();
        return;
      }
    }
    handleInlineEditKeydown(event, note, editor);
  });

  wrapper.append(editor, suggestions);
  requestAnimationFrame(() => {
    autoGrowTextarea(editor, 260);
    editor.focus();
    editor.setSelectionRange(editor.value.length, editor.value.length);
  });

  return wrapper;
}

function getReminderPresetIso(preset) {
  const now = new Date();

  if (preset === "10m") {
    return new Date(now.getTime() + 10 * 60 * 1000).toISOString();
  }

  if (preset === "1h") {
    return new Date(now.getTime() + 60 * 60 * 1000).toISOString();
  }

  if (preset === "tomorrow") {
    const tomorrow = new Date(now);
    tomorrow.setDate(tomorrow.getDate() + 1);
    tomorrow.setHours(9, 0, 0, 0);
    return tomorrow.toISOString();
  }

  return null;
}

function createReminderPicker(note) {
  const picker = document.createElement("form");
  picker.className = "reminder-picker";

  const presets = document.createElement("div");
  presets.className = "reminder-presets";

  const customSection = document.createElement("div");
  customSection.className = "reminder-custom";
  customSection.hidden = true;

  const input = document.createElement("input");
  input.className = "reminder-input";
  input.type = "datetime-local";
  input.setAttribute("aria-label", t("Reminder date and time"));
  input.value = toDatetimeLocalValue(note.remind_at);

  const set = createButton(t("Set"), "reminder-action primary", t("Set reminder"));
  const clear = createButton(t("Clear"), "reminder-action", t("Clear reminder"));

  const presetOptions = [
    { id: "10m", label: t("10 min") },
    { id: "1h", label: t("1 hour") },
    { id: "tomorrow", label: t("Tomorrow 9:00") },
    { id: "custom", label: t("Custom") },
  ];

  picker.addEventListener("click", (event) => event.stopPropagation());
  picker.addEventListener("submit", (event) => {
    event.preventDefault();
    event.stopPropagation();
    setReminder(note, fromDatetimeLocalValue(input.value));
  });

  set.addEventListener("click", (event) => {
    event.preventDefault();
    event.stopPropagation();
    picker.requestSubmit();
  });

  clear.addEventListener("click", (event) => {
    event.preventDefault();
    event.stopPropagation();
    setReminder(note, null);
  });

  presetOptions.forEach(({ id, label }) => {
    const button = createButton(label, "reminder-preset", label);
    button.type = "button";
    button.dataset.preset = id;

    button.addEventListener("click", (event) => {
      event.preventDefault();
      event.stopPropagation();

      if (id === "custom") {
        customSection.hidden = false;
        presets.querySelectorAll(".reminder-preset").forEach((element) => {
          element.classList.toggle("active", element === button);
        });
        requestAnimationFrame(() => input.focus());
        return;
      }

      setReminder(note, getReminderPresetIso(id));
    });

    presets.append(button);
  });

  customSection.append(input, set, clear);
  picker.append(presets, customSection);

  return picker;
}

function getTauriInvoke() {
  return window.__TAURI__?.core?.invoke || null;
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
  const listen = window.__TAURI__?.event?.listen;

  if (!listen) {
    return;
  }

  await listen("note-text-size-changed", (event) => {
    applyNoteTextSize(event.payload);
  });
}

function normalizeNote(note) {
  return {
    ...note,
    favorite: Boolean(note.favorite),
    remind_at: note.remind_at || null,
  };
}

function upsertNote(note) {
  const index = notes.findIndex((item) => item.id === note.id);

  if (index === -1) {
    notes.push(note);
  } else {
    notes[index] = note;
  }
}

async function invokeTauri(command, args = {}) {
  const invoke = getTauriInvoke();

  if (!invoke) {
    throw new Error("Tauri invoke is not available");
  }

  return invoke(command, args);
}

async function getNotes() {
  const result = await invokeTauri("get_notes");
  return result.map(normalizeNote);
}

async function createNote(text) {
  return normalizeNote(await invokeTauri("create_note", { text }));
}

async function updateNote(id, patch) {
  return normalizeNote(await invokeTauri("update_note", {
    id,
    text: Object.prototype.hasOwnProperty.call(patch, "text") ? patch.text : null,
    favorite: Object.prototype.hasOwnProperty.call(patch, "favorite") ? patch.favorite : null,
    remindAt: Object.prototype.hasOwnProperty.call(patch, "remind_at") ? patch.remind_at : null,
    clearReminder: Object.prototype.hasOwnProperty.call(patch, "remind_at") && !patch.remind_at,
  }));
}

async function loadNotes() {
  notes = await getNotes();
  delete timeline.dataset.loadError;
  renderNotes({ scrollMode: "always" });
  requestAnimationFrame(() => focusComposer());
}

async function saveNote(event) {
  event.preventDefault();

  const text = pruneChecklistText(noteInput.value).trim();
  if (savingImage || !text) {
    return;
  }

  const created = await createNote(text);

  upsertNote(created);
  clearDraft();
  setComposerDraft({ restoreDraft: false });
  hideTagSuggestions();
  renderNotes({ scrollMode: "always", smooth: true });
  requestAnimationFrame(() => focusComposer());
}

async function toggleFavorite(note) {
  const updated = await updateNote(note.id, { favorite: !note.favorite });

  notes = notes.map((item) => item.id === updated.id ? updated : item);
  renderNotes({ scrollMode: "if-bottom" });
}

function startInlineEdit(note) {
  inlineEditingId = note.id;
  reminderEditingId = null;
  renderNotes({ scrollMode: "preserve" });
}

function cancelInlineEdit() {
  inlineEditingId = null;
  renderNotes({ scrollMode: "preserve" });
  requestAnimationFrame(() => focusComposer());
}

async function saveInlineEdit(note, textarea) {
  const text = pruneChecklistText(textarea.value).trim();

  if (!text && !note.image) {
    return;
  }

  if (text === note.text) {
    cancelInlineEdit();
    return;
  }

  const updated = await updateNote(note.id, { text });

  notes = notes.map((item) => item.id === updated.id ? updated : item);
  inlineEditingId = null;
  renderNotes({ scrollMode: "if-bottom" });
  requestAnimationFrame(() => focusComposer());
}

function toggleReminderPicker(note) {
  reminderEditingId = reminderEditingId === note.id ? null : note.id;
  inlineEditingId = null;
  renderNotes({ scrollMode: "preserve" });
}

async function setReminder(note, remindAt) {
  const updated = await updateNote(note.id, { remind_at: remindAt });

  notes = notes.map((item) => item.id === updated.id ? updated : item);
  reminderEditingId = null;
  renderNotes({ scrollMode: "if-bottom" });
  requestAnimationFrame(() => focusComposer());
}

function handleInlineEditKeydown(event, note, textarea) {
  const shouldSave =
    event.key === "Enter" && (event.metaKey || event.ctrlKey || !event.shiftKey);

  if (shouldSave) {
    event.preventDefault();
    event.stopPropagation();
    saveInlineEdit(note, textarea);
    return;
  }

  if (event.key === "Escape") {
    event.preventDefault();
    event.stopPropagation();
    cancelInlineEdit();
  }
}

async function removeNote(note) {
  try {
    const removed = await invokeTauri("delete_notes", { ids: [note.id] });
    if (!removed.includes(note.id)) return;
    undoAvailable = true;
    showSelectionNotice(() => t("Note deleted."));
    notes = notes.filter((item) => item.id !== note.id);

    if (inlineEditingId === note.id) {
      inlineEditingId = null;
    }

    if (reminderEditingId === note.id) {
      reminderEditingId = null;
    }

    renderNotes({ scrollMode: "if-bottom" });
    requestAnimationFrame(() => focusComposer());
  } catch (error) {
    console.error(error);
  }
}

noteForm.addEventListener("submit", saveNote);
globalThis.flowImages?.composer({
  area: noteForm,
  input: noteInput,
  button: document.querySelector("#chooseImage"),
  enabled: () => !imageViewer.open && !deleteNotesDialog.open && !selectedIds,
  onBusy: (busy) => { savingImage = busy; autoGrowInput(); },
  onSaved: (note, draft) => {
    upsertNote(normalizeNote(note));
    if (noteInput.value === draft) {
      clearDraft();
      setComposerDraft({ restoreDraft: false });
    }
    if (currentView === "favorites" || searchInput.value) {
      searchInput.value = "";
      document.querySelector('[data-view="all"]')?.click();
    }
    renderNotes({ scrollMode: "always", smooth: true });
    focusComposer();
  },
  onError: () => showSelectionNotice(() => t("Could not save this image")),
});
searchInput.addEventListener("input", () => {
  clearSelection();
  renderNotes({ scrollMode: "if-bottom" });
});
selectNote.addEventListener("click", () => {
  if (menuNoteId !== null) selectTimelineNote(menuNoteId);
});
document.addEventListener("click", (event) => {
  if (!event.target.closest("#noteMenu")) closeNoteMenu();
});
timeline.addEventListener("scroll", () => closeNoteMenu(), { passive: true });
selectAllNotes.addEventListener("click", () => {
  if (selectionBusy) return;
  selectedIds = new Set(getVisibleNotes().map((note) => note.id));
  selectionAnchor = selectedIds.values().next().value ?? null;
  renderNotes();
});
cancelSelection.addEventListener("click", () => {
  if (selectionBusy) return;
  clearSelection();
  renderNotes();
});
function deletePrompt() {
  return t("Delete {count}? You can undo this until you close the app or delete another batch.",
    { count: flowLocale.count(selectedIds.size, "note", true) });
}

deleteSelectedNotes.addEventListener("click", () => {
  if (selectionBusy || !selectedIds?.size) return;
  deleteNotesPrompt.textContent = deletePrompt();
  deleteNotesDialog.returnValue = "";
  deleteNotesDialog.showModal();
});
deleteNotesDialog.addEventListener("close", () => {
  if (deleteNotesDialog.returnValue === "delete") deleteSelection();
});
renameTagForm.addEventListener("submit", async (event) => {
  event.preventDefault();
  if (!renamingTag) return;
  const label = renameTagInput.value.trim().replace(/^#+/u, "").trim();
  if (!globalThis.flowTags.validLabel(label)) {
    renameTagError.textContent = t("Use letters, numbers, _ or - and start and end with a letter, number or _.");
    renameTagError.hidden = false;
    return;
  }
  const tag = renamingTag;
  renamingTag = null;
  if (label === tag.label) {
    renameTagDialog.close();
    return;
  }
  await renameTagEverywhere(tag, label);
  renameTagDialog.close();
});
cancelRenameTag.addEventListener("click", () => renameTagDialog.close());
renameTagDialog.addEventListener("close", () => {
  renamingTag = null;
});
jumpToDateButton.addEventListener("click", openDateDialog);
dateJumpInput.addEventListener("keydown", (event) => {
  if (event.key === "Enter") {
    event.preventDefault();
    dateDialog.returnValue = "go";
    dateDialog.close();
  }
});
dateDialog.addEventListener("close", () => {
  if (dateDialog.returnValue === "go") jumpToDate(dateJumpInput.value);
});
undoDeleteNotes.addEventListener("click", undoSelectionDeletion);
sidebarToggle.addEventListener("click", () => {
  const isOpen = document.body.classList.toggle("sidebar-open");
  sidebarToggle.setAttribute("aria-expanded", String(isOpen));
});

navButtons.forEach((button) => {
  button.addEventListener("click", () => {
    clearSelection();
    const view = button.dataset.view;
    if (view !== "tags") activeTag = null;
    setActiveView(view);
    document.body.classList.remove("sidebar-open");
    sidebarToggle.setAttribute("aria-expanded", "false");
    renderNotes({ scrollMode: "if-bottom" });
  });
});

noteInput.addEventListener("input", () => {
  autoGrowInput();
  saveDraft();
  updateTagSuggestions();
});

addChecklistButton?.addEventListener("click", () => {
  if (!globalThis.flowChecklists) return;
  const next = globalThis.flowChecklists.insertAtCaret(
    noteInput.value,
    noteInput.selectionStart ?? noteInput.value.length,
    noteInput.selectionEnd ?? noteInput.value.length,
  );
  noteInput.value = next.text;
  noteInput.setSelectionRange(next.caret, next.caret);
  autoGrowInput();
  saveDraft();
  hideTagSuggestions();
  focusComposer();
  noteInput.setSelectionRange(next.caret, next.caret);
});

noteInput.addEventListener("keydown", (event) => {
  if (handleTagSuggestionKeydown(event)) return;

  if (event.key === "Enter" && !event.shiftKey && !event.metaKey && !event.ctrlKey) {
    const next = globalThis.flowChecklists?.continueOnEnter(
      noteInput.value,
      noteInput.selectionStart ?? noteInput.value.length,
      noteInput.selectionEnd ?? noteInput.value.length,
    );
    if (next) {
      event.preventDefault();
      noteInput.value = next.text;
      noteInput.setSelectionRange(next.caret, next.caret);
      autoGrowInput();
      saveDraft();
      hideTagSuggestions();
      return;
    }
  }

  const shouldSave =
    event.key === "Enter" && (event.metaKey || event.ctrlKey || !event.shiftKey);

  if (shouldSave) {
    event.preventDefault();
    noteForm.requestSubmit();
  }
});

noteInput.addEventListener("click", updateTagSuggestions);
document.addEventListener("selectionchange", () => {
  if (document.activeElement === noteInput) updateTagSuggestions();
});

document.addEventListener("keydown", (event) => {
  if (imageViewer.open) return;
  const key = event.key.toLowerCase();

  if ((event.metaKey || event.ctrlKey) && key === "n") {
    event.preventDefault();
    focusComposer();
    return;
  }

  if ((event.metaKey || event.ctrlKey) && (key === "k" || key === "f")) {
    event.preventDefault();
    searchInput.focus();
    searchInput.select();
    return;
  }

  if ((event.metaKey || event.ctrlKey) && event.key === "Enter" && event.target !== noteInput) {
    event.preventDefault();
    focusComposer();
    noteForm.requestSubmit();
    return;
  }

  if (event.key === "Escape") {
    if (deleteNotesDialog.open) return;
    if (!noteMenu.hidden) {
      closeNoteMenu();
      return;
    }
    if (selectedIds) {
      if (!selectionBusy) {
        clearSelection();
        renderNotes();
      }
      return;
    }
    if (document.body.classList.contains("sidebar-open")) {
      document.body.classList.remove("sidebar-open");
      sidebarToggle.setAttribute("aria-expanded", "false");
      return;
    }

    if (searchInput.value) {
      searchInput.value = "";
      renderNotes({ scrollMode: "if-bottom" });
      return;
    }

    if (document.activeElement instanceof HTMLElement) {
      document.activeElement.blur();
    }
  }
});

setComposerDraft();
loadNotes().catch((error) => {
  timeline.dataset.loadError = "true";
  timeline.textContent = t("Could not load notes");
  console.error(error);
});

if (openSettingsButton) {
  openSettingsButton.addEventListener("click", () => {
    invokeTauri("show_settings").catch((error) => {
      console.error(error);
    });
  });
}

globalThis.flowTheme?.start().catch((error) => {
  console.error(error);
});

loadNoteTextSize().catch((error) => {
  console.error(error);
});

setupNotesChangedListener().catch((error) => {
  console.error(error);
});

setupNoteTextSizeListener().catch((error) => {
  console.error(error);
});

async function setupNotesChangedListener() {
  const listen = window.__TAURI__?.event?.listen;

  if (!listen) {
    return;
  }

  await listen("notes-changed", (event) => {
    const note = normalizeNote(event.payload);
    upsertNote(note);

    renderNotes({ scrollMode: "if-bottom", smooth: true });
  });

  await listen("notes-reloaded", () => {
    getNotes().then((result) => {
      notes = result;
      renderNotes({ scrollMode: "if-bottom", smooth: true });
    }).catch((error) => {
      console.error(error);
    });
  });
}

window.addEventListener("flow-language", () => {
  if (timeline.dataset.loadError) {
    timeline.textContent = t("Could not load notes");
  } else {
    const oldEditor = timeline.querySelector(".inline-editor");
    const editorState = oldEditor && [oldEditor.value, oldEditor.selectionStart, oldEditor.selectionEnd];
    const oldPicker = timeline.querySelector(".reminder-custom");
    const oldTime = oldPicker?.querySelector(".reminder-input")?.value;
    const customOpen = oldPicker && !oldPicker.hidden;
    const focus = document.activeElement;
    renderNotes({ scrollMode: "preserve" });
    if (editorState) {
      const editor = timeline.querySelector(".inline-editor");
      if (editor) {
        editor.value = editorState[0];
        requestAnimationFrame(() => {
          editor.setSelectionRange(editorState[1], editorState[2]);
          if (focus !== oldEditor) focus.focus({ preventScroll: true });
        });
      }
    }
    const picker = timeline.querySelector(".reminder-custom");
    if (picker && customOpen) {
      picker.hidden = false;
      picker.querySelector(".reminder-input").value = oldTime;
      picker.parentElement.querySelector('[data-preset="custom"]')?.classList.add("active");
    }
  }
  if (selectionNoticeText) selectionMessage.textContent = selectionNoticeText();
  if (deleteNotesDialog.open && selectedIds?.size) deleteNotesPrompt.textContent = deletePrompt();
  autoGrowInput();
});
