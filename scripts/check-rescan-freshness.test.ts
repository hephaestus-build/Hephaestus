import assert from "node:assert/strict";
import { test } from "node:test";

import {
	MAX_AGE_HOURS,
	planFreshness,
	STALE_MARKER,
	STALE_TITLE,
} from "./check-rescan-freshness.ts";

const checkedAt = new Date("2026-12-15T12:00:00Z");
const runsUrl = "https://github.com/o/r/actions/workflows/rescan-images.yml";
const hoursAgo = (hours: number) => new Date(checkedAt.getTime() - hours * 3_600_000);

void test("a deployed rescan that passed within 36 hours needs nothing", () => {
	assert.deepEqual(planFreshness([], { checkedAt, lastPassed: hoursAgo(MAX_AGE_HOURS), runsUrl }), {
		kind: "none",
	});
});

void test("a silent rescan opens one issue, stays quiet while silent and closes when a rescan passes", () => {
	const plan = planFreshness([], { checkedAt, lastPassed: hoursAgo(MAX_AGE_HOURS + 1), runsUrl });
	assert.equal(plan.kind, "create");
	assert.ok(plan.kind === "create");
	assert.equal(plan.title, STALE_TITLE);
	assert.ok(plan.body.startsWith(`<!-- ${STALE_MARKER} `));
	assert.match(plan.body, /has not passed since 2026-12-13T23:00:00Z/u);
	const open = [{ number: 9, body: plan.body }];
	assert.deepEqual(planFreshness(open, { checkedAt, runsUrl }), { issue: 9, kind: "unchanged" });
	assert.deepEqual(planFreshness(open, { checkedAt, lastPassed: hoursAgo(1), runsUrl }), {
		comment: "The deployed rescan passed at 2026-12-15T11:00:00Z.",
		issues: [9],
		kind: "close",
	});
});

void test("no passed rescan in the run history is stale too", () => {
	const plan = planFreshness([{ number: 3, body: "unrelated" }], { checkedAt, runsUrl });
	assert.ok(plan.kind === "create");
	assert.match(plan.body, /has not passed in the run history/u);
});
