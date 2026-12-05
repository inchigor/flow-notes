(() => {
  const MAX_TAG_LENGTH = 64;
  const TAG_PATTERN = /(^|[\s([{«„"'])#([\p{L}\p{N}_](?:[\p{L}\p{N}_-]*[\p{L}\p{N}_])?)/gu;
  const ACTIVE_PATTERN = /(^|[\s([{«„"'])#([\p{L}\p{N}_-]*)$/u;

  function normalize(value) {
    return value.toLowerCase();
  }

  function findTags(text) {
    if (!text) return [];
    const tags = [];
    for (const match of text.matchAll(TAG_PATTERN)) {
      const label = match[2];
      if (label.length > MAX_TAG_LENGTH) continue;
      const start = match.index + match[1].length;
      tags.push({
        start,
        end: start + label.length + 1,
        label,
        key: normalize(label),
      });
    }
    return tags;
  }

  function collectTags(notes) {
    const tags = new Map();
    for (const note of notes) {
      const seen = new Set();
      for (const tag of findTags(note.text || "")) {
        if (seen.has(tag.key)) continue;
        seen.add(tag.key);
        const existing = tags.get(tag.key);
        if (existing) {
          existing.count += 1;
        } else {
          tags.set(tag.key, { key: tag.key, label: tag.label, count: 1 });
        }
      }
    }
    return [...tags.values()].sort((left, right) => {
      if (left.key < right.key) return -1;
      if (left.key > right.key) return 1;
      return 0;
    });
  }

  function activeToken(text, caret) {
    if (!text || caret < 0 || caret > text.length) return null;
    const match = text.slice(0, caret).match(ACTIVE_PATTERN);
    if (!match) return null;
    const query = match[2];
    if (query.length > MAX_TAG_LENGTH) return null;
    const start = caret - query.length - 1;
    return { start, end: caret, query };
  }

  function suggestions(text, caret, tags, limit = 5) {
    const token = activeToken(text, caret);
    if (!token) return { token: null, items: [] };
    const query = normalize(token.query);
    return {
      token,
      items: tags
        .filter((tag) => tag.key.startsWith(query))
        .slice(0, limit),
    };
  }

  function insert(text, token, label) {
    if (!token) return { text, caret: text.length };
    const suffix = text.slice(token.end);
    const trailing = token.end >= text.length ? " " : "";
    const nextText = `${text.slice(0, token.start)}#${label}${trailing}${suffix}`;
    return { text: nextText, caret: token.start + label.length + 1 + trailing.length };
  }

  globalThis.flowTags = {
    activeToken,
    collectTags,
    findTags,
    insert,
    normalize,
    suggestions,
  };
})();
