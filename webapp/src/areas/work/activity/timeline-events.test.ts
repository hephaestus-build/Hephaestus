import { describe, it, expect } from "vitest";
import type { ActivityWork } from "@/api/types.gen";
import { loadArtwork } from "@/integrations/artwork";
import { byProvider } from "@/integrations/registry";
import { ada, reviewRequest } from "@/stories/activity-story-data";
import { activityEvent, timelineRow } from "./timeline-events";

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
		const artwork = await loadArtwork("GITLAB");
		const approved = artwork?.state?.("scm.pull_request_review", "APPROVED");
		const event = activityEvent("REVIEW_APPROVED", at, ada, { adapter, artwork });
		expect(approved).toBeDefined();
		expect(event.actor).toBe(ada);
		expect(event.icon).toBe(approved?.icon);
		expect(event.ink).toBe(approved?.ink);
	});
});

function reviewItem() {
	return {
		id: "work:100",
		itemId: "8100",
		hasLinkedWork: false,
		work: { ...reviewRequest, createdAt: new Date(2026, 8, 22, 10), updatedAt: at },
		people: [ada],
		actions: [{ kind: "CODE_COMMENTED", count: 5 }],
		lastOccurredAt: at,
		occurrences: [{ kind: "CODE_COMMENTED", occurredAt: at, actorId: ada.id }],
		outcome: {
			reviewId: "2204bb23-7e06-415d-bc55-09fdef3beff0",
			aboutYou: [],
			resultIds: [
				"9114548c-5874-458a-afaf-86429f0ab101",
				"9114548c-5874-458a-afaf-86429f0ab102",
				"9114548c-5874-458a-afaf-86429f0ab103",
			],
			recordedAt: new Date(2026, 8, 24, 9),
			counts: { MET: 2, NOT_MET: 1 },
		},
	} satisfies ActivityWork;
}

it("counts omissions and locates the cutoff independently of an authorized review", () => {
	const row = timelineRow(reviewItem(), {});
	expect(row.omitted).toBe(4);
	expect(row.cutoff).toBe(at);
	expect(row.events.map((event) => event.label)).toStrictEqual([
		"Commented on code",
		"Your review · 2 met, 1 not met",
	]);
});

it("omits a private result for unavailable work and never substitutes another actor", () => {
	const item = reviewItem();
	const row = timelineRow({ ...item, work: undefined, people: [] }, {});
	expect(row.events).toHaveLength(1);
	expect(row.events[0]?.actor).toBeUndefined();
	expect(row.events[0]?.reviewId).toBeUndefined();
});

it("names the other reported outcomes and omits codes with no result", () => {
	const item = reviewItem();
	const row = timelineRow(
		{
			...item,
			outcome: { ...item.outcome, counts: { DOES_NOT_APPLY: 1, COULD_NOT_DETERMINE: 2 } },
		},
		{},
	);
	expect(row.events[1]?.label).toBe("Your review · 1 does not apply, 2 could not determine");
});
