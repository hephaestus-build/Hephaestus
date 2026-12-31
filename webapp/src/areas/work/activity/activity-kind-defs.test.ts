import { expect, it } from "vitest";
import { definitionFor } from "@/components/patterns/status/status-def";
import { loadArtwork } from "@/integrations/artwork";
import { byProvider } from "@/integrations/registry";

import {
	ACTIVITY_KIND_DEFS,
	ACTIVITY_KINDS,
	activityKind,
	UNKNOWN_ACTIVITY_KIND_DEF,
} from "./activity-kind-defs";

it.each(["GITHUB", "GITLAB"])("draws activity from %s", async (provider) => {
	const adapter = byProvider.get(provider);
	const artwork = await loadArtwork(provider);
	const grammar = { adapter, artwork };
	expect(activityKind("PULL_REQUEST_MERGED", { adapter }).icon).toBe(adapter?.mark);
	expect(activityKind("PULL_REQUEST_MERGED", grammar).icon).toBe(
		artwork?.state?.("scm.pull_request", "MERGED")?.icon,
	);
	expect(activityKind("PULL_REQUEST_MERGED", grammar).ink).toBe(
		artwork?.state?.("scm.pull_request", "MERGED")?.ink,
	);
	expect(activityKind("ISSUE_CLOSED", grammar).icon).toBe(
		artwork?.state?.("scm.issue", "CLOSED")?.icon,
	);
	expect(activityKind("REVIEW_APPROVED", grammar).icon).toBe(
		artwork?.state?.("scm.pull_request_review", "APPROVED")?.icon,
	);
});

it("lists every kind the registry defines, in the registry's order", () => {
	expect(ACTIVITY_KINDS).toStrictEqual(Object.keys(ACTIVITY_KIND_DEFS));
});

it("gives a new activity kind a neutral label", () => {
	expect(definitionFor(ACTIVITY_KIND_DEFS, "NEW_ACTIVITY", UNKNOWN_ACTIVITY_KIND_DEF).label).toBe(
		"Unknown activity",
	);
});
