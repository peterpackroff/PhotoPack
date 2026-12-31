#!/usr/bin/env node
// Automatisk versionsnummer ved hver deploy (Peter 2026-12-31): 2.0, 2.01, 2.0111, 2.0112 …
//
//   node scripts/tag-release.mjs [sha]    skriver versionen for commit'et og gemmer den som tag på GitHub
//   node scripts/tag-release.mjs --test   tjekker talrækken
//
// Samme commit får samme nummer (web, Android og iPhone). Hovedversionen står i version.json
// og hæves kun, når Peter siger til. Intet andet hæves i hånden. Ingen workflow starter på `v*`.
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
  for (let n = 0; n < 300; n++) if (indexOf(2, versionAt(2, n)) !== n) throw new Error(`forkert nummer ${n}`);
  console.log("Talrækken er rigtig.");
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
    // Afvises, hvis en anden deploy har taget nummeret imens; så prøves det næste.
    git("push", "origin", `${sha}:refs/tags/v${version}`);
    console.log(version);
    process.exit(0);
  } catch {
    console.error(`Kunne ikke gemme v${version}, prøver igen …`);
  }
}
console.error("Kunne ikke tildele et versionsnummer.");
process.exit(1);
