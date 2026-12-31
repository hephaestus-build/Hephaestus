import assert from "node:assert/strict";
import { test } from "node:test";

import {
	positiveInteger,
	parseQueueObservation,
	queueReport,
} from "./lib/kubernetes-footprint-report.ts";

await test("positiveInteger rejects zero, fractions and typos", () => {
	assert.equal(positiveInteger("12", "--tool-calls"), 12);
	for (const value of ["0", "-1", "1.5", "1e3", "abc", "", " 3"]) {
		assert.throws(() => positiveInteger(value, "--reviews"), {
			message: `--reviews must be a whole number above 0, but is "${value}"`,
		});
	}
});

await test("queues separate conversation order from capacity and provider time", () => {
	const report = queueReport([
		parseQueueObservation({
			id: "turn-1",
			kind: "conversation",
			submitted: 0,
			eligible: 220_000,
			granted: 221_000,
			firstEvent: 224_000,
		}),
		parseQueueObservation({
			id: "turn-2",
			kind: "conversation",
			submitted: 0,
			eligible: 0,
			granted: 5000,
		}),
		parseQueueObservation({
			id: "review-1",
			kind: "review",
			submitted: 0,
			eligible: 120_000,
			granted: 127_000,
		}),
		parseQueueObservation({
			id: "composition-1",
			kind: "composition",
			submitted: 0,
			eligible: 2000,
			granted: 12_000,
		}),
	]);
	assert.deepEqual(report.conversation.capacity, {
		count: 2,
		p50Ms: 1000,
		p95Ms: 5000,
		maxMs: 5000,
	});
	assert.equal(report.conversation.intentionalConversationWait.p95Ms, 220_000);
	assert.equal(report.conversation.endToEnd.p95Ms, 221_000);
	assert.equal(report.conversation.upstreamFirstEvent.p95Ms, 3000);
	assert.equal(report.composition.capacity.p95Ms, 10_000);
	assert.equal(report.conversation.sufficientForObjectives, false);
});

await test("absent observations never become zero-latency evidence", () => {
	assert.deepEqual(queueReport([]).conversation.capacity, {
		count: 0,
		p50Ms: null,
		p95Ms: null,
		maxMs: null,
	});
});

await test("queue input rejects impossible, missing, non-finite and negative phases", () => {
	const valid = { id: "r", kind: "review", submitted: 1, eligible: 2, granted: 4 };
	for (const value of [
		null,
		{ ...valid, eligible: 0 },
		{ ...valid, granted: Number.NaN },
		{ ...valid, firstEvent: 3 },
		{ ...valid, submitted: -1 },
	]) {
		assert.throws(() => parseQueueObservation(value));
	}
});
