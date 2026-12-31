import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import test from "node:test";
import { URL } from "node:url";
import { bundle } from "./bundle.ts";

await test("the offline bundle verifies the frozen release without a database or project dependencies", async (t) => {
	const out = mkdtempSync(path.join(tmpdir(), "workflow-release-"));
	t.after(() => rmSync(out, { force: true, recursive: true }));
	await bundle(out);
	const run = (...args: string[]) =>
		spawnSync(process.execPath, [path.join(out, "convert.mjs"), ...args], {
			cwd: out,
			env: { PGHOST: "/missing-pg-for-test", PGPASSWORD: "invented-private-value" },
			encoding: "utf8",
		});
	const check = run("--check-release");
	assert.equal(check.status, 0, check.stderr);
	assert.equal(check.stdout.trim(), '{"packages":15}');
	for (const invalid of [
		["--apply", "4"],
		["--inspect", "invented-private-value"],
		["--inspect"],
		["--transfer-conversations"],
	]) {
		const result = run(...invalid);
		assert.equal(result.status, 1);
		assert.equal(result.stdout, "");
		assert.doesNotMatch(
			result.stderr,
			/invented-private-value|missing-pg-for-test|node_modules|at file:/u,
		);
	}
	const file = path.join(out, "workflows", "default.ts");
	assert.equal(
		readFileSync(file, "utf8"),
		readFileSync(new URL("workflows/default.ts", import.meta.url), "utf8"),
	);
	writeFileSync(file, "throw new Error('invented-private-value')");
	const refused = run("--check-release");
	assert.equal(refused.status, 1);
	assert.doesNotMatch(refused.stderr, /invented-private-value/u);
});
