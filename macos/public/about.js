(() => {
  const repository = "https://github.com/inchigor/flow-notes";
  const website = "https://inchigor.com/flow-notes/";
  const links = {
    site: website,
    source: repository,
    changes: repository + "/blob/main/docs/macos/CHANGELOG.md",
    issues: repository + "/issues/new",
    privacy: website + "privacy/",
    license: repository + "/blob/main/LICENSE",
    star: repository,
    support: "https://inchigor.com/support/",
  };
  const versionLabel = document.querySelector("#aboutVersion");
  const guide = document.querySelector("#aboutGuide");
  const check = document.querySelector("#aboutCheck");
  const release = document.querySelector("#aboutRelease");
  const status = document.querySelector("#aboutStatus");
  let version;
  let tag;
  let statusKey;

  function render() {
    guide.hash = flowLocale.locale() === "ru-RU" ? "ru" : "en";
    versionLabel.textContent = version ? t("Version {version}", { version }) : "";
    status.hidden = !statusKey;
    status.textContent = statusKey ? t(statusKey, { version: tag?.slice("macos-v".length) }) : "";
    release.hidden = !tag;
  }

  async function open(url) {
    try {
      await invokeTauri("open_note_url", { url });
    } catch {
      statusKey = "Could not open link.";
      render();
    }
  }

  for (const button of document.querySelectorAll("[data-about-link]")) {
    button.addEventListener("click", () => open(links[button.dataset.aboutLink]));
  }
  release.addEventListener("click", () => {
    if (tag) open(repository + "/releases/tag/" + tag);
  });
  check.addEventListener("click", async () => {
    check.disabled = true;
    tag = null;
    statusKey = "Checking for updates…";
    render();
    try {
      tag = await invokeTauri("check_for_updates");
      statusKey = tag ? "Version {version} is available." : "No newer version found.";
    } catch {
      statusKey = "Could not check for updates.";
    } finally {
      check.disabled = false;
      render();
    }
  });
  window.addEventListener("flow-language", render);
  invokeTauri("get_app_version").then((value) => {
    version = value;
    render();
  }).catch(console.error);
  render();
})();
