import { describe, expect, it } from "vitest";

import type { Reviewer, WorkItem } from "@/api/types.gen";
import { exampleReference } from "@/stories/integrations/test-data";

import { bySource, groupOpenWork, OPEN_WORK_GROUPS } from "./open-work-groups";

const person = (login: "ada" | "bob" | "chen", id = { ada: 1, bob: 2, chen: 3 }[login]) => ({
	id,
	login,
	reference: exampleReference({
		provider: "GITHUB",
		kind: "person",
		id: String(id),
		nativeLabel: login,
	}),
});

const reviewer = (login: "ada" | "bob" | "chen", state: Reviewer["state"]): Reviewer => ({
	user: person(login),
	state,
});

function pullRequest(id: number, overrides: Partial<WorkItem> = {}): WorkItem {
	return {
		id,
		type: "PULL_REQUEST",
		reference: exampleReference({
			provider: "GITHUB",
			kind: "scm.pull_request",
			id: String(id),
			nativeLabel: `#${id}`,
		}),
		state: "OPEN",
		isDraft: false,
		...overrides,
	};
}

/** The group each pull request landed in, by id. */
function groupsOf(work: {
	reviewRequests?: WorkItem[];
	teamReviewRequests?: WorkItem[];
	pullRequests?: WorkItem[];
}): Record<number, string> {
	const groups = groupOpenWork({
		viewerId: 1,
		reviewRequests: { content: work.reviewRequests ?? [], hasMore: false },
		teamReviewRequests: { content: work.teamReviewRequests ?? [], hasMore: false },
		pullRequests: { content: work.pullRequests ?? [], hasMore: false },
	});
	return Object.fromEntries(
		OPEN_WORK_GROUPS.flatMap((group) => groups[group].map((item) => [item.id, group])),
	);
}

function requestFrom(provider: string, sourceKey: string, host: string, id = 1) {
	return pullRequest(id, {
		reference: exampleReference({
			provider,
			sourceKey,
			host,
			kind: "scm.pull_request",
			id: String(id),
		}),
	});
}

describe("bySource", () => {
	it("keeps local numbers, connections and servers independent in first-seen order", () => {
		const first = requestFrom("GITLAB", "one", "code.example.org");
		const hub = requestFrom("GITHUB", "one", "code.example.org");
		const second = requestFrom("GITLAB", "two", "code.example.org");
		const mirror = requestFrom("GITLAB", "one", "mirror.example.org");
		const later = requestFrom("GITLAB", "one", "code.example.org", 2);
		const lists = bySource([first, hub, second, mirror, later]);
		expect(Array.from(lists.values(), (list) => list.items)).toStrictEqual([
			[first, later],
			[hub],
			[second],
			[mirror],
		]);
		expect(Array.from(lists.values(), (list) => list.ordinal)).toStrictEqual([
			"1 of 2",
			undefined,
			"2 of 2",
			undefined,
		]);
	});

	it("does not borrow a provider from a neighboring row or a hidden reference", () => {
		const known = pullRequest(1);
		const hidden = pullRequest(2, { reference: { availability: "UNAVAILABLE" } });
		const future = pullRequest(3, { reference: { ...known.reference, availability: "UNKNOWN" } });
		const lists = bySource([hidden, known, future]);
		expect([...lists.values()]).toMatchObject([
			{ origin: undefined, items: [hidden, future] },
			{ origin: { provider: "GITHUB" }, items: [known] },
		]);
	});
});

describe("groupOpenWork", () => {
	it("does not attribute another person’s review to the viewer when their logins match", () => {
		expect(
			groupsOf({
				reviewRequests: [
					pullRequest(1, { reviewers: [{ user: person("ada", 7), state: "APPROVED" }] }),
				],
			}),
		).toStrictEqual({ 1: "review-requested" });
	});

	it("keeps a review request that nobody has settled as one that needs you", () => {
		expect(
			groupsOf({
				reviewRequests: [
					pullRequest(1, { reviewers: [reviewer("ada", "REQUESTED")] }),
					pullRequest(2, {
						reviewers: [reviewer("bob", "COMMENTED"), reviewer("ada", "REQUESTED")],
					}),
					pullRequest(3, {
						reviewDecision: "REVIEW_REQUIRED",
						reviewers: [reviewer("bob", "APPROVED")],
					}),
				],
			}),
		).toStrictEqual({ 1: "review-requested", 2: "review-requested", 3: "review-requested" });
	});

	it("folds a review request away once another reviewer approved it or asked for changes", () => {
		expect(
			groupsOf({
				reviewRequests: [
					pullRequest(1, {
						reviewDecision: "APPROVED",
						reviewers: [reviewer("bob", "APPROVED"), reviewer("ada", "REQUESTED")],
					}),
					pullRequest(2, {
						reviewers: [reviewer("chen", "CHANGES_REQUESTED"), reviewer("ada", "REQUESTED")],
					}),
				],
			}),
		).toStrictEqual({ 1: "covered", 2: "covered" });
	});

	it("never lets your own earlier review cover the request you were asked again for", () => {
		expect(
			groupsOf({
				reviewRequests: [
					// GitHub: your earlier approval set the decision, then the author asked you again.
					pullRequest(1, {
						reviewDecision: "APPROVED",
						reviewers: [reviewer("ada", "REQUESTED"), reviewer("bob", "COMMENTED")],
					}),
					// An approval that is still only yours, after the author asked you again.
					pullRequest(2, {
						reviewDecision: "APPROVED",
						reviewers: [reviewer("ada", "REQUESTED")],
					}),
				],
			}),
		).toStrictEqual({ 1: "review-requested", 2: "review-requested" });
	});

	it("covers by what it can see: the decision and the other reviewers' states", () => {
		expect(
			groupsOf({
				reviewRequests: [
					// Documents a limit: the decision does not say whether it still counts your own earlier
					// approval, so another reviewer's approval covers the request either way.
					pullRequest(1, {
						reviewDecision: "APPROVED",
						reviewers: [reviewer("ada", "REQUESTED"), reviewer("bob", "APPROVED")],
					}),
					// No decision, as where the branch requires no review: an approval does not cover.
					pullRequest(2, {
						reviewers: [reviewer("ada", "REQUESTED"), reviewer("bob", "APPROVED")],
					}),
					pullRequest(3, {
						reviewers: [reviewer("ada", "REQUESTED"), reviewer("chen", "CHANGES_REQUESTED")],
					}),
				],
			}),
		).toStrictEqual({ 1: "covered", 2: "review-requested", 3: "covered" });
	});

	it("keeps a request you already approved or asked changes on apart, as reviewed by you", () => {
		expect(
			groupsOf({
				reviewRequests: [
					pullRequest(1, { reviewers: [reviewer("ada", "APPROVED")] }),
					pullRequest(2, {
						reviewDecision: "APPROVED",
						reviewers: [reviewer("ada", "CHANGES_REQUESTED"), reviewer("bob", "APPROVED")],
					}),
					// A comment is not a verdict: the request still needs you.
					pullRequest(3, { reviewers: [reviewer("ada", "COMMENTED")] }),
					// Asked again after a verdict, as GitHub records it: a plain request.
					pullRequest(4, { reviewers: [reviewer("ada", "REQUESTED")] }),
					// Someone else's verdict never counts as yours.
					pullRequest(5, {
						reviewers: [reviewer("bob", "APPROVED"), reviewer("ada", "REQUESTED")],
					}),
				],
			}),
		).toStrictEqual({
			1: "reviewed",
			2: "reviewed",
			3: "review-requested",
			4: "review-requested",
			5: "review-requested",
		});
	});

	it("keeps a request to one of your teams apart from those to you, whatever its reviews say", () => {
		const platform = {
			id: 5,
			reference: exampleReference({ provider: "GITHUB", kind: "team", id: "5", title: "Platform" }),
		};
		expect(
			groupsOf({
				reviewRequests: [pullRequest(1)],
				teamReviewRequests: [
					pullRequest(2, { requestedTeams: [platform] }),
					pullRequest(3, { requestedTeams: [platform], reviewDecision: "APPROVED" }),
				],
			}),
		).toStrictEqual({ 1: "review-requested", 2: "team-requested", 3: "team-requested" });
	});

	it("returns your pull request to you on a request for changes or a failing check", () => {
		expect(
			groupsOf({
				pullRequests: [
					pullRequest(1, { reviewDecision: "CHANGES_REQUESTED" }),
					pullRequest(2, { reviewers: [reviewer("bob", "CHANGES_REQUESTED")] }),
					pullRequest(3, { checks: "FAILURE", reviewDecision: "APPROVED" }),
				],
			}),
		).toStrictEqual({ 1: "returned", 2: "returned", 3: "returned" });
	});

	it("reads an approval from the decision, and from the reviewers only where there is none", () => {
		expect(
			groupsOf({
				pullRequests: [
					pullRequest(1, { reviewDecision: "APPROVED" }),
					pullRequest(2, {
						reviewers: [reviewer("bob", "APPROVED"), reviewer("chen", "REQUESTED")],
					}),
					pullRequest(3, {
						reviewDecision: "REVIEW_REQUIRED",
						reviewers: [reviewer("bob", "APPROVED")],
					}),
				],
			}),
		).toStrictEqual({ 1: "approved", 2: "approved", 3: "waiting" });
	});

	it("keeps drafts apart, whatever their checks say", () => {
		expect(
			groupsOf({
				pullRequests: [
					pullRequest(1, { isDraft: true, checks: "FAILURE" }),
					pullRequest(2, { reviewers: [reviewer("bob", "REQUESTED")] }),
				],
			}),
		).toStrictEqual({ 1: "drafts", 2: "waiting" });
	});

	it("puts every pull request in exactly one group, in the order the server listed them", () => {
		const reviewRequests = [pullRequest(1), pullRequest(2, { reviewDecision: "APPROVED" })];
		const pullRequests = [pullRequest(3, { isDraft: true }), pullRequest(4), pullRequest(5)];
		const groups = groupOpenWork({
			viewerId: 1,
			reviewRequests: { content: reviewRequests, hasMore: false },
			teamReviewRequests: { content: [], hasMore: false },
			pullRequests: { content: pullRequests, hasMore: false },
		});
		expect(OPEN_WORK_GROUPS.flatMap((group) => groups[group])).toHaveLength(5);
		expect(groups.waiting.map((work) => work.id)).toStrictEqual([4, 5]);
	});
});
