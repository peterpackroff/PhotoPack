#!/usr/bin/env node
// The version number of a release: 2.0, 2.01, 2.0111, 2.0112, 2.0113 ... (never 2.02 or 2.001).
//
//   node scripts/tag-release.mjs [sha]    prints the version of the commit and keeps it as the tag v<version> on origin
//   node scripts/tag-release.mjs --test   checks the series
//
// The same commit gets the same number (server, web, Android and iPhone). The major number is in version.json and is
// raised only when the owner says so. The release workflows run this by themselves.
import { execFileSync } from "node:child_process";
import { readFileSync } from "node:fs";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const ROOT = resolve(dirname(fileURLToPath(import.meta.url)), "..");
const git = (...a) => execFileSync("git", a, { cwd: ROOT, encoding: "utf8", stdio: ["ignore", "pipe", "inherit"] }).trim();

const versionAt = (major, n) => (n === 0 ? `${major}.0` : n === 1 ? `${major}.01` : `${major}.01${n + 9}`);
function indexOf(major, version) {
  if (version === `${major}.0`) return 0;
  if (version === `${major}.01`) return 1;
  const m = version.match(new RegExp(`^${major}\\.01([1-9]\\d+)$`));
  return m && Number(m[1]) >= 11 ? Number(m[1]) - 9 : -1;
}

if (process.argv.includes("--test")) {
  const series = [0, 1, 2, 3, 91].map((n) => versionAt(2, n));
  if (series.join() !== "2.0,2.01,2.0111,2.0112,2.01100") throw new Error(series.join());
  for (let n = 0; n < 300; n++) if (indexOf(2, versionAt(2, n)) !== n) throw new Error(`wrong number ${n}`);
  console.log("The series is right.");
  process.exit(0);
}

const major = parseInt(JSON.parse(readFileSync(join(ROOT, "version.json"), "utf8")).version, 10);
const sha = git("rev-parse", "--verify", `${process.argv[2] ?? "HEAD"}^{commit}`);

for (let attempt = 0; attempt < 5; attempt++) {
  const tags = git("ls-remote", "--tags", "origin", "refs/tags/v*")
    .split("\n")
    .filter(Boolean)
    .map((line) => line.split("\t"))
    .map(([commit, ref]) => ({ commit, n: indexOf(major, ref.replace("refs/tags/v", "").replace("^{}", "")) }))
    .filter((t) => t.n >= 0);
  const same = tags.find((t) => t.commit === sha);
  const version = versionAt(major, same ? same.n : Math.max(-1, ...tags.map((t) => t.n)) + 1);
  if (same) {
    console.log(version);
    process.exit(0);
  }
  try {
    // Refused if another release took the number meanwhile; then the next one is tried.
    git("push", "origin", `${sha}:refs/tags/v${version}`);
    console.log(version);
    process.exit(0);
  } catch {
    console.error(`Could not save v${version}, trying again`);
  }
}
console.error("Could not give a version number.");
process.exit(1);
