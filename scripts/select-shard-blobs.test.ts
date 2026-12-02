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

void test("without any downloaded blob, the CLI leaves an empty directory for the merge to report", async (t) => {
	const directory = await mkdtemp(path.join(tmpdir(), "shard-blobs-none-"));
	t.after(async () => rm(directory, { recursive: true, force: true }));
	const target = path.join(directory, "blobs");
	const result = spawnSync(
		process.execPath,
		[path.resolve("scripts/select-shard-blobs.ts"), path.join(directory, "absent"), target],
		{ encoding: "utf8", timeout: 10_000 },
	);
	assert.equal(result.status, 0, result.stderr);
	assert.deepEqual(await readdir(target), []);
});

void test("a single downloaded artifact, whose files lie directly in the folder, is copied too", async (t) => {
	const directory = await mkdtemp(path.join(tmpdir(), "shard-blobs-one-"));
	t.after(async () => rm(directory, { recursive: true, force: true }));
	const downloaded = path.join(directory, "downloaded");
	await mkdir(downloaded, { recursive: true });
	await writeFile(path.join(downloaded, "blob-2-of-3.json"), "only");
	const target = path.join(directory, "blobs");
	const result = spawnSync(
		process.execPath,
		[path.resolve("scripts/select-shard-blobs.ts"), downloaded, target],
		{ encoding: "utf8", timeout: 10_000 },
	);
	assert.equal(result.status, 0, result.stderr);
	assert.equal(await readFile(path.join(target, "blob-2-of-3.json"), "utf8"), "only");
});
