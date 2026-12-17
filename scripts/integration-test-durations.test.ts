import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { test } from "node:test";

import { classSeconds } from "./integration-test-durations.ts";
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
		{ name: "de.Example", topLevel: false, seconds: 1.5, boots: [], dirties: false },
	);
	assert.equal(classSeconds('<testsuite name="Empty" time="0"/>'), undefined);
	assert.throws(() => classSeconds('<testsuite><testcase classname="de.A"/></testsuite>'));
	assert.throws(() => classSeconds('<testsuite time="1"><testcase name="a()"/></testsuite>'));
});

const report = (log: string, time = 60) =>
	`<testsuite name="de.Example" time="${time}"><testcase classname="de.Example" name="a()"/><system-out><![CDATA[${log}]]></system-out></testsuite>`;

void test("takes the test context boot out of the class's seconds and reads its context", () => {
	const log = [
		'{"message":"Started Example in 21.5 seconds (process running for 80.1)"}',
		'{"message":"Started GradleWorkerMain in 3 seconds (process running for 90)"}',
		'{"message":"hephaestus-test-context=de.Base boot=true dirties=false order=4"}',
	].join("\n");
	assert.deepEqual(classSeconds(report(log)), {
		name: "de.Example",
		topLevel: true,
		seconds: 38.5,
		boots: [21.5],
		context: "de.Base",
		dirties: false,
	});
	const reused = classSeconds(
		report("hephaestus-test-context=de.Base$Inner boot=false dirties=true order=5", 2),
	);
	assert.deepEqual(reused, {
		name: "de.Example",
		topLevel: true,
		seconds: 2,
		boots: [],
		context: "de.Base$Inner",
		dirties: true,
	});
});

void test("a top-level report counts only its own lines, not those of its nested classes", () => {
	const log = [
		"Started Example.Inner in 12 seconds",
		"hephaestus-test-context-scan contexts=80 millis=9000",
		"hephaestus-test-context=de.Inner boot=true dirties=false order=2",
		"Started Example in 20 seconds",
		"hephaestus-test-context=de.Base boot=true dirties=true order=1",
	].join("\n");
	// The class is the first of its JVM, so its boot is the JVM's warm-up, not a boot of its context.
	const first = classSeconds(report(log));
	assert.deepEqual(first, {
		name: "de.Example",
		topLevel: true,
		seconds: 40,
		boots: [],
		warmup: 20,
		context: "de.Base",
		dirties: true,
	});
	assert.equal(measuredSeconds(first), 60);
	// The grouping runs after the class ends, so Gradle's time for the class does not include it.
	const scanned = [
		"hephaestus-test-context-scan contexts=80 millis=9000",
		"hephaestus-test-context=de.Base boot=false dirties=false order=1",
	].join("\n");
	assert.equal(classSeconds(report(scanned))?.seconds, 60);
});

void test("a nested class's boot names it after its top-level class", () => {
	const nested =
		'<testsuite name="Inner" time="30"><testcase classname="de.Example$Inner" name="a()"/>' +
		"<system-out>Started Example.Inner in 12 seconds</system-out></testsuite>";
	assert.deepEqual(classSeconds(nested)?.boots, [12]);
});

const measure = (seconds: number, boots: number[] = [], context?: string, dirties = false) => ({
	seconds,
	boots,
	...(context === undefined ? {} : { context }),
	dirties,
});

void test("a run moves each class half way and forgets the classes it did not run", () => {
	const measured = new Map([
		["A", measure(20)],
		["C", measure(3.04)],
	]);
	assert.deepEqual(record(measured, committed, 8, now), {
		shards: 8,
		recordedAt: now.toISOString(),
		seconds: { A: 15, C: 3 },
		...empty,
	});
});

void test("a run records contexts and boots, and a class that gains its context restarts", () => {
	const previous = {
		...committed,
		seconds: { A: 70, B: 5, C: 40 },
		contexts: { B: "Base", C: "Base" },
		boots: { Base: 40, Gone: 9 },
	};
	const measured = new Map([
		["A", measure(10, [50], "Base")],
		["B", measure(7, [], "Base")],
		["C", measure(20, [10])],
		["D", measure(4, [], "D", true)],
	]);
	assert.deepEqual(record(measured, previous, 8, now), {
		shards: 8,
		recordedAt: now.toISOString(),
		seconds: { A: 10, B: 6, C: 30, D: 4 },
		contexts: { A: "Base", B: "Base", C: "Base", D: "D" },
		boots: { Base: 35 },
		dirties: ["D"],
	});
});

const merged = (classes: Record<string, number>, shards: number[], current = true) => ({
	classes: new Map(Object.entries(classes).map(([name, seconds]) => [name, measure(seconds)])),
	shards,
	current,
});

void test("a rebuild keeps each class's mean over the runs that ran it", () => {
	assert.deepEqual(rebuild([merged({ A: 10, B: 2 }, []), merged({ A: 20.04 }, [])], 8, now), {
		shards: 8,
		recordedAt: now.toISOString(),
		seconds: { A: 15, B: 2 },
		...empty,
	});
});

void test("a rebuild takes boots out of older reports by the newest context of each class", () => {
	const newest = {
		classes: new Map([
			["A", measure(10, [20], "Base")],
			["B", measure(4, [], "Base")],
			["S", measure(5, [8], "S", true)],
		]),
		shards: [],
		current: true,
	};
	const older = {
		classes: new Map([
			["A", measure(12, [])],
			["B", measure(6, [40])],
			["C", measure(3, [30])],
			["N", measure(1, [2])],
		]),
		shards: [],
		current: false,
	};
	const previous = { ...committed, contexts: { C: "Base", S: "S" }, boots: { Base: 99, S: 10 } };
	assert.deepEqual(rebuild([newest, older], 8, now, previous), {
		shards: 8,
		recordedAt: now.toISOString(),
		seconds: { A: 11, B: 5, C: 3, N: 3, S: 5 },
		contexts: { A: "Base", B: "Base", C: "Base", S: "S" },
		boots: { Base: 30, S: 8 },
		dirties: ["S"],
	});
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
