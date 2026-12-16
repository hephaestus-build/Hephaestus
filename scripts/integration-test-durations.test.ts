import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { test } from "node:test";

import { classSeconds } from "./integration-test-durations.ts";
import { COMMITTED, drift, parseDurations, rebuild, record } from "./lib/integration-durations.ts";
import { parseJson } from "./lib/json.ts";

const now = new Date("2026-11-11T12:00:00Z");
const committed = { shards: 8, recordedAt: "2026-11-01T00:00:00Z", seconds: { A: 10, B: 1 } };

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
	]) {
		assert.throws(() => parseDurations(value, "durations"));
	}
});

void test("reads the top-level class from the test cases, not the display name or file", () => {
	assert.deepEqual(
		classSeconds(
			'<testsuite name="A display name" time="1.5"><testcase classname="de.Example$Nested" name="a()"/></testsuite>',
		),
		["de.Example", 1.5],
	);
	assert.equal(classSeconds('<testsuite name="Empty" time="0"/>'), undefined);
	assert.throws(() => classSeconds('<testsuite><testcase classname="de.A"/></testsuite>'));
	assert.throws(() => classSeconds('<testsuite time="1"><testcase name="a()"/></testsuite>'));
});

void test("a run moves each class half way and forgets the classes it did not run", () => {
	const measured = new Map([
		["A", 20],
		["C", 3.04],
	]);
	assert.deepEqual(record(measured, committed, 8, now), {
		shards: 8,
		recordedAt: now.toISOString(),
		seconds: { A: 15, C: 3 },
	});
});

const merged = (classes: Record<string, number>, shards: number[], current = true) => ({
	classes: new Map(Object.entries(classes)),
	shards,
	current,
});

void test("a rebuild keeps each class's mean over the runs that ran it", () => {
	assert.deepEqual(rebuild([merged({ A: 10, B: 2 }, []), merged({ A: 20.04 }, [])], 8, now), {
		shards: 8,
		recordedAt: now.toISOString(),
		seconds: { A: 15, B: 2 },
	});
});

void test("a file that names most classes and splits the shards evenly needs no refresh", () => {
	const durations = { shards: 3, recordedAt: committed.recordedAt, seconds: { A: 1, B: 1, C: 1 } };
	const result = drift(durations, [merged({ A: 1, B: 1, C: 1 }, [100, 110, 120])]);
	assert.deepEqual(result, { coverage: 1, shards: [100, 110, 120], reasons: [] });
});

void test("too few named classes or one slow shard ask for a refresh", () => {
	const seconds = Object.fromEntries(Array.from({ length: 19 }, (_, i) => [`C${i}`, 1]));
	const durations = { shards: 3, recordedAt: committed.recordedAt, seconds };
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
	const durations = { shards: 2, recordedAt: committed.recordedAt, seconds: { A: 1 } };
	const older = merged({ A: 1 }, [100, 500], false);
	assert.deepEqual(drift(durations, [older]).shards, []);
	assert.deepEqual(drift(durations, [older, merged({ A: 1 }, [100, 110])]).shards, [100, 110]);
});
