(() => {
  const key = "flow-notes:theme";
  const preference = localStorage.getItem(key);
  const dark = preference === "dark"
    || (preference !== "light" && matchMedia("(prefers-color-scheme: dark)").matches);
  document.documentElement.dataset.theme = dark ? "dark" : "light";
})();
