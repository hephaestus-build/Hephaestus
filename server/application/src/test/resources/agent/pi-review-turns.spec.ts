import assert from "node:assert/strict";
import test from "node:test";

import { RESULT_TOOL_NAMES } from "../../../main/resources/agent/pi-result-tools.ts";
import {
	callBudgetText,
	callsLeftText,
	canReadBeforeSubmitting,
	missingSlugs,
	RECORD_CALL_RESERVE,
	refusedWhileRecording,
	shouldRecordNow,
	spent,
} from "../../../main/resources/agent/pi-review-turns.ts";

const piece = { modelCalls: 6, outputTokens: 8000, inputTokens: 200_000 };
const budget = {
	modelCalls: piece.modelCalls * 3,
	outputTokens: piece.outputTokens * 3,
	inputTokens: piece.inputTokens * 3,
};
const used = (modelCalls: number, outputTokens: number, inputTokens = 0) => ({
	modelCalls,
	outputTokens,
	inputTokens,
});

void test("a turn is asked to record with four calls left, or when its tokens only pay for what it owes", () => {
	assert.equal(shouldRecordNow(used(10, 1000), budget, 3, 1500, 0), false);
	assert.equal(shouldRecordNow(used(14, 1000), budget, 3, 1500, 0), true);
	assert.equal(shouldRecordNow(used(4, 19_000), budget, 3, 1500, 0), false);
	assert.equal(shouldRecordNow(used(4, 19_600), budget, 3, 1500, 0), true);
});

void test("a turn is asked to record with four calls left, room for a refused submission and its correction", () => {
	const practice = { modelCalls: 36, outputTokens: 24_000, inputTokens: 600_000 };
	assert.equal(RECORD_CALL_RESERVE, 4);
	assert.equal(shouldRecordNow(used(31, 0), practice, 1, 1500, 0), false);
	assert.equal(shouldRecordNow(used(32, 0), practice, 1, 1500, 0), true);
});

void test("a turn that must record may read after a refusal only when a later call can still submit", () => {
	const practice = { modelCalls: 36, outputTokens: 24_000, inputTokens: 600_000 };
	const mayRead = (work: ReturnType<typeof used>, unrecorded = 1) =>
		canReadBeforeSubmitting(work, practice, unrecorded, 1500, 40_000);
	assert.equal(mayRead(used(34, 0)), true);
	assert.equal(mayRead(used(35, 0)), false);
	assert.equal(mayRead(used(33, 22_499)), true);
	assert.equal(mayRead(used(33, 22_500)), false);
	assert.equal(mayRead(used(33, 22_499), 2), false);
	assert.equal(mayRead(used(33, 0, 559_999)), true);
	assert.equal(mayRead(used(33, 0, 560_000)), false);
});

void test("a turn that must record runs only the tools that write its result", () => {
	const runs: Readonly<Record<string, boolean>> = {
		read: false,
		grep: false,
		find: false,
		ls: false,
		bash: false,
		codemode: false,
		submit_result: true,
		upsert_problem: true,
		remove_problem: true,
		read_problem: true,
	};
	for (const [tool, allowed] of Object.entries(runs)) {
		assert.equal(refusedWhileRecording(tool, true) === undefined, allowed, tool);
		assert.equal(refusedWhileRecording(tool, false), undefined, tool);
	}
	assert.deepEqual(
		Object.keys(runs)
			.filter((tool) => runs[tool] === true)
			.toSorted(),
		RESULT_TOOL_NAMES.toSorted(),
	);
	// What was not read is a limit of the review, and no outcome may carry it.
	assert.match(
		refusedWhileRecording("read", true) ?? "",
		/submit NOT_REACHED.*never a reason for COULD_NOT_DETERMINE/u,
	);
});

void test("a turn is asked to record when its input budget pays for two more prompts of its last size at most", () => {
	assert.equal(shouldRecordNow(used(4, 1000, 500_000), budget, 3, 1500, 40_000), false);
	assert.equal(shouldRecordNow(used(4, 1000, 520_000), budget, 3, 1500, 40_000), true);
});

void test("a turn has spent its budget when its calls, its output tokens or its input tokens are used up", () => {
	assert.equal(spent(used(17, 23_999, 599_999), budget), false);
	assert.equal(spent(used(18, 0), budget), true);
	assert.equal(spent(used(1, 24_000), budget), true);
	assert.equal(spent(used(1, 0, 600_000), budget), true);
});

void test("missing practices keep the review's order", () => {
	assert.deepEqual(missingSlugs(["a", "b", "c"], ["c", "a"]), ["b"]);
	assert.deepEqual(missingSlugs(["a"], ["a", "a"]), []);
});

const practiceBudget = { modelCalls: 36, outputTokens: 24_000, inputTokens: 600_000 };

void test("the practice's opening states its call budget", () => {
	assert.match(callBudgetText(practiceBudget), /You have 36 model calls for this practice/u);
});

void test("before each later model call the model reads how many calls it has left", () => {
	assert.equal(callsLeftText(0, practiceBudget), null);
	for (let calls = 1; calls < practiceBudget.modelCalls; calls += 1) {
		assert.equal(
			callsLeftText(calls, practiceBudget),
			`Model calls left for this practice: ${practiceBudget.modelCalls - calls} of 36.`,
		);
	}
});

void test("no count goes on a request once the budget is spent", () => {
	assert.equal(callsLeftText(36, practiceBudget), null);
	assert.equal(callsLeftText(40, practiceBudget), null);
});
