import { describe, it, expect } from "vitest";
import { loadArtwork } from "@/integrations/artwork";
import { byProvider } from "@/integrations/registry";
import { ada } from "@/stories/activity-story-data";
import { activityEvent } from "./timeline-events";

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
