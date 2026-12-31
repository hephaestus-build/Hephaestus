import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { mkdtempSync, readFileSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import test from "node:test";

import { release } from "./release.ts";

await test("ship the same verified packages to the catalog and to the offline writer", (t) => {
	const dir = mkdtempSync(path.join(tmpdir(), "workflow-catalog-"));
	t.after(() => rmSync(dir, { recursive: true, force: true }));
	const file = path.join(dir, "workflows", "release.json");
	execFileSync(process.execPath, [path.join(import.meta.dirname, "server-release.ts"), file]);
	assert.equal(readFileSync(file, "utf8"), JSON.stringify(release));
});
