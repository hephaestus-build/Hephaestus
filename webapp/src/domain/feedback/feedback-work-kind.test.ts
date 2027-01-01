import { describe, expect, it } from "vitest";
import { exampleReference } from "@/stories/integrations/test-data";

import { ITEM_KIND } from "@/domain/items/item-kinds";

import { workSeenIn } from "@/domain/feedback/feedback-work-kind";

const ref = (
	id: number,
	kind: string = ITEM_KIND.pullRequest,
	provider = "GITHUB",
	host?: string,
) => ({
	id: String(id),
	kind,
	reference: exampleReference({ id: String(id), kind, provider, host }),
});

describe("workSeenIn", () => {
	it("names the provider's kind of work and counts each piece once", () => {
		expect(
			workSeenIn([ref(17), ref(20), ref(19), ref(17)])[0]?.pieces.map((piece) => piece.id),
		).toStrictEqual(["17", "20", "19"]);
		expect(workSeenIn([ref(17), ref(20), ref(19), ref(17)])[0]?.label).toBe(
			"Recurring in three pull requests",
		);
		expect(workSeenIn([ref(4, ITEM_KIND.pullRequest, "GITLAB")])[0]?.label).toBe(
			"Recurring in one merge request",
		);
	});

	it("follows the kind the practice was tracked on", () => {
		expect(workSeenIn([ref(1, ITEM_KIND.issue), ref(2, ITEM_KIND.issue)])[0]?.label).toBe(
			"Recurring in two issues",
		);
		expect(workSeenIn([ref(1, ITEM_KIND.thread, "SLACK")])[0]?.label).toBe(
			"Recurring in one thread",
		);
	});

	it("separates the native counts even when a kind or a noun is shared", () => {
		const groups = workSeenIn([
			ref(1),
			ref(2, ITEM_KIND.pullRequest, "GITLAB"),
			ref(3, ITEM_KIND.issue),
			ref(4, ITEM_KIND.issue, "GITLAB"),
			ref(1),
			ref(5),
		]);
		expect(groups.map(({ label }) => label)).toStrictEqual([
			"Recurring in two pull requests on GitHub",
			"Recurring in one merge request on GitLab",
			"Recurring in one issue on GitHub",
			"Recurring in one issue on GitLab",
		]);
		expect(groups[0]?.pieces.map((piece) => piece.id)).toStrictEqual(["1", "5"]);
	});

	it("keeps the descriptor of an unknown kind", () => {
		expect(workSeenIn([ref(1, "scm.wiki_page")])[0]?.label).toBe("Recurring in one piece of work");
	});

	it("counts identical native IDs on two hosts separately", () => {
		expect(
			workSeenIn([
				ref(17, ITEM_KIND.pullRequest, "GITLAB", "one.example.com"),
				ref(17, ITEM_KIND.pullRequest, "GITLAB", "two.example.com"),
			]).map(({ label }) => label),
		).toStrictEqual([
			"Recurring in one merge request on one.example.com",
			"Recurring in one merge request on two.example.com",
		]);
	});
	it("does not infer the noun of unavailable work from a sibling", () => {
		expect(
			workSeenIn([
				ref(17),
				{ id: "18", kind: ITEM_KIND.pullRequest, reference: { availability: "UNAVAILABLE" } },
			]).map(({ label }) => label),
		).toStrictEqual(["Recurring in one pull request", "Work unavailable"]);
	});
	it("goes to digits from ten", () => {
		expect(workSeenIn(Array.from({ length: 12 }, (_, index) => ref(index)))[0]?.label).toBe(
			"Recurring in 12 pull requests",
		);
	});

	it("says nothing without work", () => {
		expect(workSeenIn([])).toStrictEqual([]);
	});
});
