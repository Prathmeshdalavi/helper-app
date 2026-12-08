// Looks up this project's dependencies in the public OSV vulnerability database (api.osv.dev).
// Only package names and versions are sent. Nothing is installed or changed.
//
//   backend\mvnw.cmd -f backend\pom.xml dependency:list -DoutputFile=target/deps.txt
//   node scripts/dependency-scan.mjs
//
// The apps' lockfiles are read too (read only). Exits 1 when a backend runtime package is affected.
import { existsSync, readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = join(dirname(fileURLToPath(import.meta.url)), '..');
const sets = [];

const maven = join(root, 'backend/target/deps.txt');
if (!existsSync(maven)) {
  console.error('Run "mvnw dependency:list -DoutputFile=target/deps.txt" in backend first.');
  process.exit(2);
}
const jars = [...readFileSync(maven, 'utf8').matchAll(/^\s+([\w.\-]+):([\w.\-]+):[\w\-]+(?::[\w\-]+)?:([\w.\-]+):(compile|runtime|test|provided)/gm)]
  .map(([, group, artifact, version, scope]) => ({ ecosystem: 'Maven', name: `${group}:${artifact}`, version, scope }));
sets.push(['backend (shipped)', jars.filter((j) => j.scope === 'compile' || j.scope === 'runtime')]);
sets.push(['backend (build and test only)', jars.filter((j) => j.scope === 'test' || j.scope === 'provided')]);

for (const app of ['customer_app', 'worker_app']) {
  const lock = join(root, 'mobile', app, 'pubspec.lock');
  if (!existsSync(lock)) continue;
  const list = [];
  let name = null;
  for (const line of readFileSync(lock, 'utf8').split(/\r?\n/)) {
    const pkg = line.match(/^ {2}([\w]+):$/);
    if (pkg) name = pkg[1];
    const version = line.match(/^ {4}version: "(.+)"$/);
    if (version && name) list.push({ ecosystem: 'Pub', name, version: version[1] });
  }
  sets.push([app, list]);
}

const web = join(root, 'admin-web/package-lock.json');
if (existsSync(web)) {
  const packages = JSON.parse(readFileSync(web, 'utf8')).packages ?? {};
  sets.push(['admin-web', Object.entries(packages).filter(([path]) => path.includes('node_modules/'))
    .map(([path, p]) => ({ ecosystem: 'npm', name: path.split('node_modules/').pop(), version: p.version }))
    .filter((p) => p.version)]);
}

async function post(url, body) {
  const res = await fetch(url, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) });
  if (!res.ok) throw new Error(`${url} answered ${res.status}`);
  return res.json();
}

let shippedAffected = 0;
for (const [label, packages] of sets) {
  const found = [];
  for (let i = 0; i < packages.length; i += 500) {
    const chunk = packages.slice(i, i + 500);
    const { results } = await post('https://api.osv.dev/v1/querybatch', {
      queries: chunk.map((p) => ({ package: { ecosystem: p.ecosystem, name: p.name }, version: p.version })),
    });
    results.forEach((r, n) => r.vulns && found.push([chunk[n], r.vulns.map((v) => v.id)]));
  }
  console.log(`\n${label}: ${packages.length} packages checked, ${found.length} with advisories`);
  for (const [p, ids] of found) {
    console.log(`  ${p.name} ${p.version}`);
    for (const id of ids) {
      const v = await (await fetch(`https://api.osv.dev/v1/vulns/${id}`)).json();
      const fixed = [...new Set((v.affected ?? []).filter((a) => a.package?.name === p.name)
        .flatMap((a) => a.ranges ?? []).flatMap((r) => r.events ?? []).map((e) => e.fixed).filter(Boolean))];
      console.log(`    ${id} [${v.database_specific?.severity ?? 'severity not stated'}] ${v.summary ?? ''}`
        + (fixed.length ? ` | fixed in ${fixed.join(', ')}` : ''));
    }
  }
  if (label === 'backend (shipped)') shippedAffected = found.length;
}
process.exit(shippedAffected ? 1 : 0);
