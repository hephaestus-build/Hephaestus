import { describe, expect, it } from "vitest";
import { exampleReference } from "@/stories/integrations/test-data";

import { ITEM_KIND } from "@/lib/item-kinds";

import { workSeenIn } from "@/integrations/items/feedback-work-kind";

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
			workSeenIn([ref(17), ref(20), ref(19), ref(17)])?.pieces.map((piece) => piece.id),
		).toStrictEqual(["17", "20", "19"]);
		expect(workSeenIn([ref(17), ref(20), ref(19), ref(17)])?.label).toBe(
			"Recurring in three pull requests",
		);
		expect(workSeenIn([ref(4, ITEM_KIND.pullRequest, "GITLAB")])?.label).toBe(
			"Recurring in one merge request",
		);
	});

	it("follows the kind the practice was tracked on", () => {
		expect(workSeenIn([ref(1, ITEM_KIND.issue), ref(2, ITEM_KIND.issue)])?.label).toBe(
			"Recurring in two issues",
		);
		expect(workSeenIn([ref(1, ITEM_KIND.thread, "SLACK")])?.label).toBe("Recurring in one thread");
	});

	it("only shows a tool-specific icon for work from one provider", () => {
		const merge = ref(2, ITEM_KIND.pullRequest, "GITLAB");
		expect(workSeenIn([merge])?.provider).toBe("GITLAB");
		expect(workSeenIn([ref(1), merge])?.provider).toBeUndefined();
	});

	it("uses reviewed work when the providers differ", () => {
		expect(workSeenIn([ref(1), ref(2, ITEM_KIND.pullRequest, "GITLAB")])?.kind).toBe(
			ITEM_KIND.pullRequest,
		);
		expect(workSeenIn([ref(1), ref(2, ITEM_KIND.pullRequest, "GITLAB")])?.label).toBe(
			"Recurring in two pieces of reviewed work",
		);
	});

	it("falls back to a neutral noun for mixed or unknown kinds", () => {
		expect(workSeenIn([ref(1), ref(2, ITEM_KIND.issue)])?.kind).toBeUndefined();
		expect(workSeenIn([ref(1), ref(2, ITEM_KIND.issue)])?.label).toBe(
			"Recurring in two pieces of reviewed work",
		);
		expect(workSeenIn([ref(1, "scm.wiki_page")])?.label).toBe("Recurring in one piece of work");
	});

	it("counts identical native IDs on two hosts separately", () => {
		expect(
			workSeenIn([
				ref(17, ITEM_KIND.pullRequest, "GITLAB", "one.example.com"),
				ref(17, ITEM_KIND.pullRequest, "GITLAB", "two.example.com"),
			])?.pieces,
		).toHaveLength(2);
	});
	it("does not infer the noun of unavailable work from a sibling", () => {
		expect(
			workSeenIn([
				ref(17),
				{ id: "18", kind: ITEM_KIND.pullRequest, reference: { availability: "UNAVAILABLE" } },
			])?.label,
		).toBe("Recurring in two pieces of reviewed work");
	});
	it("goes to digits from ten", () => {
		expect(workSeenIn(Array.from({ length: 12 }, (_, index) => ref(index)))?.label).toBe(
			"Recurring in 12 pull requests",
		);
	});

	it("says nothing without work", () => {
		expect(workSeenIn([])).toBeUndefined();
	});
});
