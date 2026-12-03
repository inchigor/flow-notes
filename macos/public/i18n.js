(() => {
  let language = "en";
  let preference = "system";

  function t(key, values = {}) {
    const template = language === "ru" && Object.prototype.hasOwnProperty.call(globalThis.flowRussian, key)
      ? globalThis.flowRussian[key] : key;
    return template.replace(/\{(\w+)\}/g, (original, name) => values[name] ?? original);
  }

  const locale = () => language === "ru" ? "ru-RU" : "en-GB";
  const date = (value, options) => new Intl.DateTimeFormat(locale(), options).format(new Date(value));

  function count(value, unit, accusative = false) {
    const forms = language === "ru"
      ? { note: { one: accusative ? "заметку" : "заметка", few: "заметки", many: "заметок", other: "заметок" },
          word: { one: "слово", few: "слова", many: "слов", other: "слова" } }
      : { note: { one: "note", other: "notes" }, word: { one: "word", other: "words" } };
    const category = new Intl.PluralRules(locale()).select(value);
    return `${new Intl.NumberFormat(locale()).format(value)} ${forms[unit][category]}`;
  }

  function apply(next) {
    if (!next || !["en", "ru"].includes(next.language)) return;
    if (language === next.language && preference === next.preference && document.documentElement.dataset.localized) return;
    language = next.language;
    preference = next.preference;
    document.documentElement.lang = language;
    document.documentElement.dataset.localized = "true";
    for (const node of document.querySelectorAll("[data-i18n]")) {
      node.textContent = t(node.dataset.i18n);
    }
    for (const attr of ["aria-label", "alt", "placeholder", "title"]) {
      for (const node of document.querySelectorAll(`[data-i18n-${attr}]`)) {
        node.setAttribute(attr, t(node.getAttribute(`data-i18n-${attr}`)));
      }
    }
    window.dispatchEvent(new Event("flow-language"));
  }

  function errorText(error, fallback) {
    const message = error?.message || String(error);
    if (Object.prototype.hasOwnProperty.call(globalThis.flowRussian, message)) return t(message);
    const http = message.match(/^(?:Google Drive .*?\(HTTP |Token exchange HTTP )(\d{3})\)?$/);
    if (http) return t("Google Drive request failed (HTTP {code}).", { code: http[1] });
    if (/^Google Drive .*? could not reach the network$/.test(message)) return t("Google Drive could not reach the network.");
    return t(fallback);
  }

  globalThis.flowLocale = { t, date, locale, count, apply, errorText, preference: () => preference };
  const api = window.__TAURI__;
  let received = false;
  async function start() {
    await api?.event?.listen("ui-language-changed", ({ payload }) => {
      received = true;
      apply(payload);
    });
    const initial = await api?.core?.invoke("get_ui_language");
    if (!received) apply(initial);
  }
  start().catch(console.error);
})();
const t = globalThis.flowLocale.t;
