import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { mkdir, mkdtemp, readdir, readFile, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";
import { test } from "node:test";

import { newestPerShard } from "./select-shard-blobs.ts";

void test("a rerun of one shard keeps the other shards' first attempt", () => {
	assert.deepEqual(
		newestPerShard([
			"webapp-tests-1-blob-1",
			"webapp-tests-2-blob-1",
			"webapp-tests-3-blob-1",
			"webapp-tests-3-blob-2",
		]),
		["webapp-tests-1-blob-1", "webapp-tests-2-blob-1", "webapp-tests-3-blob-2"],
	);
});

void test("the attempt compares as a number, and a name that is no shard blob fails", () => {
	assert.deepEqual(newestPerShard(["webapp-tests-1-blob-9", "webapp-tests-1-blob-10"]), [
		"webapp-tests-1-blob-10",
	]);
	assert.throws(() => newestPerShard(["webapp-unit-reports-1"]), /not a shard blob/u);
	assert.throws(() => newestPerShard(["webapp-tests-1-blob-0"]), /not a shard blob/u);
});

void test("the CLI copies one blob per shard, the newest, into the merged directory", async (t) => {
	const directory = await mkdtemp(path.join(tmpdir(), "shard-blobs-"));
	t.after(async () => rm(directory, { recursive: true, force: true }));
	const downloaded = path.join(directory, "downloaded");
	for (const [name, file, body] of [
		["webapp-tests-1-blob-1", "blob-1-of-3.json", "first"],
		["webapp-tests-2-blob-1", "blob-2-of-3.json", "second"],
		["webapp-tests-3-blob-1", "blob-3-of-3.json", "stale"],
		["webapp-tests-3-blob-2", "blob-3-of-3.json", "rerun"],
	] as const) {
		await mkdir(path.join(downloaded, name), { recursive: true });
		await writeFile(path.join(downloaded, name, file), body);
	}
	const target = path.join(directory, "blobs");
	const result = spawnSync(
		process.execPath,
		[path.resolve("scripts/select-shard-blobs.ts"), downloaded, target],
		{ encoding: "utf8", timeout: 10_000 },
	);
	assert.equal(result.status, 0, result.stderr);
	const merged = await readdir(target);
	assert.deepEqual(merged.toSorted(), ["blob-1-of-3.json", "blob-2-of-3.json", "blob-3-of-3.json"]);
	assert.equal(await readFile(path.join(target, "blob-3-of-3.json"), "utf8"), "rerun");
});

void test("a shard without a blob fails by name, and each blob that exists is still copied", async (t) => {
	for (const { layout, copied, missing } of [
		{ layout: [], copied: [], missing: "every shard" },
		{
			layout: ["webapp-tests-1-blob-1/blob-1-of-3.json", "webapp-tests-3-blob-1/blob-3-of-3.json"],
			copied: ["blob-1-of-3.json", "blob-3-of-3.json"],
			missing: "shard 2 of 3",
		},
		// download-artifact puts the files of a single artifact directly into the folder.
		{
			layout: ["blob-2-of-3.json"],
			copied: ["blob-2-of-3.json"],
			missing: "shard 1 of 3 and shard 3 of 3",
		},
	]) {
		const directory = await mkdtemp(path.join(tmpdir(), "shard-blobs-missing-"));
		t.after(async () => rm(directory, { recursive: true, force: true }));
		const downloaded = path.join(directory, "downloaded");
		for (const file of layout) {
			await mkdir(path.dirname(path.join(downloaded, file)), { recursive: true });
			await writeFile(path.join(downloaded, file), "blob");
		}
		const target = path.join(directory, "blobs");
		const result = spawnSync(
			process.execPath,
			[path.resolve("scripts/select-shard-blobs.ts"), downloaded, target],
			{ encoding: "utf8", timeout: 10_000 },
		);
		assert.equal(result.status, 1, result.stderr);
		assert.ok(result.stdout.includes(`::No results of ${missing}. `), result.stdout);
		const merged = await readdir(target);
		assert.deepEqual(merged.toSorted(), copied);
	}
});
