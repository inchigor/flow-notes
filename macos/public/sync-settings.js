(() => {
  const panel = document.querySelector("#syncSettings");
  const element = (id) => panel.querySelector(`#${id}`);
  const statusText = element("syncStatus");
  const joinForm = element("syncJoinForm");
  const joinKey = element("syncJoinKey");
  const recovery = element("syncKey");
  let status = { linked: false, enabled: false };
  let busy = false;

  function hideKey() {
    recovery.textContent = "";
    element("syncKeyBox").hidden = true;
    element("syncReveal").textContent = t("Show recovery key");
  }

  function render(error = null) {
    element("syncUnlinked").hidden = status.linked;
    element("syncLinked").hidden = !status.linked;
    element("syncNow").hidden = !status.enabled;
    element("syncToggle").textContent = status.enabled ? t("Pause sync") : t("Resume sync");
    const state = status.enabled ? t("Automatic sync is on.") : status.linked ? t("Sync is paused.") : t("Sync is off.");
    const last = status.lastSuccess ? " " + t("Last successful sync: {date}.", { date: flowLocale.date(status.lastSuccess, { dateStyle: "medium", timeStyle: "short" }) }) : "";
    const problem = error || status.error;
    element("syncReveal").textContent = t(element("syncKeyBox").hidden ? "Show recovery key" : "Hide recovery key");
    statusText.textContent = busy ? t("Sync in progress…") : (problem ? flowLocale.errorText(problem, "Sync could not finish.") : state + last);
    statusText.classList.toggle("error", Boolean(problem) && !busy);
    for (const button of panel.querySelectorAll("button")) {
      button.disabled = busy;
    }
  }

  async function load() {
    status = await invokeTauri("sync_status");
  }

  async function action(run) {
    if (busy) return;
    busy = true;
    render();
    let error = null;
    try {
      await run();
    } catch (failure) {
      error = String(failure);
    } finally {
      try {
        await load();
      } catch {
        error ||= "Could not read the sync status.";
      }
      busy = false;
      render(error);
    }
  }

  element("syncCreate").addEventListener("click", () => action(() => invokeTauri("sync_setup", { mode: "new" })));
  element("syncJoin").addEventListener("click", () => {
    joinForm.hidden = false;
    joinKey.focus();
  });
  element("syncJoinCancel").addEventListener("click", () => {
    joinKey.value = "";
    joinForm.hidden = true;
  });
  element("syncJoinConfirm").addEventListener("click", () => {
    const key = joinKey.value.trim();
    if (!key) return;
    joinKey.value = "";
    joinForm.hidden = true;
    action(() => invokeTauri("sync_setup", { mode: "join", key }));
  });
  element("syncToggle").addEventListener("click", () => action(() => (
    invokeTauri("sync_set_enabled", { enabled: !status.enabled })
  )));
  element("syncNow").addEventListener("click", () => action(() => invokeTauri("sync_now")));
  element("syncReconnect").addEventListener("click", () => action(() => invokeTauri("sync_setup", { mode: "reconnect" })));
  element("syncReveal").addEventListener("click", () => {
    if (!element("syncKeyBox").hidden) {
      hideKey();
      return;
    }
    action(async () => {
      recovery.textContent = await invokeTauri("sync_recovery_key");
      element("syncKeyBox").hidden = false;
      element("syncReveal").textContent = t("Hide recovery key");
    });
  });
  window.addEventListener("blur", hideKey);
  window.__TAURI__?.event?.listen("sync-status-changed", () => {
    if (!busy) load().then(() => render()).catch(() => render("Could not read the sync status."));
  });
  window.addEventListener("flow-language", () => render());
  action(async () => {});
})();
