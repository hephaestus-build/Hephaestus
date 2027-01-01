import { expect, it } from "vitest";
import { loadArtwork } from "@/domain/integrations/artwork";
import { byProvider } from "@/domain/integrations/registry";

import { activityKind } from "./activity-kind-defs";

it.each([
	["GITHUB", "github.pull_request", "github.issue", "github.pull_request_review"],
	["GITLAB", "gitlab.merge_request", "gitlab.work_item", "gitlab.approval"],
])("draws activity from %s", async (provider, change, issue, review) => {
	const adapter = byProvider.get(provider);
	const artwork = await loadArtwork(provider);
	const grammar = { adapter, artwork };

	expect(activityKind("PULL_REQUEST_MERGED", { adapter })?.icon).toBe(adapter?.mark);
	expect(activityKind("PULL_REQUEST_MERGED", grammar)?.icon).toBe(
		artwork?.state?.(change, "MERGED")?.icon,
	);
	expect(activityKind("PULL_REQUEST_MERGED", grammar)?.ink).toBe(
		artwork?.state?.(change, "MERGED")?.ink,
	);
	expect(activityKind("ISSUE_CLOSED", grammar)?.icon).toBe(artwork?.state?.(issue, "CLOSED")?.icon);
	expect(activityKind("REVIEW_APPROVED", grammar)?.icon).toBe(
		artwork?.state?.(review, "APPROVED")?.icon,
	);
});

it("leaves an event that only its tool has to the tool", () => {
	expect(activityKind("REPLIED")).toBeUndefined();
});
