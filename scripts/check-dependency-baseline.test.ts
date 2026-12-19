import assert from "node:assert/strict";
import { execFileSync, spawnSync } from "node:child_process";
import { mkdirSync, mkdtempSync, rmSync, symlinkSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { test } from "node:test";

import {
	BASELINE_FILE,
	compare,
	countLockfile,
	lockedNames,
	lockfiles,
	measure,
	render,
	RETIRED_FILE,
	retiredInLockfiles,
} from "./check-dependency-baseline.ts";
import { environmentForGitFixture } from "./lib/git-environment.ts";
import { CAPTURE_LIMIT_BYTES, repositoryCli } from "./lib/process.ts";
import { loadTasks } from "./lib/task-graph.ts";

const LOCKFILE = `---
lockfileVersion: '9.0'

importers:

  .:
    packageManagerDependencies:
      pnpm:
        specifier: 12.3.4
        version: 12.3.4

packages:

  pnpm@12.3.4:
    resolution: {integrity: sha512-x}

snapshots:

  pnpm@12.3.4: {}

---
lockfileVersion: '9.0'

importers:

  .:
    devDependencies:
      vite:
        specifier: npm:@voidzero-dev/vite-plus-core@1.3.0
        version: '@voidzero-dev/vite-plus-core@1.3.0'

  app:
    dependencies:
      react-dom:
        specifier: 19.0.0
        version: 19.0.0(react@19.0.0)
      shared:
        specifier: workspace:*
        version: link:../shared
    optionalDependencies:
      fsevents:
        specifier: 2.3.3
        version: 2.3.3
    devDependencies:
      tool:
        specifier: 1.0.0
        version: 1.0.0

  shared:
    dependencies:
      left-pad:
        specifier: 1.3.0
        version: 1.3.0
    devDependencies:
      tool:
        specifier: 1.0.0
        version: 1.0.0

packages:

  '@voidzero-dev/vite-plus-core@1.3.0':
    resolution: {integrity: sha512-a}
  fsevents@2.3.3:
    resolution: {integrity: sha512-b}
  left-pad@1.3.0:
    resolution: {integrity: sha512-g}
  react@19.0.0:
    resolution: {integrity: sha512-c}
  react-dom@19.0.0:
    resolution: {integrity: sha512-d}
  scheduler@0.25.0:
    resolution: {integrity: sha512-e}
  tool@1.0.0:
    resolution: {integrity: sha512-f}

snapshots:

  '@voidzero-dev/vite-plus-core@1.3.0': {}

  fsevents@2.3.3:
    optional: true

  left-pad@1.3.0: {}

  react@19.0.0: {}

  react-dom@19.0.0(react@19.0.0):
    dependencies:
      react: 19.0.0
      scheduler: 0.25.0

  scheduler@0.25.0: {}

  tool@1.0.0:
    dependencies:
      react-dom: 19.0.0(react@19.0.0)
`;

await test("counts direct and reachable packages per importer from the project resolution", () => {
	assert.deepEqual(countLockfile(LOCKFILE, "fixture"), {
		// The env document's pnpm counts on its own, so a new config dependency is visible.
		envPackages: 1,
		packages: 7,
		importers: {
			".": { direct: { prod: 0, dev: 1 }, transitive: { prod: 0, all: 1 } },
			// The link to `shared` reaches its production dependency, not its development one.
			app: { direct: { prod: 3, dev: 1 }, transitive: { prod: 5, all: 6 } },
			shared: { direct: { prod: 1, dev: 1 }, transitive: { prod: 1, all: 5 } },
		},
	});
});

await test("a lockfile with one document has no env packages", () => {
	const single = LOCKFILE.slice(LOCKFILE.indexOf("---", 3) + 4);
	assert.equal(countLockfile(single, "fixture").envPackages, 0);
	assert.equal(countLockfile(single, "fixture").packages, 7);
});

await test("a reference without a snapshot or a link without an importer fails rather than undercounting", () => {
	const broken = LOCKFILE.replace("  scheduler@0.25.0: {}\n", "");
	assert.throws(() => countLockfile(broken, "fixture"), /scheduler@0\.25\.0 is referenced/u);
	const unlinked = LOCKFILE.replace("version: link:../shared", "version: link:../missing");
	assert.throws(
		() => countLockfile(unlinked, "fixture"),
		/app links missing, which is not an importer/u,
	);
});

await test("a count above the baseline is a rise, below it a fall, and equal is neither", () => {
	const measured = { "a.yaml": countLockfile(LOCKFILE, "fixture") };
	assert.deepEqual(compare(JSON.parse(render(measured)), measured), { rises: [], falls: [] });

	const lower = structuredClone(measured);
	const { app: lowerApp } = lower["a.yaml"].importers;
	assert.ok(lowerApp);
	lowerApp.transitive.all = 3;
	assert.deepEqual(compare(lower, measured), {
		rises: ["a.yaml › importers › app › transitive › all: 3 → 6 (+3)"],
		falls: [],
	});

	const higher = structuredClone(measured);
	const { app: higherApp } = higher["a.yaml"].importers;
	assert.ok(higherApp);
	higherApp.transitive.all = 9;
	higher["a.yaml"].packages = 10;
	assert.deepEqual(compare(higher, measured), {
		rises: [],
		falls: [
			"a.yaml › importers › app › transitive › all: 9 → 6 (-3)",
			"a.yaml › packages: 10 → 7 (-3)",
		],
	});
});

await test("a lockfile the baseline does not name rises; one the lockfiles no longer have falls", () => {
	assert.deepEqual(compare({}, { "a.yaml": { envPackages: 0, packages: 1, importers: {} } }), {
		rises: ["a.yaml › envPackages: undefined → 0", "a.yaml › packages: undefined → 1"],
		falls: [],
	});
	assert.deepEqual(compare({ "a.yaml": { envPackages: 0, packages: 1, importers: {} } }, {}), {
		rises: [],
		falls: ["a.yaml › envPackages: 0 → undefined", "a.yaml › packages: 1 → undefined"],
	});
});

await test("the names a lockfile installs come from both documents, scoped and aliased ones resolved", () => {
	assert.deepEqual([...lockedNames(LOCKFILE, "fixture")].toSorted(), [
		"@voidzero-dev/vite-plus-core",
		"fsevents",
		"left-pad",
		"pnpm",
		"react",
		"react-dom",
		"scheduler",
		// `app` links the workspace package `shared` under that name.
		"shared",
		"tool",
	]);
});

const readFixture = () => LOCKFILE;

await test("a lockfile that installs a retired package fails, whatever the counts", () => {
	const files = ["pnpm-lock.yaml", "image/pnpm-lock.yaml"];
	assert.deepEqual(retiredInLockfiles({ "is-even": "Owned." }, readFixture, files), []);
	assert.deepEqual(
		retiredInLockfiles({ "left-pad": "String.prototype.padStart." }, readFixture, files),
		files.map((file) => `${file} installs left-pad, which is retired: String.prototype.padStart.`),
	);
	// The root importer declares `vite` as an alias of Vite+ core: the installed name is what counts.
	assert.equal(
		retiredInLockfiles({ "@voidzero-dev/vite-plus-core": "Aliased." }, readFixture, files).length,
		files.length,
	);
	assert.deepEqual(retiredInLockfiles({ vite: "Only an alias here." }, readFixture, files), []);
	// The env document's config dependencies run during an install, so they count too.
	assert.equal(retiredInLockfiles({ pnpm: "Env." }, readFixture, files).length, files.length);
});

await test("a retired package bundled inside another one, or linked from the workspace, still fails", () => {
	const bundled = LOCKFILE.replace(
		"  tool@1.0.0:\n    resolution: {integrity: sha512-f}\n",
		"  tool@1.0.0:\n    resolution: {integrity: sha512-f}\n    bundledDependencies:\n      - left-pad\n      - is-even\n",
	);
	assert.ok(lockedNames(bundled, "fixture").has("is-even"));
	assert.equal(retiredInLockfiles({ "is-even": "Bundled." }, () => bundled, ["a"]).length, 1);
	// `shared` satisfies `app`'s dependency through a workspace link, under the dependency's name.
	const linked = LOCKFILE.replace(
		"      shared:\n        specifier: workspace:*",
		"      is-odd:\n        specifier: ^1.0.0",
	);
	assert.ok(lockedNames(linked, "fixture").has("is-odd"));
	assert.equal(retiredInLockfiles({ "is-odd": "Linked." }, () => linked, ["a"]).length, 1);
});

await test("every pnpm lockfile in the checkout is found, a new nested one included", () => {
	const root = mkdtempSync(path.join(tmpdir(), "dependency-lockfiles-"));
	try {
		execFileSync("git", ["init", "--quiet"], { cwd: root, env: environmentForGitFixture() });
		mkdirSync(path.join(root, "tools/café"), { recursive: true });
		writeFileSync(path.join(root, "pnpm-lock.yaml"), "");
		writeFileSync(path.join(root, "tools/café/pnpm-lock.yaml"), "");
		writeFileSync(path.join(root, "tools/café/yarn.lock"), "");
		// Git quotes a non-ASCII path unless it separates paths with NUL.
		assert.deepEqual(lockfiles(root), ["pnpm-lock.yaml", "tools/café/pnpm-lock.yaml"]);
	} finally {
		rmSync(root, { recursive: true, force: true });
	}
});

await test("the gate fails on a lockfile added after it passed", async () => {
	const { "gate:dependency-baseline": gate } = await loadTasks();
	const root = mkdtempSync(path.join(tmpdir(), "dependency-gate-"));
	const env = environmentForGitFixture();
	const write = (file: string, text: string) => {
		mkdirSync(path.dirname(path.join(root, file)), { recursive: true });
		writeFileSync(path.join(root, file), text);
	};
	const runGate = () => {
		const result = spawnSync(
			process.execPath,
			[repositoryCli(), "run", "gate:dependency-baseline"],
			{
				cwd: root,
				encoding: "utf8",
				env,
				maxBuffer: CAPTURE_LIMIT_BYTES,
			},
		);
		assert.equal(result.error, undefined);
		return { status: result.status, output: `${result.stdout}${result.stderr}` };
	};
	try {
		execFileSync("git", ["init", "--quiet"], { cwd: root, env });
		// Git for Windows follows junctions. Keep lockfiles from the linked trees out of this checkout.
		write(".gitignore", "/node_modules\n/scripts\n");
		for (const entry of ["node_modules", "scripts"]) {
			symlinkSync(
				path.resolve(import.meta.dirname, "..", entry),
				path.join(root, entry),
				"junction",
			);
		}
		write("package.json", '{"name":"dependency-gate","private":true,"type":"module"}');
		write("pnpm-workspace.yaml", "packages:\n  - .\n");
		write("pnpm-lock.yaml", LOCKFILE);
		write(RETIRED_FILE, "{}");
		write(BASELINE_FILE, render(measure(() => LOCKFILE, ["pnpm-lock.yaml"])));
		// The real definition of the task, so a cached one would replay the pass below.
		const tasks = JSON.stringify({ "gate:dependency-baseline": gate });
		write("vite.config.ts", `export default { run: { tasks: ${tasks} } };`);
		for (const attempt of ["first", "second"]) {
			const { status, output } = runGate();
			assert.equal(status, 0, `${attempt} run: ${output}`);
		}
		write("image/pnpm-lock.yaml", LOCKFILE);
		const { status, output } = runGate();
		assert.equal(status, 1, output);
		assert.match(output, /image\/pnpm-lock\.yaml › packages: undefined → 7/u);
	} finally {
		rmSync(root, { recursive: true, force: true });
	}
});

await test("a retired entry without a reason is refused", () => {
	assert.throws(
		() => retiredInLockfiles({ "left-pad": " " }, () => LOCKFILE, ["a"]),
		/needs the reason/u,
	);
	assert.throws(() => retiredInLockfiles([], () => LOCKFILE, ["a"]), TypeError);
});
