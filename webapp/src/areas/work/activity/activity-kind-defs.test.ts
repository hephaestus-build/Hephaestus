import { describe, expect, it } from "vitest";
import { definitionFor } from "@/components/patterns/status/status-def";
import { loadArtwork } from "@/integrations/artwork";
import { byProvider } from "@/integrations/registry";

import {
	ACTIVITY_CATEGORY_DEFS,
	activityCategory,
	activityTile,
	activityKind,
	ACTIVITY_KIND_DEFS,
	UNKNOWN_ACTIVITY_KIND_DEF,
	ACTIVITY_KINDS,
	actionPhrase,
	countPhrase,
	tallyActions,
} from "./activity-kind-defs";
import { tallyOf } from "./activity-tally";

it.each([
	["GITHUB", "pull request"],
	["GITLAB", "merge request"],
])("names and draws activity from %s", async (provider, noun) => {
	const adapter = byProvider.get(provider);
	const artwork = await loadArtwork(provider);
	const grammar = { adapter, artwork };
	expect(activityCategory("pull-requests", grammar).headline.noun.one).toBe(`${noun} merged`);
	expect(countPhrase("PULL_REQUEST_OPENED", 3, grammar)).toBe(`3 ${noun}s opened`);
	expect(activityCategory("reviews", grammar).headline.noun.many).toBe(`${noun}s reviewed`);
	expect(activityTile("pull-requests", grammar).ink).toBe(
		artwork?.state?.("scm.pull_request", "MERGED")?.ink,
	);
	expect(activityTile("issues", grammar).ink).toBe(artwork?.state?.("scm.issue", "OPEN")?.ink);
	expect(activityKind("PULL_REQUEST_MERGED", { adapter }).icon).toBe(adapter?.mark);
	expect(activityKind("PULL_REQUEST_MERGED", grammar).icon).toBe(
		artwork?.state?.("scm.pull_request", "MERGED")?.icon,
	);
	expect(activityKind("ISSUE_CLOSED", grammar).icon).toBe(
		artwork?.state?.("scm.issue", "CLOSED")?.icon,
	);
	expect(activityKind("REVIEW_APPROVED", grammar).icon).toBe(
		artwork?.state?.("scm.pull_request_review", "APPROVED")?.icon,
	);
});
describe("ACTIVITY_KINDS", () => {
	it("lists every kind the registry defines, in the registry's order", () => {
		expect(ACTIVITY_KINDS).toStrictEqual(Object.keys(ACTIVITY_KIND_DEFS));
	});
});

describe("countPhrase and actionPhrase", () => {
	it("count a comment and name a lifecycle event, without assuming a single source", () => {
		expect(countPhrase("CODE_COMMENTED", 1)).toBe("1 comment on code");
		expect(countPhrase("PULL_REQUEST_MERGED", 3)).toBe("3 pieces of work merged");
		expect(actionPhrase({ kind: "REVIEW_COMMENTED", count: 1 })).toBe("commented");
		expect(actionPhrase({ kind: "REVIEW_APPROVED", count: 2 })).toBe("approved 2 times");
	});
});

describe("ACTIVITY_CATEGORY_DEFS", () => {
	it("leads reviews with each pull request reviewed once, not with the verdicts", () => {
		const tally = tallyOf(
			{
				activeWeeks: 1,
				comments: 5,
				contributions: 7,
				issuesOpened: 1,
				peopleHelped: 2,
				pullRequestsMerged: 1,
				pullRequestsOpened: 2,
				pullRequestsReviewed: 4,
			},
			{
				approvals: 5,
				changeRequests: 2,
				codeComments: 3,
				commentReviews: 1,
				discussionComments: 2,
				issuesClosed: 0,
				pullRequestsClosed: 0,
			},
		);
		expect(ACTIVITY_CATEGORY_DEFS.reviews.headline.count(tally)).toBe(4);
		expect(tallyActions(tally, ACTIVITY_CATEGORY_DEFS.reviews.chips)).toStrictEqual([
			{ kind: "REVIEW_APPROVED", count: 5 },
			{ kind: "REVIEW_CHANGES_REQUESTED", count: 2 },
			{ kind: "REVIEW_COMMENTED", count: 1 },
		]);
		expect(ACTIVITY_CATEGORY_DEFS.comments.headline.count(tally)).toBe(5);
	});
});

it("gives a new activity kind a neutral singular and plural", () => {
	const activity = definitionFor(ACTIVITY_KIND_DEFS, "NEW_ACTIVITY", UNKNOWN_ACTIVITY_KIND_DEF);
	expect(activity.noun).toStrictEqual({
		one: "unknown activity",
		many: "unknown activities",
	});
});
