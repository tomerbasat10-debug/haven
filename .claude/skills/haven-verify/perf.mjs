// One fixed measurement of Haven, about 45 s, saved and compared with the previous run on the same kind of device.
// Usage: node .claude/skills/haven-verify/perf.mjs <serial> [note]
// Results go to ../perf/haven-verify (outside the repo). Nothing else may drive or record the device meanwhile.
import { execSync } from "node:child_process";
import { mkdirSync, readdirSync, readFileSync, writeFileSync } from "node:fs";
import { join } from "node:path";

const [serial, note = ""] = process.argv.slice(2);
if (!serial) throw new Error("usage: perf.mjs <serial> [note]");
const PKG = "app.haven.tv";
const FLAGS = `--platform android --target tv --serial ${serial} --session haven`;
const run = (c) => execSync(c, { encoding: "utf8", stdio: ["ignore", "pipe", "pipe"] });
const ad = (c) => run(`agent-device ${c} ${FLAGS}`);
const json = (c) => JSON.parse(ad(`${c} --json`)).data;
const adb = (c) => run(`adb -s ${serial} ${c}`).trim();
const rest = (ms) => new Promise((r) => setTimeout(r, ms));
const median = (a) => [...a].sort((x, y) => x - y)[Math.floor(a.length / 2)];

const cold = [];
for (let i = 0; i < 5; i++) {
  adb(`shell am force-stop ${PKG}`);
  await rest(700);
  cold.push(Number(/TotalTime:\s*(\d+)/.exec(adb(`shell am start -W -n ${PKG}/.MainActivity`))?.[1]));
}
await rest(12000);
ad(`open ${PKG} --activity ${PKG}/.MainActivity`);
const mem = json("perf memory sample").metrics.memory;
adb(`shell dumpsys gfxinfo ${PKG} reset`);
for (const k of [..."rrrrrrrrllllllll"]) ad(`tv-remote press ${k === "r" ? "right" : "left"}`);
const fps = json("perf frames").metrics.fps;
if (!mem.available || !fps.available) throw new Error("perf not available: " + JSON.stringify({ mem, fps }));

const pkgInfo = adb(`shell dumpsys package ${PKG}`);
const now = {
  at: new Date().toISOString(), note,
  commit: run("git rev-parse --short HEAD").trim() + (run("git status --porcelain -- app phone").trim() ? "+changes" : ""),
  device: serial.startsWith("emulator-") ? "emulator" : "tv",
  model: adb("shell getprop ro.product.model"),
  build: /flags=\[[^\]]*DEBUGGABLE/.test(pkgInfo) ? "debug" : "release",
  coldStartMs: median(cold), pssMb: +(mem.totalPssKb / 1024).toFixed(1),
  frames: fps.totalFrameCount, droppedPct: fps.droppedFramePercent,
  worstFrameMs: Math.max(0, ...(fps.worstWindows ?? []).map((w) => w.worstFrameMs)),
};
const dir = join("..", "perf", "haven-verify");
mkdirSync(dir, { recursive: true });
const before = readdirSync(dir).filter((f) => f.endsWith(".json")).sort()
  .map((f) => JSON.parse(readFileSync(join(dir, f), "utf8")))
  .filter((r) => r.model === now.model && r.build === now.build).pop();
writeFileSync(join(dir, now.at.replace(/[:.]/g, "-") + ".json"), JSON.stringify(now, null, 2));

console.log(`${now.model}, ${now.build} build, ${now.commit}; cold starts: ${cold.join(" ")}`);
console.log(before ? `previous: ${before.at} ${before.commit} ${before.note}` : "previous: none, this is the baseline");
for (const k of ["coldStartMs", "pssMb", "frames", "droppedPct", "worstFrameMs"]) console.log(`${k.padEnd(13)} ${now[k]}${before ? `  (was ${before[k]})` : ""}`);
if (now.device === "emulator") console.log("EMULATOR numbers: only comparable with other emulator runs, not with the TV box.");
