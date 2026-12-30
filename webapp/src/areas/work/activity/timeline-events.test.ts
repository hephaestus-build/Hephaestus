import { assert, describe, it, expect } from "vitest";
import { byProvider } from "@/integrations/registry";
import { ada, WORK_LOG } from "@/stories/activity-story-data";
import { activityEvent, reviewEvent, timelineRow } from "./timeline-events";

const at = new Date(2026, 8, 24, 10);

describe("activityEvent", () => {
	it.each(["PULL_REQUEST_MERGED", "PULL_REQUEST_CLOSED", "ISSUE_CLOSED"] as const)(
		"never identifies the credited author as the actor for %s",
		(kind) => {
			expect(activityEvent(kind, at, ada, {}).actor).toBeUndefined();
		},
	);
	it("uses the provider's approval glyph and state color for the reviewer", async () => {
		const adapter = byProvider.get("GITLAB");
		const artwork = await adapter?.artwork?.();
		const approved = artwork?.state?.("scm.pull_request_review", "APPROVED");
		const event = activityEvent("REVIEW_APPROVED", at, ada, { adapter, artwork });
		expect(approved).toBeDefined();
		expect(event.actor).toBe(ada);
		expect(event.icon).toBe(approved?.icon);
		expect(event.ink).toBe(approved?.ink);
	});
});

it("counts omissions and locates the cutoff independently of an authorized review", () => {
	const [item] = WORK_LOG;
	assert.isDefined(item);
	const latest = activityEvent("CODE_COMMENTED", at, ada, {});
	const review = reviewEvent("review-300", new Date(2026, 8, 24, 9), {
		met: 2,
		notMet: 1,
		doesNotApply: 0,
		couldNotDetermine: 0,
	});
	const row = timelineRow(item, [latest], review);
	expect(row.omitted).toBe(4);
	expect(row.cutoff).toBe(at);
	expect(row.events.map((event) => event.label)).toStrictEqual([
		"Commented on code",
		"Reviewed · 2 met, 1 not met",
	]);
});
