import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { createHash } from "node:crypto";
import { copyFileSync, mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { test } from "node:test";

import { staleInstall } from "./check-install.ts";

const LOCKFILE = "lockfileVersion: '9.0'\n";
const STALE = /^node_modules is older than pnpm-lock\.yaml: run pnpm install --frozen-lockfile$/u;
const digest = (lockfile: string) =>
	createHash("sha256").update(lockfile).digest("hex").slice(0, 32);

/** A workspace with `LOCKFILE`, and pnpm's workspace state as `state` gives it. */
function workspace(state?: string): string {
	const root = mkdtempSync(path.join(tmpdir(), "check-install-"));
	writeFileSync(path.join(root, "pnpm-lock.yaml"), LOCKFILE);
	if (state !== undefined) {
		mkdirSync(path.join(root, "node_modules"));
		writeFileSync(path.join(root, "node_modules/.pnpm-workspace-state-v1.json"), state);
	}
	return root;
}

void test("an install is current only when pnpm installed every project from this lockfile", () => {
	const cases: [string, string | undefined, boolean][] = [
		[
			"this lockfile",
			JSON.stringify({ filteredInstall: false, validation: { lockfile: digest(LOCKFILE) } }),
			true,
		],
		[
			"no project left on another lockfile",
			JSON.stringify({ validation: { lockfile: digest(LOCKFILE), lockfiles: {} } }),
			true,
		],
		[
			"another lockfile",
			JSON.stringify({ validation: { lockfile: digest(`${LOCKFILE}importers: {}\n`) } }),
			false,
		],
		[
			"a project that a filtered install left on an older lockfile",
			JSON.stringify({
				validation: { lockfile: digest(LOCKFILE), lockfiles: { webapp: digest("old") } },
			}),
			false,
		],
		[
			"a project that no install covered",
			JSON.stringify({ filteredInstall: true, validation: { lockfile: digest(LOCKFILE) } }),
			false,
		],
		["an older pnpm, which records no digest", JSON.stringify({ filteredInstall: false }), false],
		["an interrupted install", "{", false],
		["no install", undefined, false],
	];
	for (const [name, state, current] of cases) {
		const root = workspace(state);
		try {
			const problem = staleInstall(root);
			if (current) {
				assert.equal(problem, undefined, name);
			} else {
				assert.match(problem ?? "", STALE, name);
			}
		} finally {
			rmSync(root, { recursive: true, force: true });
		}
	}
});

void test("the script checks its own checkout and prints one line", () => {
	const root = workspace(JSON.stringify({ validation: { lockfile: digest("old") } }));
	try {
		mkdirSync(path.join(root, "scripts"));
		// A copy resolves the fixture as its checkout.
		copyFileSync(
			path.join(import.meta.dirname, "check-install.ts"),
			path.join(root, "scripts/check-install.ts"),
		);
		const result = spawnSync(process.execPath, [path.join(root, "scripts/check-install.ts")], {
			cwd: tmpdir(),
			encoding: "utf8",
		});
		assert.equal(result.status, 1);
		assert.equal(result.stdout, "");
		assert.match(result.stderr.trimEnd(), STALE);
		assert.equal(result.stderr.split("\n").length, 2);
	} finally {
		rmSync(root, { recursive: true, force: true });
	}
});
