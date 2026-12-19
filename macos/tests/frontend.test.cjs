const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");

class Element {
  constructor() {
    this.value = "";
    this.style = {};
    this.dataset = {};
    this.listeners = {};
    this.children = [];
    this.attributes = new Map();
    this.className = "";
    this.scrollHeight = 32;
    this.clientHeight = 32;
    this.scrollTop = 0;
    this.classList = {
      toggle: (name, force) => {
        const classes = new Set(this.className.split(/\s+/u).filter(Boolean));
        const enabled = force === undefined ? !classes.has(name) : Boolean(force);
        if (enabled) classes.add(name);
        else classes.delete(name);
        this.className = [...classes].join(" ");
        return enabled;
      },
      remove: (name) => this.classList.toggle(name, false),
      contains: (name) => this.className.split(/\s+/u).includes(name),
    };
  }
  addEventListener(name, callback) { this.listeners[name] = callback; }
  append(...children) { this.children.push(...children); }
  replaceChildren(...children) { this.children = children; }
  remove() {}
  setAttribute(name, value) { this.attributes.set(name, String(value)); }
  removeAttribute(name) { this.attributes.delete(name); }
  focus() {}
  showModal() { this.open = true; }
  closest() { return null; }
  setSelectionRange() {}
  select() {}
  scrollTo() {}
  scrollIntoView() {}
  close() {
    this.open = false;
    this.listeners.close?.();
  }
  requestSubmit() { return this.listeners.submit({ preventDefault() {} }); }
}

async function load(name) {
  const elements = new Map();
  const calls = [];
  const eventListeners = {};
  let importedNotes = [];
  let deletedNotes = [];
  const documentListeners = {};
  let selectionCollapsed = true;
  let rejectSave = false;
  const copiedText = [];
  const document = {
    querySelector(selector) {
      if (!elements.has(selector)) elements.set(selector, new Element());
      return elements.get(selector);
    },
    querySelectorAll() { return []; },
    createElement() { return new Element(); },
    createTextNode(textContent) { return { textContent }; },
    createElementNS() { return new Element(); },
    documentElement: new Element(),
    body: new Element(),
    activeElement: null,
    addEventListener(name, listener) { documentListeners[name] = listener; },
  };
  const window = { addEventListener() {}, getSelection: () => ({ isCollapsed: selectionCollapsed }), __TAURI__: {
    event: { listen: async (name, listener) => { eventListeners[name] = listener; } },
    core: { invoke: async (command, args) => {
      calls.push({ command, args });
      if (command === "get_settings") return {};
      if (command === "get_ui_language") return { preference: "en", language: "en" };
      if (command === "get_notes") return importedNotes;
      if (command === "delete_notes") {
        deletedNotes = importedNotes.filter((note) => args.ids.includes(note.id));
        importedNotes = importedNotes.filter((note) => !args.ids.includes(note.id));
        return deletedNotes.map((note) => note.id);
      }
      if (command === "undo_delete_notes") {
        importedNotes = [...importedNotes, ...deletedNotes];
      }
      if (command === "create_note") {
        if (rejectSave) throw new Error("Test save failure");
        const now = new Date().toISOString();
        return { id: "test", text: args.text, created_at: now, updated_at: now };
      }
      if (command === "update_note") {
        const note = importedNotes.find((item) => item.id === args.id);
        if (note) {
          if (args.text != null) note.text = args.text;
          return note;
        }
        const now = new Date().toISOString();
        return { id: args.id, text: args.text ?? "", created_at: now, updated_at: now };
      }
    } },
  } };
  const context = vm.createContext({
    document, window, URL, HTMLElement: Element,
    navigator: { clipboard: { writeText: async (text) => { copiedText.push(text); } } },
    console: { error() {} },
    localStorage: { getItem: () => "", setItem() {}, removeItem() {} },
    requestAnimationFrame: (callback) => callback(),
    setTimeout: (callback, delay) => setTimeout(callback, delay),
    clearTimeout: (timer) => clearTimeout(timer),
  });
  for (const script of ["translations", "i18n", "tags", "checklists", name]) {
    const source = path.join(__dirname, "..", "public", `${script}.js`);
    vm.runInContext(fs.readFileSync(source, "utf8"), context, { filename: source });
  }
  await new Promise((resolve) => setImmediate(resolve));
  return {
    elements,
    calls,
    copiedText,
    documentListeners,
    rejectSave() { rejectSave = true; },
    setSelectionCollapsed(value) { selectionCollapsed = value; },
    setActiveElement(element) { document.activeElement = element; },
    evaluate(expression) { return vm.runInContext(expression, context); },
    async reloadImportedNotes(notes) {
      importedNotes = notes;
      await eventListeners["notes-reloaded"]({});
      await new Promise((resolve) => setImmediate(resolve));
    },
    renderNotes(sampleNotes) {
      vm.runInContext(`notes = ${JSON.stringify(sampleNotes)}.map(normalizeNote); renderNotes();`, context);
    },
  };
}

for (const name of ["app", "quick-capture"]) {
  test(`${name}: word count and save availability`, async () => {
    const { elements } = await load(name);
    const input = elements.get(name === "app" ? "#noteInput" : "#captureInput");
    const count = elements.get(name === "app" ? "#composerWordCount" : "#captureWordCount");
    const save = elements.get(name === "app" ? "#saveNote" : "#saveCapture");
    assert.equal(count.textContent, "0 words");
    assert.equal(save.disabled, true);
    input.value = "one";
    input.listeners.input();
    assert.equal(count.textContent, "1 word");
    assert.equal(save.disabled, false);
    input.value = "  one\n two\tthree  ";
    input.listeners.input();
    assert.equal(count.textContent, "3 words");
    input.value = " \n\t ";
    input.listeners.input();
    assert.equal(count.textContent, "0 words");
    assert.equal(save.disabled, true);
  });
}

test("Quick Capture: save button submits once, clears draft and counter", async () => {
  const { elements, calls } = await load("quick-capture");
  const input = elements.get("#captureInput");
  input.value = "A short note";
  input.listeners.input();
  await elements.get("#captureForm").requestSubmit();
  assert.equal(calls.filter((call) => call.command === "create_note").length, 1);
  assert.equal(input.value, "");
  assert.equal(elements.get("#captureWordCount").textContent, "0 words");
  assert.equal(elements.get("#saveCapture").disabled, true);
  assert.ok(calls.some((call) => call.command === "hide_quick_capture"));
});

test("Quick Capture: dismiss preserves draft and failed save can be retried", async () => {
  const harness = await load("quick-capture");
  const input = harness.elements.get("#captureInput");
  input.value = "Keep this draft";
  input.listeners.input();
  await harness.elements.get("#dismissCapture").listeners.click();
  assert.equal(input.value, "Keep this draft");
  harness.rejectSave();
  await harness.elements.get("#captureForm").requestSubmit();
  assert.equal(input.value, "Keep this draft");
  assert.equal(harness.elements.get("#saveCapture").disabled, false);
});

test("Quick Capture: only the non-button header starts window dragging", async () => {
  const { elements, calls } = await load("quick-capture");
  const header = elements.get("#captureHeader");
  header.listeners.mousedown({ button: 0, target: { closest: () => null }, preventDefault() {} });
  header.listeners.mousedown({ button: 0, target: { closest: () => ({}) }, preventDefault() {} });
  header.listeners.mousedown({ button: 2, target: { closest: () => null }, preventDefault() {} });
  assert.equal(calls.filter((call) => call.command === "start_quick_capture_drag").length, 1);
});

test("Favorite button: state and action label distinguish adding from removing", async () => {
  const harness = await load("app");
  const now = new Date().toISOString();
  for (const favorite of [false, true]) {
    harness.renderNotes([{ id: "sample", text: "A test note", created_at: now, favorite }]);
    const note = harness.elements.get("#timeline").children.find((item) => item.className === "note");
    const actions = note.children.find((item) => item.className === "note-actions");
    const button = actions.children.find((item) => item.classList.contains("favorite"));
    const title = favorite ? "Remove from favorites" : "Add to favorites";
    assert.equal(button.title, title);
    assert.equal(button.attributes.get("aria-label"), title);
    assert.equal(button.attributes.get("aria-pressed"), String(favorite));
    assert.equal(button.classList.contains("active"), favorite);
    assert.equal(harness.elements.get("#favoritesCount").textContent, favorite ? 1 : 0);
  }
});

test("Copy button: copies the note text and confirms, and is hidden for empty notes", async () => {
  const harness = await load("app");
  const now = new Date().toISOString();
  harness.renderNotes([{ id: "sample", text: "A test note", created_at: now }]);
  const note = harness.elements.get("#timeline").children.find((item) => item.className === "note");
  const actions = note.children.find((item) => item.className === "note-actions");
  const button = actions.children.find((item) => item.attributes.get("aria-label") === "Copy");
  assert.ok(button, "copy button is rendered for a text note");
  await button.listeners.click({ preventDefault() {}, stopPropagation() {} });
  assert.deepEqual(harness.copiedText, ["A test note"]);
  assert.equal(harness.elements.get("#selectionMessage").textContent, "Copied.");

  harness.renderNotes([{ id: "image", text: "", created_at: now }]);
  const imageNote = harness.elements.get("#timeline").children.find((item) => item.className === "note");
  const imageActions = imageNote.children.find((item) => item.className === "note-actions");
  assert.ok(!imageActions.children.some((item) => item.attributes.get("aria-label") === "Copy"));
});

test("Stylesheet: note actions hide by default and reveal on hover, focus, or touch", () => {
  const style = fs.readFileSync(path.join(__dirname, "..", "public", "style.css"), "utf8");
  assert.match(style, /\.note-actions\s*\{[^}]*opacity:\s*0;[^}]*pointer-events:\s*none;/u);
  assert.match(style, /\.note:hover \.note-actions,\s*\.note:focus-within \.note-actions\s*\{[^}]*opacity:\s*1;[^}]*pointer-events:\s*auto;/u);
  assert.match(style, /@media \(hover: none\), \(pointer: coarse\)\s*\{\s*\.note-actions\s*\{[^}]*opacity:\s*1;[^}]*pointer-events:\s*auto;/u);
  assert.doesNotMatch(style, /\.note-actions\s*\{[^}]*opacity:\s*0\.8;/u);
});

test("Stylesheet: selected favorite uses a solid fill", () => {
  const style = fs.readFileSync(path.join(__dirname, "..", "public", "style.css"), "utf8");
  assert.match(style, /\.icon-button\.favorite\.active \.ui-icon\s*\{\s*fill:\s*currentColor;/u);
});

test("Theme: system follows the OS and explicit choices are cached", async () => {
  const storage = new Map([["flow-notes:theme", "system"]]);
  const root = { dataset: {}, style: {} };
  const media = { matches: true, listener: null, addEventListener(_name, listener) { this.listener = listener; } };
  const events = [];
  class CustomEvent {
    constructor(type, init = {}) { this.type = type; this.detail = init.detail; }
  }
  const context = vm.createContext({
    CustomEvent,
    console,
    document: { documentElement: root },
    localStorage: {
      getItem: (key) => storage.get(key) ?? null,
      setItem: (key, value) => storage.set(key, value),
    },
    matchMedia: () => media,
    window: { dispatchEvent: (event) => events.push(event) },
  });
  const script = path.join(__dirname, "..", "public", "theme.js");
  vm.runInContext(fs.readFileSync(script, "utf8"), context, { filename: script });

  await context.flowTheme.start();
  assert.equal(root.dataset.theme, "dark");
  assert.equal(context.flowTheme.preference(), "system");

  context.flowTheme.apply("light");
  assert.equal(root.dataset.theme, "light");
  assert.equal(storage.get("flow-notes:theme"), "light");
  assert.equal(events.at(-1).detail.effective, "light");

  media.matches = false;
  media.listener();
  assert.equal(root.dataset.theme, "light");

  context.flowTheme.apply("system");
  assert.equal(root.dataset.theme, "light");
  media.matches = true;
  media.listener();
  assert.equal(root.dataset.theme, "dark");
});

test("note links render safely, open through the bridge, and keep editing and selection", async () => {
  const harness = await load("app");
  const text = '<img src=x> (https://example.org/a_(b)), HTTP://example.net:8080/a. file:///tmp/file';
  harness.renderNotes([{ id: "links", text, created_at: "2026-12-01T10:00:00Z" }]);
  const find = (element, klass) => element.className === klass ? element :
    element.children?.map((child) => find(child, klass)).find(Boolean);
  const timeline = harness.elements.get("#timeline");
  const body = find(timeline, "note-text");
  assert.equal(body.children.map((child) => child.textContent).join(""), text);
  const links = body.children.filter((child) => child.className === "note-link");
  assert.deepEqual(links.map((link) => link.textContent), [
    "https://example.org/a_(b)", "HTTP://example.net:8080/a",
  ]);
  harness.setSelectionCollapsed(false);
  links[0].listeners.click();
  assert.ok(!harness.calls.some(({ command }) => command === "open_note_url"));
  harness.setSelectionCollapsed(true);
  links[0].listeners.click();
  links[1].listeners.keydown({ key: "Enter", preventDefault() {} });
  assert.deepEqual(harness.calls.filter(({ command }) => command === "open_note_url").map(({ args }) => args.url), [
    "https://example.org/a_(b)", "http://example.net:8080/a",
  ]);
  body.listeners.dblclick();
  assert.equal(find(timeline, "inline-editor").value, text);
});

test("hashtags render as tags but URLs and C# stay text", async () => {
  const harness = await load("app");
  harness.renderNotes([{
    id: "tags",
    text: "#Идея and #Work C# https://example.org/#fragment #после",
    created_at: "2026-12-01T10:00:00Z",
  }]);
  const find = (element, klass) => element.className === klass ? element :
    element.children?.map((child) => find(child, klass)).find(Boolean);
  const body = find(harness.elements.get("#timeline"), "note-text");
  const tags = body.children.filter((child) => child.className === "note-tag");
  assert.deepEqual(tags.map((tag) => tag.textContent), ["#Идея", "#Work", "#после"]);
  assert.equal(body.children.map((child) => child.textContent).join(""), "#Идея and #Work C# https://example.org/#fragment #после");
  tags[0].listeners.click({ preventDefault() {}, stopPropagation() {} });
  assert.equal(harness.elements.get("#searchInput").value, "");
  assert.equal(harness.evaluate("currentView"), "tags");
  assert.equal(harness.evaluate("activeTag"), "идея");
});

test("checklist parsing toggles markers without changing the rest of the note", async () => {
  const harness = await load("app");
  assert.deepEqual(
    JSON.parse(harness.evaluate('JSON.stringify(flowChecklists.findItems("Shop\\n- [ ] Milk\\n[x] Done\\n  - [X] Eggs").map(({ checked, text }) => ({ checked, text })))')),
    [
      { checked: false, text: "Milk" },
      { checked: true, text: "Done" },
      { checked: true, text: "Eggs" },
    ],
  );
  assert.equal(
    harness.evaluate('flowChecklists.toggle("- [ ] Milk", flowChecklists.findItems("- [ ] Milk")[0])'),
    "- [x] Milk",
  );
  assert.equal(harness.evaluate('flowChecklists.pruneEmpty("- [ ] Milk\\n- [ ] ")'), "- [ ] Milk");
  assert.equal(harness.evaluate('flowChecklists.wordText("- [ ] Milk and eggs")'), "Milk and eggs");
  assert.deepEqual(
    JSON.parse(harness.evaluate('JSON.stringify(flowChecklists.continueOnEnter("a\\n- [ ] \\nb", 7, 7))')),
    { text: "a\nb", caret: 1 },
  );
  assert.equal(
    harness.evaluate('flowChecklists.continueOnEnter("  - [ ] sub", 11, 11).text'),
    "  - [ ] sub\n  - [ ] ",
  );
  assert.equal(
    harness.evaluate('flowChecklists.continueOnEnter("- [ ] hello world", 6, 11).text'),
    "- [ ] \n- [ ]  world",
  );
});

test("checklists treat fenced examples as plain text and resume after the fence", async () => {
  const checks = (await load("app")).evaluate("flowChecklists");
  const block = "  ```markdown\r\n- [ ] example\r\n[x] done\r\n- [ ] \r\n  ```";
  const text = `${block}\r\n- [ ] \r\n- [ ] example`;
  const items = checks.findItems(text);
  assert.deepEqual(Array.from(items, (item) => item.text), ["", "example"]);
  assert.deepEqual({ ...checks.progress(text) }, { done: 0, total: 2 });
  assert.equal(checks.pruneEmpty(text), `${block}\r\n- [ ] example`);
  assert.equal(checks.toggle(text, text.indexOf("[")), null);
  assert.equal(checks.toggle(text, items[1]), `${block}\r\n- [ ] \r\n- [x] example`);
  assert.equal(checks.continueOnEnter(text, text.indexOf("example")), null);
  assert.equal(checks.continueOnEnter(text, text.length).text, `${text}\n- [ ] `);
});

test("an unclosed fence protects checklist examples through the last line", async () => {
  const checks = (await load("app")).evaluate("flowChecklists");
  const text = "```\n- [ ] example\n- [ ] ";
  assert.equal(checks.findItems(text).length, 0);
  assert.equal(checks.progress(text), null);
  assert.equal(checks.pruneEmpty(text), text);
  assert.equal(checks.continueOnEnter(text, text.length), null);
});

test("checklist items render as toggles and update the note text", async () => {
  const harness = await load("app");
  harness.renderNotes([{
    id: "shopping",
    text: "Shopping\n- [ ] Milk\n- [x] Eggs",
    created_at: "2026-12-01T10:00:00Z",
  }]);
  const findAll = (element, klass, found = []) => {
    if (element.className === klass) found.push(element);
    element.children?.forEach((child) => findAll(child, klass, found));
    return found;
  };
  const toggles = findAll(harness.elements.get("#timeline"), "checklist-toggle");
  assert.equal(toggles.length, 2);
  assert.deepEqual(toggles.map((toggle) => toggle.checked), [false, true]);
  assert.equal(findAll(harness.elements.get("#timeline"), "note-checklist-progress")[0].textContent, "1 of 2 done");
  toggles[0].listeners.change();
  await new Promise((resolve) => setImmediate(resolve));
  await new Promise((resolve) => setImmediate(resolve));
  assert.equal(harness.evaluate('notes[0].text'), "Shopping\n- [x] Milk\n- [x] Eggs");
});

test("checklist button and Enter continue items in the composer", async () => {
  const harness = await load("app");
  const input = harness.elements.get("#noteInput");
  input.value = "Shopping";
  input.selectionStart = input.value.length;
  input.selectionEnd = input.value.length;
  harness.elements.get("#addChecklist").listeners.click();
  assert.equal(input.value, "Shopping\n- [ ] ");
  const before = harness.calls.filter(({ command }) => command === "create_note").length;
  input.selectionStart = input.value.length;
  input.selectionEnd = input.value.length;
  input.listeners.keydown({
    key: "Enter", shiftKey: false, metaKey: false, ctrlKey: false,
    preventDefault() {},
  });
  assert.equal(input.value, "Shopping");
  input.value = "Shopping\n- [ ] Milk";
  input.selectionStart = input.value.length;
  input.selectionEnd = input.value.length;
  input.listeners.keydown({
    key: "Enter", shiftKey: false, metaKey: false, ctrlKey: false,
    preventDefault() {},
  });
  assert.equal(input.value, "Shopping\n- [ ] Milk\n- [ ] ");
  assert.equal(harness.calls.filter(({ command }) => command === "create_note").length, before);
});

test("Quick Capture counts checklist words and prunes empty items on save", async () => {
  const harness = await load("quick-capture");
  const input = harness.elements.get("#captureInput");
  input.value = "- [ ] Milk and eggs\n- [ ] ";
  input.listeners.input();
  assert.equal(harness.elements.get("#captureWordCount").textContent, "3 words");
  await elementsRequestSubmit(harness);
  assert.equal(harness.calls.find(({ command }) => command === "create_note").args.text, "- [ ] Milk and eggs");
});

async function elementsRequestSubmit(harness) {
  await harness.elements.get("#captureForm").requestSubmit();
}

test("tag rename replaces whole tokens only and validates labels", async () => {
  const harness = await load("app");
  assert.equal(
    harness.evaluate('flowTags.rename("#Work and #workout #WORK", "work", "Job")'),
    "#Job and #workout #Job",
  );
  assert.equal(harness.evaluate('flowTags.rename("no tags", "work", "Job")'), null);
  assert.equal(harness.evaluate('flowTags.validLabel("Job-2")'), true);
  assert.equal(harness.evaluate('flowTags.validLabel("работа")'), true);
  assert.equal(harness.evaluate('flowTags.validLabel("-job")'), false);
  assert.equal(harness.evaluate('flowTags.validLabel("two words")'), false);
  assert.equal(harness.evaluate('flowTags.validLabel("x".repeat(65))'), false);
});

test("renaming a tag updates every note through the dialog", async () => {
  const harness = await load("app");
  const now = new Date().toISOString();
  harness.renderNotes([
    { id: "a", text: "Plan #Work today", created_at: now },
    { id: "b", text: "#work and #workout", created_at: now },
    { id: "c", text: "no tags", created_at: now },
  ]);
  harness.evaluate('currentView = "tags"; activeTag = "work"; renderTagFilterPanel()');
  const row = harness.elements.get("#tagFilterList").children
    .find((item) => item.className === "tag-filter-row" && item.children[0]?.title === "#Work");
  const renameButton = row.children.find((item) => item.className === "tag-rename-button");
  renameButton.listeners.click();
  assert.equal(harness.elements.get("#renameTagDialog").open, true);
  assert.equal(harness.elements.get("#renameTagInput").value, "Work");
  harness.elements.get("#renameTagInput").value = "#Job";
  await harness.elements.get("#renameTagForm").listeners.submit({ preventDefault() {} });
  assert.equal(
    harness.evaluate('notes.map((note) => note.text).join("|")'),
    "Plan #Job today|#Job and #workout|no tags",
  );
  assert.equal(harness.evaluate("activeTag"), "job");
  assert.equal(harness.elements.get("#selectionMessage").textContent, "Tag renamed.");
});

test("quick filters combine with search and tags", async () => {
  const harness = await load("app");
  const note = (id, text, extra = {}) => ({
    id, text, created_at: "2026-12-01T10:00:00Z", favorite: false, remind_at: null, image: null, ...extra,
  });
  harness.renderNotes([
    note("a", "#Work favorite", { favorite: true, image: "image-a", remind_at: "2026-12-06T09:00:00Z" }),
    note("b", "plain"),
    note("c", "photo", { image: "image-c" }),
    note("d", "remind", { remind_at: "2026-12-06T10:00:00Z" }),
    note("e", "#Отдых"),
  ]);
  const visible = (view, tag = null, query = "") => harness.evaluate(
    `currentView=${JSON.stringify(view)}; activeTag=${JSON.stringify(tag)}; searchInput.value=${JSON.stringify(query)}; getVisibleNotes().map((note) => note.id)`,
  );
  assert.deepEqual(Array.from(visible("all")), ["a", "b", "c", "d", "e"]);
  assert.deepEqual(Array.from(visible("favorites")), ["a"]);
  assert.deepEqual(Array.from(visible("photos")), ["a", "c"]);
  assert.deepEqual(Array.from(visible("reminders")), ["a", "d"]);
  assert.deepEqual(Array.from(visible("tags")), ["a", "e"]);
  assert.deepEqual(Array.from(visible("tags", "work")), ["a"]);
  assert.deepEqual(Array.from(visible("tags", "work", "missing")), []);
  assert.deepEqual(Array.from(visible("favorites", null, "work")), ["a"]);
});

test("date jump selects the first note on or after the chosen day", async () => {
  const harness = await load("app");
  const notes = [
    { id: "first", text: "first", created_at: "2026-12-01T10:00:00Z" },
    { id: "second", text: "second", created_at: "2026-12-03T10:00:00Z" },
    { id: "third", text: "third", created_at: "2026-12-05T10:00:00Z" },
  ];
  harness.renderNotes(notes);
  assert.equal(harness.evaluate('findJumpTarget(getVisibleNotes(), "2026-12-02").id'), "second");
  assert.equal(harness.evaluate('findJumpTarget(getVisibleNotes(), "2026-12-04").id'), "third");
  assert.equal(harness.evaluate('findJumpTarget(getVisibleNotes(), "2026-11-30").id'), "first");
  assert.equal(harness.evaluate('findJumpTarget(getVisibleNotes(), "2026-12-06").id'), "third");
});

test("tag autocomplete accepts with Tab and does not break Enter saving", async () => {
  const harness = await load("app");
  await harness.reloadImportedNotes([{
    id: "tagged", text: "#Work note", created_at: "2026-12-01T10:00:00Z",
  }]);
  const input = harness.elements.get("#noteInput");
  const suggestions = harness.elements.get("#tagSuggestions");
  harness.setActiveElement(input);
  input.value = "#";
  input.listeners.input();
  assert.equal(suggestions.hidden, false);
  assert.equal(suggestions.children[0].textContent, "#Work");
  const before = harness.calls.filter(({ command }) => command === "create_note").length;
  input.listeners.keydown({
    key: "Tab", shiftKey: false, metaKey: false, ctrlKey: false,
    preventDefault() {}, stopPropagation() {},
  });
  assert.equal(input.value, "#Work ");
  assert.equal(suggestions.hidden, true);
  assert.equal(harness.calls.filter(({ command }) => command === "create_note").length, before);

  input.value = "#";
  input.listeners.input();
  assert.equal(suggestions.hidden, false);
  input.listeners.keydown({
    key: "Enter", shiftKey: false, metaKey: false, ctrlKey: false,
    preventDefault() {}, stopPropagation() {},
  });
  await new Promise((resolve) => setImmediate(resolve));
  assert.equal(harness.calls.filter(({ command }) => command === "create_note").length, before + 1);
});
test("reloading imported notes renders HTTP links", async () => {
  const harness = await load("app");
  await harness.reloadImportedNotes([{
    id: "imported", text: "Imported https://example.org",
    created_at: "2026-12-01T10:00:00Z",
  }]);
  await new Promise((resolve) => setImmediate(resolve));
  const findLink = (element) => element.className === "note-link" ? element :
    element.children?.map(findLink).find(Boolean);
  assert.equal(findLink(harness.elements.get("#timeline")).textContent, "https://example.org");
});

test("selects a range, toggles individual notes, confirms one batch, and undoes it", async () => {
  const { elements, calls, documentListeners, reloadImportedNotes } = await load("app");
  await reloadImportedNotes(["a", "b", "c", "d"].map((id) => ({
    id, text: id, created_at: "2026-12-01T10:00:00Z",
  })));
  const row = (id) => elements.get("#timeline").children.find((item) => item.dataset.noteId === id);
  const event = (target, options = {}) => ({
    target, preventDefault() {}, stopPropagation() {}, ...options,
  });
  row("a").listeners.contextmenu(event(row("a"), { clientX: 10, clientY: 20 }));
  elements.get("#selectNote").listeners.click();
  row("c").listeners.click(event(row("c"), { shiftKey: true }));
  assert.equal(elements.get("#notesCount").textContent, "3 selected");
  row("b").listeners.click(event(row("b"), { metaKey: true }));
  assert.equal(row("b").attributes.get("aria-checked"), "false");
  assert.equal(elements.get("#notesCount").textContent, "2 selected");
  documentListeners.keydown({ key: "Escape" });
  assert.equal(elements.get("#selectionActions").hidden, true);

  row("a").listeners.click(event(row("a"), { metaKey: true }));
  elements.get("#selectAllNotes").listeners.click();
  elements.get("#deleteSelectedNotes").listeners.click();
  const dialog = elements.get("#deleteNotesDialog");
  assert.equal(dialog.open, true);
  assert.ok(!calls.some(({ command }) => command === "delete_notes"));
  dialog.open = false;
  dialog.returnValue = "delete";
  dialog.listeners.close();
  await new Promise((resolve) => setImmediate(resolve));
  const batch = calls.filter(({ command }) => command === "delete_notes");
  assert.equal(batch.length, 1);
  assert.equal(Array.from(batch[0].args.ids).join(","), "a,b,c,d");
  assert.equal(elements.get("#undoDeleteNotes").hidden, false);
  await elements.get("#undoDeleteNotes").listeners.click();
  assert.equal(elements.get("#notesCount").textContent, "4 notes");
  assert.equal(elements.get("#undoDeleteNotes").hidden, true);
});

test("Photo capture sends a binary packet with a UTF-8 comment and accepts an empty draft", async () => {
  const events = {};
  const button = new Element();
  const input = new Element();
  const area = new Element();
  const calls = [];
  const saved = [];
  const context = vm.createContext({
    TextEncoder, Uint8Array, DataView,
    document: { addEventListener(name, callback) { events[name] = callback; } },
    window: { __TAURI__: { core: { invoke: async (name, args) => {
      calls.push({ name, args });
      return { id: "synthetic-photo", text: "" };
    } } } },
  });
  const script = path.join(__dirname, "..", "public", "images.js");
  vm.runInContext(fs.readFileSync(script, "utf8"), context, { filename: script });
  context.flowImages.composer({
    area, input, button, onBusy() {},
    onSaved: (note) => saved.push(note),
    onError: () => assert.fail("Image save failed"),
    enabled: () => true,
  });
  const bytes = Uint8Array.of(137, 80, 78, 71);
  const photo = { type: "image/png", size: bytes.length, arrayBuffer: async () => bytes.buffer };
  events.paste({ clipboardData: { files: [photo] }, preventDefault() {} });
  await new Promise((resolve) => setImmediate(resolve));
  assert.equal(calls[0].name, "create_image_note");
  assert.deepEqual([...calls[0].args], [0, 0, 0, 0, ...bytes]);
  assert.equal(saved[0].id, "synthetic-photo");

  input.value = " Фото ";
  events.drop({ dataTransfer: { files: [photo] }, preventDefault() {} });
  await new Promise((resolve) => setImmediate(resolve));
  const packet = Buffer.from(calls[1].args);
  const captionLength = packet.readUInt32BE();
  assert.equal(packet.subarray(4, 4 + captionLength).toString("utf8"), "Фото");
  assert.deepEqual([...packet.subarray(4 + captionLength)], [...bytes]);

  await button.listeners.click();
  assert.equal(calls[2].name, "pick_image_note");
});
