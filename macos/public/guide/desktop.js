if (window.__TAURI__) {
  const back = document.querySelector("#settingsBack");
  const localize = () => {
    const russian = location.hash === "#ru";
    document.documentElement.lang = russian ? "ru" : "en";
    back.textContent = russian ? "← Настройки" : "← Settings";
  };
  back.hidden = false;
  window.addEventListener("hashchange", localize);
  localize();
}
