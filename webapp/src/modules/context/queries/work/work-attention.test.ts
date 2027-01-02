import { describe, expect, it } from "vitest";

import type { WorkItemRow } from "@/api/types.gen";
import { apiPull, openPull } from "@/domain/items/token-fixtures";

import { attentionOf } from "./work-attention";

const row = (id: string, status: string, waitingSince?: Date): WorkItemRow => ({
	id,
	type: "github.pull_request",
	reference: openPull,
	status,
	people: [],
	waitingSince,
});

describe("attentionOf", () => {
	it("puts the reviews that are asked of the reader first, each row with its reason", () => {
		const asked = new Date("2026-12-30T09:00:00Z");
		const { items, more } = attentionOf({
			reviews: { content: [row("1", "review", asked), row("2", "review")] },
			// Work 1 asks the reader by name and through their team.
			teamReviews: { content: [row("1", "review"), row("6", "review")] },
			returned: {
				content: [row("3", "failed"), { ...row("4", "changes"), reference: apiPull }],
				nextCursor: "next",
			},
			approved: { content: [row("5", "merge")] },
		});
		expect(
			items.map(({ id, reason, reviewRequestedAt }) => [id, reason, reviewRequestedAt]),
		).toStrictEqual([
			["1", "requests", asked],
			["2", "requests", undefined],
			["6", "requests", undefined],
			["3", "failed", undefined],
			["4", "changes", undefined],
			["5", "approved", undefined],
		]);
		expect(more).toStrictEqual(["returned"]);
	});

	it("shows work once when its status changes between two reads", () => {
		const { items } = attentionOf({
			reviews: { content: [] },
			teamReviews: { content: [] },
			returned: { content: [row("1", "failed")] },
			approved: { content: [row("1", "merge"), row("2", "merge")] },
		});
		expect(items.map(({ id, reason }) => [id, reason])).toStrictEqual([
			["1", "failed"],
			["2", "approved"],
		]);
	});
});
