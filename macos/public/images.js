(() => {
  const maxBytes = 24 * 1024 * 1024;
  const invoke = (command, args) => window.__TAURI__.core.invoke(command, args);

  async function saveFile(file, caption) {
    if (!file || file.size === 0 || file.size > maxBytes) throw new Error("Invalid image size");
    const text = new TextEncoder().encode(caption);
    const packet = new Uint8Array(4 + text.length + file.size);
    new DataView(packet.buffer).setUint32(0, text.length);
    packet.set(text, 4);
    packet.set(new Uint8Array(await file.arrayBuffer()), 4 + text.length);
    return invoke("create_image_note", packet);
  }

  function composer({ area, input, button, onBusy, onSaved, onError, enabled }) {
    let busy = false;

    async function save(image) {
      if (busy || !enabled()) return;
      const draft = input.value;
      busy = true;
      button.disabled = true;
      onBusy(true);
      try {
        const note = await image((globalThis.flowChecklists?.pruneEmpty(draft) ?? draft).trim());
        if (note) await onSaved(note, draft);
      } catch {
        onError();
      } finally {
        busy = false;
        button.disabled = false;
        onBusy(false);
      }
    }

    button.addEventListener("click", () => save((text) => invoke("pick_image_note", { text })));
    document.addEventListener("paste", (event) => {
      if (!enabled()) return;
      const data = event.clipboardData;
      const image = [...(data?.files ?? [])].find((file) => file.type.startsWith("image/"));
      if (image) {
        event.preventDefault();
        save((text) => saveFile(image, text));
      } else if (!data?.getData("text/plain") && !data?.getData("text/html")) {
        save((text) => invoke("paste_image_note", { text }));
      }
    });

    document.addEventListener("dragover", (event) => {
      if (!event.dataTransfer?.types.includes("Files")) return;
      event.preventDefault();
      event.dataTransfer.dropEffect = enabled() && !busy ? "copy" : "none";
      area.classList.toggle("image-drop", enabled() && !busy);
    });
    document.addEventListener("dragleave", (event) => {
      if (!event.relatedTarget) area.classList.remove("image-drop");
    });
    document.addEventListener("drop", (event) => {
      area.classList.remove("image-drop");
      const files = event.dataTransfer?.files;
      if (!files?.length) return;
      event.preventDefault();
      const image = [...files].find((file) => file.type.startsWith("image/")) ?? files[0];
      save((text) => saveFile(image, text));
    });
  }

  async function load(id, full) {
    const bytes = await invoke("note_image", { id, full });
    return URL.createObjectURL(new Blob([new Uint8Array(bytes)]));
  }

  function timelineImages(timeline) {
    const visible = new Map();
    function release(entry) {
      entry.revision += 1;
      if (entry.url) URL.revokeObjectURL(entry.url);
      entry.url = null;
      entry.image.removeAttribute("src");
      entry.image.hidden = true;
    }
    const observer = new IntersectionObserver((changes) => {
      for (const change of changes) {
        const entry = visible.get(change.target);
        if (!entry) continue;
        if (!change.isIntersecting) {
          release(entry);
          continue;
        }
        if (entry.url) continue;
        const revision = ++entry.revision;
        load(entry.id, false).then((url) => {
          if (entry.revision !== revision) {
            URL.revokeObjectURL(url);
            return;
          }
          entry.url = url;
          entry.image.src = url;
          entry.image.hidden = false;
        }).catch(() => {
          if (entry.revision === revision) change.target.title = t("Could not open this image");
        });
      }
    }, { root: timeline, rootMargin: "160px 0px" });
    return {
      add(id, element, image) {
        visible.set(element, { id, image, url: null, revision: 0 });
        observer.observe(element);
      },
      reset() {
        observer.disconnect();
        for (const entry of visible.values()) release(entry);
        visible.clear();
      },
    };
  }

  function viewer(dialog) {
    const image = dialog.querySelector("img");
    const status = dialog.querySelector("[role=status]");
    const frame = dialog.querySelector(".image-frame");
    const zoom = dialog.querySelector("[data-image-zoom]");
    let revision = 0;
    let url = null;

    zoom.addEventListener("click", () => {
      const active = frame.classList.toggle("zoomed");
      zoom.setAttribute("aria-pressed", String(active));
    });
    dialog.addEventListener("close", () => {
      revision += 1;
      image.removeAttribute("src");
      if (url) URL.revokeObjectURL(url);
      url = null;
    });
    dialog.addEventListener("click", (event) => {
      if (event.target === dialog) dialog.close();
    });

    return async (id) => {
      if (dialog.open) return;
      const current = ++revision;
      image.hidden = true;
      status.textContent = t("Loading image…");
      zoom.disabled = true;
      zoom.setAttribute("aria-pressed", "false");
      frame.classList.remove("zoomed");
      dialog.showModal();
      try {
        const next = await load(id, true);
        if (!dialog.open || revision !== current) {
          URL.revokeObjectURL(next);
          return;
        }
        url = next;
        image.src = url;
        await image.decode();
        if (revision !== current) return;
        image.hidden = false;
        zoom.disabled = false;
        status.textContent = "";
      } catch {
        if (revision === current && dialog.open) status.textContent = t("Could not open this image");
      }
    };
  }

  globalThis.flowImages = { composer, timelineImages, viewer };
})();
