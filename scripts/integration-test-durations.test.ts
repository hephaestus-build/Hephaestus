import assert from "node:assert/strict";
import { mkdir, mkdtemp, readFile, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";
import { test } from "node:test";

import {
	classSeconds,
	measure as measureReports,
	shardReports,
} from "./integration-test-durations.ts";
import {
	COMMITTED,
	drift,
	measuredSeconds,
	parseDurations,
	rebuild,
	record,
} from "./lib/integration-durations.ts";
import { parseJson } from "./lib/json.ts";

const now = new Date("2026-11-11T12:00:00Z");
const empty = { contexts: {}, boots: {}, dirties: [] };
const committed = {
	shards: 8,
	recordedAt: "2026-11-01T00:00:00Z",
	seconds: { A: 10, B: 1 },
	...empty,
};

void test("the committed default is valid and names every shard's seconds", async () => {
	const durations = parseDurations(parseJson(await readFile(COMMITTED, "utf8")), COMMITTED);
	assert.ok(durations.shards > 1);
	assert.ok(Object.keys(durations.seconds).length > durations.shards);
});

void test("rejects durations a partition cannot use", () => {
	for (const value of [
		{ ...committed, shards: 0 },
		{ ...committed, shards: 1.5 },
		{ ...committed, recordedAt: "yesterday" },
		{ ...committed, seconds: {} },
		{ ...committed, seconds: { A: -1 } },
		{ ...committed, seconds: { A: "10" } },
		{ ...committed, contexts: { A: 1 } },
		{ ...committed, boots: { A: -1 } },
		{ ...committed, dirties: "A" },
	]) {
		assert.throws(() => parseDurations(value, "durations"));
	}
});

void test("a file from before test contexts reads as classes without contexts", () => {
	const { shards, recordedAt, seconds } = committed;
	assert.deepEqual(parseDurations({ shards, recordedAt, seconds }, "durations"), committed);
});

void test("reads the top-level class from the test cases, not the display name or file", () => {
	assert.deepEqual(
		classSeconds(
			'<testsuite name="A display name" time="1.5"><testcase classname="de.Example$Nested" name="a()"/></testsuite>',
		),
		{ name: "de.Example", seconds: 1.5, boots: [] },
	);
	assert.equal(classSeconds('<testsuite name="Empty" time="0"/>'), undefined);
	assert.throws(() => classSeconds('<testsuite><testcase classname="de.A"/></testsuite>'));
	assert.throws(() => classSeconds('<testsuite time="1"><testcase name="a()"/></testsuite>'));
});

const report = (log: string, time = 60) =>
	`<testsuite name="de.Example" time="${time}"><testcase classname="de.Example" name="a()"/><system-out><![CDATA[${log}]]></system-out></testsuite>`;

void test("takes the test context boot out of the class's seconds", () => {
	const log = [
		'{"message":"Started Example in 21.5 seconds (process running for 80.1)"}',
		'{"message":"Started GradleWorkerMain in 3 seconds (process running for 90)"}',
	].join("\n");
	const booted = classSeconds(report(log));
	assert.deepEqual(booted, { name: "de.Example", seconds: 38.5, boots: [21.5] });
	assert.equal(measuredSeconds(booted), 60);
	assert.deepEqual(classSeconds(report("", 2)), { name: "de.Example", seconds: 2, boots: [] });
});

void test("a top-level report counts only its own boot, not those of its nested classes", () => {
	const log = ["Started Example.Inner in 12 seconds", "Started Example in 20 seconds"].join("\n");
	assert.deepEqual(classSeconds(report(log)), { name: "de.Example", seconds: 40, boots: [20] });
});

void test("a nested class's boot names it after its top-level class", () => {
	const nested =
		'<testsuite name="Inner" time="30"><testcase classname="de.Example$Inner" name="a()"/>' +
		"<system-out>Started Example.Inner in 12 seconds</system-out></testsuite>";
	assert.deepEqual(classSeconds(nested)?.boots, [12]);
});

const measure = (seconds: number, boots: number[] = []) => ({ seconds, boots });

void test("a run moves each class half way and forgets the classes it did not run", () => {
	const measured = new Map([
		["A", measure(20)],
		["C", measure(3.04)],
	]);
	assert.deepEqual(record(measured, committed, now), {
		shards: 8,
		recordedAt: now.toISOString(),
		seconds: { A: 15, C: 3 },
		...empty,
	});
});

void test("a refresh keeps the committed contexts of the classes that ran", () => {
	const previous = {
		...committed,
		seconds: { A: 70, B: 5, C: 40, Gone: 1 },
		contexts: { B: "Base", C: "Base", Gone: "Gone" },
		boots: { Base: 40, Gone: 9 },
		dirties: ["C", "Gone"],
	};
	const measured = new Map([
		// A has no context, so its boot stays in its seconds.
		["A", measure(10, [50])],
		["B", measure(7)],
		["C", measure(20, [10])],
	]);
	const kept = { contexts: { B: "Base", C: "Base" }, boots: { Base: 40 }, dirties: ["C"] };
	assert.deepEqual(record(measured, previous, now), {
		shards: 8,
		recordedAt: now.toISOString(),
		seconds: { A: 65, B: 6, C: 30 },
		...kept,
	});
	const run = { classes: measured, shards: [], current: true };
	assert.deepEqual(rebuild([run], previous, now), {
		shards: 8,
		recordedAt: now.toISOString(),
		seconds: { A: 60, B: 7, C: 20 },
		...kept,
	});
});

const merged = (classes: Record<string, number>, shards: number[], current = true) => ({
	classes: new Map(Object.entries(classes).map(([name, seconds]) => [name, measure(seconds)])),
	shards,
	current,
});

void test("a rebuild keeps each class's mean over the runs that ran it", () => {
	assert.deepEqual(
		rebuild([merged({ A: 10, B: 2 }, []), merged({ A: 20.04 }, [])], committed, now),
		{
			shards: 8,
			recordedAt: now.toISOString(),
			seconds: { A: 15, B: 2 },
			...empty,
		},
	);
});

void test("a file that names most classes and splits the shards evenly needs no refresh", () => {
	const durations = {
		shards: 3,
		recordedAt: committed.recordedAt,
		seconds: { A: 1, B: 1, C: 1 },
		...empty,
	};
	const result = drift(durations, [merged({ A: 1, B: 1, C: 1 }, [100, 110, 120])]);
	assert.deepEqual(result, { coverage: 1, shards: [100, 110, 120], reasons: [] });
});

void test("too few named classes or one slow shard ask for a refresh", () => {
	const seconds = Object.fromEntries(Array.from({ length: 19 }, (_, i) => [`C${i}`, 1]));
	const durations = { shards: 3, recordedAt: committed.recordedAt, seconds, ...empty };
	const classes = { ...seconds, New: 1 };
	assert.deepEqual(drift(durations, [merged(classes, [100, 100, 110])]).reasons, []);
	const uncovered = drift(durations, [merged({ ...classes, Newer: 1 }, [100, 100, 100])]);
	assert.equal(uncovered.reasons.length, 1);
	assert.match(uncovered.reasons[0] ?? "", /19 of 21 measured classes/u);
	const slow = drift(durations, [merged(classes, [100, 100, 111])]);
	assert.equal(slow.reasons.length, 1);
	assert.match(slow.reasons[0] ?? "", /slowest shard takes 111 s/u);
});

void test("only the runs that split by the committed file count towards shard balance", () => {
	const durations = { shards: 2, recordedAt: committed.recordedAt, seconds: { A: 1 }, ...empty };
	const older = merged({ A: 1 }, [100, 500], false);
	assert.deepEqual(drift(durations, [older]).shards, []);
	assert.deepEqual(drift(durations, [older, merged({ A: 1 }, [100, 110])]).shards, [100, 110]);
});

void test("each JVM must report a disjoint set of classes, including nested tests", async (t) => {
	const dir = await mkdtemp(path.join(tmpdir(), "shard-results-"));
	t.after(async () => rm(dir, { recursive: true, force: true }));
	const first = path.join(dir, "part1");
	const second = path.join(dir, "part2");
	await mkdir(first);
	await mkdir(second);
	await writeFile(path.join(first, "TEST-Example.xml"), report("", 20));
	await assert.rejects(shardReports("5", dir), /shard 5.*part2/u);
	await writeFile(path.join(second, "TEST-Example.xml"), report("", 30));
	await assert.rejects(shardReports("5", dir), /Duplicate integration report for de.Example/u);
	await rm(path.join(second, "TEST-Example.xml"));
	await writeFile(
		path.join(second, "TEST-Inner.xml"),
		report("", 10).replaceAll("de.Example", "de.Example$Inner"),
	);
	await assert.rejects(shardReports("5", dir), /de.Example ran in both/u);
	await writeFile(
		path.join(second, "TEST-Inner.xml"),
		report("", 10).replaceAll("de.Example", "de.Other$Inner"),
	);
	const classes = await shardReports("5", dir);
	assert.equal(classes.size, 2);
	const { seconds } = await measureReports(dir);
	assert.deepEqual(
		seconds,
		new Map([
			["part1", 20],
			["part2", 10],
		]),
	);
});

void test("an affected selection and older archives need only one JVM and a later attempt replaces an earlier one", async (t) => {
	const dir = await mkdtemp(path.join(tmpdir(), "old-results-"));
	t.after(async () => rm(dir, { recursive: true, force: true }));
	for (const attempt of [1, 2]) {
		const job = path.join(dir, `server-integration-3-reports-${attempt}`);
		await mkdir(job);
		await writeFile(path.join(job, "TEST-Example.xml"), report("", 9 * attempt));
		const classes = await shardReports("affected", job);
		assert.equal(classes.size, 1);
	}
	const { seconds } = await measureReports(dir, 3);
	assert.deepEqual(seconds, new Map([["single", 18]]));
});
