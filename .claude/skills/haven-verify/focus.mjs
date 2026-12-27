// Says which element Haven draws as focused, from `agent-device snapshot --json` on stdin (or a file argument).
// Haven's Dock, top bar, settings and grid are each ONE focusable view that paints its own highlight, so
// Android's `focused` flag stops at the container. The highlighted child is scaled up; this finds it by size.
// Prints one line: FOCUS zone=<zone> item="<label>" how=<flag|label|scale|unknown>. "unknown" = look at a screenshot.
import { readFileSync } from "node:fs";

const parsed = JSON.parse(readFileSync(process.argv[2] ?? 0, "utf8"));
const nodes = (parsed.data ?? parsed).nodes ?? [];
const byIndex = new Map(nodes.map((n) => [n.index, n]));
const kids = (n) => nodes.filter((m) => m.parentIndex === n.index);
const under = (n) => kids(n).flatMap((k) => [k, ...under(k)]);
const type = (n) => (n.type ?? "").split(".").pop();
const text = (n) => (n.label ?? "").trim();
const say = (zone, item, how) => {
  console.log(`FOCUS zone=${zone} item="${item}" how=${how}`);
  process.exit(how === "unknown" ? 2 : 0);
};

const pkg = nodes.find((n) => n.bundleId)?.bundleId ?? "?";
const f = nodes.filter((n) => n.focused).pop();
// Top bar: a highlighted button grows 8%, but its own bounds are clipped to the bar; its 36 px icon shows it (at 1080p).
if (pkg === "app.haven.tv" && f && f.rect.y < 100 && f.rect.height < 200) {
  const big = under(f).filter((n) => type(n) === "ImageView" && n.rect.width >= 38 && text(byIndex.get(n.parentIndex) ?? {}));
  if (big.length === 1) say("topbar", text(byIndex.get(big[0].parentIndex)), "scale");
  say("topbar", "", "unknown");
}
if (!f) say(pkg, "", "unknown");
if (pkg !== "app.haven.tv") say(pkg, text(f) || under(f).map(text).find(Boolean) || "", "flag");

const all = under(f);
const scroll = all.find((n) => type(n) === "ScrollView");
const texts = all.filter((n) => type(n) === "TextView" && text(n));

// Settings: rows share one width; the highlighted row is 3% wider.
if (scroll && f.rect.width > 1000 && texts.some((t) => t.parentIndex !== scroll.index)) {
  const rows = [];
  for (const n of under(scroll).filter((n) => n.rect.width > 0).sort((a, b) => a.rect.y - b.rect.y)) {
    const mid = n.rect.y + n.rect.height / 2;
    let r = rows.find((r) => Math.abs(r.mid - mid) < 30);
    if (!r) rows.push((r = { mid, l: Infinity, r: -Infinity, t: [] }));
    r.l = Math.min(r.l, n.rect.x);
    r.r = Math.max(r.r, n.rect.x + n.rect.width);
    if (text(n)) r.t.push(n);
  }
  const wide = rows.map((r) => ({ ...r, w: r.r - r.l })).sort((a, b) => b.w - a.w);
  const label = (r) => r.t.sort((a, b) => b.rect.width - a.rect.width).map(text).join(" | ");
  const title = text(texts.find((t) => t.parentIndex !== scroll.index));
  if (wide.length === 1 || (wide.length > 1 && wide[0].w - wide[1].w >= 6)) say(`settings/${title}`, label(wide[0]), "scale");
  say(`settings/${title}`, "", "unknown");
}

// Dock: only the focused tile's name is opaque, so only that one is in the tree.
if (texts.length === 1 && f.rect.y > 700) say("dock", text(texts[0]), "label");

// More apps: the enlarged icon is the focused tile, and only its name is opaque.
if (scroll) {
  const tiles = kids(scroll).filter((n) => type(n) === "ImageView").sort((a, b) => a.index - b.index);
  const big = tiles.filter((n) => n.rect.width >= 120);
  if (big.length === 1) say("grid", `${texts.length === 1 ? text(texts[0]) + ", " : ""}tile ${tiles.indexOf(big[0]) + 1} of ${tiles.length}`, "scale");
  say("grid", "", "unknown");
}
say("other", texts.map(text).slice(0, 12).join(", "), "unknown");
