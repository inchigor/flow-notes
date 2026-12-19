(() => {
  const MARKER = "- [ ] ";
  const LINE_PATTERN = /^([ \t]*)(?:-[ \t]+)?\[([ xX])\](?:[ \t]+(.*))?$/;

  function parseLine(line) {
    const match = line.match(LINE_PATTERN);
    if (!match) return null;
    const markerStart = match[0].indexOf("[");
    const content = match[3] ?? "";
    return {
      checked: match[2].toLowerCase() === "x",
      markerStart,
      markerIndex: markerStart + 1,
      contentStart: line.length - content.length,
      content: "",
    };
  }

  function splitLines(text) {
    const result = [];
    let start = 0;
    let inFence = false;
    while (true) {
      const newline = text.indexOf("\n", start);
      const contentEnd = newline < 0 ? text.length : (newline > start && text[newline - 1] === "\r" ? newline - 1 : newline);
      const separatorEnd = newline < 0 ? text.length : newline + 1;
      const lineText = text.slice(start, contentEnd);
      const isFence = lineText.trimStart().startsWith("```");
      if (isFence) inFence = !inFence;
      result.push({
        start,
        contentEnd,
        separatorEnd,
        text: lineText,
        item: isFence || inFence ? null : parseLine(lineText),
      });
      if (newline < 0) break;
      start = separatorEnd;
      if (start > text.length) break;
      if (start === text.length) {
        result.push({ start, contentEnd: start, separatorEnd: start, text: "", item: null });
        break;
      }
    }
    return result;
  }

  function findItems(text) {
    if (!text) return [];
    return splitLines(text)
      .filter((line) => line.item)
      .map((line) => ({
        lineStart: line.start,
        lineEnd: line.contentEnd,
        separatorEnd: line.separatorEnd,
        markerStart: line.start + line.item.markerStart,
        markerIndex: line.start + line.item.markerIndex,
        contentStart: line.start + line.item.contentStart,
        contentEnd: line.contentEnd,
        checked: line.item.checked,
        text: text.slice(line.start + line.item.contentStart, line.contentEnd),
      }));
  }

  function progress(text) {
    const items = findItems(text);
    if (!items.length) return null;
    return { done: items.filter((item) => item.checked).length, total: items.length };
  }

  function toggle(text, item) {
    const markerStart = typeof item === "number" ? item : item?.markerStart;
    if (markerStart == null) return null;
    const current = findItems(text).find((candidate) => candidate.markerStart === markerStart);
    if (!current) return null;
    const replacement = current.checked ? " " : "x";
    return `${text.slice(0, current.markerIndex)}${replacement}${text.slice(current.markerIndex + 1)}`;
  }

  function insertAtCaret(text, start, end = start) {
    const from = Math.max(0, Math.min(start, text.length));
    const to = Math.max(from, Math.min(end, text.length));
    const inserted = from === 0 || text[from - 1] === "\n" ? MARKER : `\n${MARKER}`;
    return {
      text: `${text.slice(0, from)}${inserted}${text.slice(to)}`,
      caret: from + inserted.length,
    };
  }

  function lineAt(text, position) {
    const lines = splitLines(text);
    return lines.find((line) => position <= line.contentEnd) || lines[lines.length - 1];
  }

  function continueOnEnter(text, start, end = start) {
    const line = lineAt(text, start);
    if (!line?.item) return null;
    const content = text.slice(line.start + line.item.contentStart, line.contentEnd);
    if (!content.trim()) {
      const removeStart = line.start > 0
        ? (line.start >= 2 && text[line.start - 2] === "\r" ? line.start - 2 : line.start - 1)
        : 0;
      const removeEnd = line.start === 0 && line.contentEnd < text.length
        ? line.separatorEnd
        : line.contentEnd;
      return {
        text: `${text.slice(0, removeStart)}${text.slice(removeEnd)}`,
        caret: removeStart,
      };
    }
    const indent = line.text.match(/^[ \t]*/u)?.[0] ?? "";
    const inserted = `\n${indent}${MARKER}`;
    const from = Math.max(0, Math.min(start, text.length));
    const to = Math.max(from, Math.min(end, text.length));
    return {
      text: `${text.slice(0, from)}${inserted}${text.slice(to)}`,
      caret: from + inserted.length,
    };
  }

  function pruneEmpty(text) {
    if (!text) return text;
    const lines = splitLines(text);
    const kept = lines.filter((line) => !(line.item && !text.slice(line.start + line.item.contentStart, line.contentEnd).trim()));
    if (kept.length === lines.length) return text;
    let result = "";
    kept.forEach((line, index) => {
      result += text.slice(line.start, line.contentEnd);
      if (index < kept.length - 1) result += text.slice(line.contentEnd, line.separatorEnd) || "\n";
    });
    return result;
  }

  function wordText(text) {
    if (!text) return text;
    return splitLines(text)
      .map((line) => line.item ? text.slice(line.start + line.item.contentStart, line.contentEnd) : line.text)
      .join("\n");
  }

  globalThis.flowChecklists = {
    continueOnEnter,
    findItems,
    insertAtCaret,
    lines: splitLines,
    parseLine,
    progress,
    pruneEmpty,
    toggle,
    wordText,
  };
})();
