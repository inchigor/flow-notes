(() => {
  const CACHE_KEY = "flow-notes:theme";
  const allowed = new Set(["system", "light", "dark"]);
  const media = matchMedia("(prefers-color-scheme: dark)");
  let preference = "system";
  let started = false;

  function normalize(value) {
    return allowed.has(value) ? value : "system";
  }

  function effective(value = preference) {
    return normalize(value) === "system"
      ? (media.matches ? "dark" : "light")
      : normalize(value);
  }

  function getInvoke() {
    return globalThis.__TAURI__?.core?.invoke || null;
  }

  function getListen() {
    return globalThis.__TAURI__?.event?.listen || null;
  }

  function apply(value, { persist = true } = {}) {
    preference = normalize(value);
    const theme = effective(preference);
    document.documentElement.dataset.theme = theme;
    document.documentElement.style.colorScheme = theme;
    if (persist) localStorage.setItem(CACHE_KEY, preference);
    window.dispatchEvent(new CustomEvent("flow-theme", {
      detail: { preference, effective: theme },
    }));
    return theme;
  }

  async function load() {
    const invoke = getInvoke();
    if (!invoke) {
      apply(localStorage.getItem(CACHE_KEY) || "system", { persist: false });
      return effective();
    }
    try {
      const settings = await invoke("get_settings");
      return apply(settings.theme || "system");
    } catch (error) {
      console.error(error);
      return apply(localStorage.getItem(CACHE_KEY) || "system", { persist: false });
    }
  }

  async function set(value) {
    const next = normalize(value);
    const invoke = getInvoke();
    if (!invoke) {
      return apply(next);
    }
    const saved = await invoke("set_theme", { theme: next });
    apply(saved);
    return saved;
  }

  async function start() {
    if (started) return;
    started = true;
    media.addEventListener("change", () => {
      if (preference === "system") apply("system", { persist: false });
    });
    const listen = getListen();
    if (listen) {
      await listen("theme-changed", ({ payload }) => apply(payload));
    }
    await load();
  }

  globalThis.flowTheme = {
    apply,
    effective,
    load,
    set,
    start,
    preference: () => preference,
  };
})();
