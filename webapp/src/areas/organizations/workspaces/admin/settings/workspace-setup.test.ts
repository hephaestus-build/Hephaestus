import { describe, expect, it } from "vitest";

import type { WorkspaceSetupRow } from "@/domain/workspaces/workspace-setup-row";

import { setupUnreadable, type WorkspaceSetupFacts, workspaceSetupRows } from "./workspace-setup";

/** A row that the owner of its fact supplies. */
const supplied = (
	id: WorkspaceSetupRow["id"],
	status: WorkspaceSetupRow["status"],
): WorkspaceSetupRow => ({ id, title: id, status, summary: "" });

const ready: WorkspaceSetupFacts = {
	sources: [supplied("sources", "done")],
	practiceReviews: { status: "on", automatic: true, onRequest: false },
	practices: { status: "known", chosen: 3 },
	reviewModel: { status: "known", serves: true },
	feedbackMode: supplied("feedbackMode", "done"),
	firstReview: { status: "none" },
};

const statusOf = (facts: WorkspaceSetupFacts) =>
	Object.fromEntries(workspaceSetupRows(facts).map((row) => [row.id, row.status]));

describe("workspace setup summary", () => {
	it("marks every row done once members can get reviews, except the first review still to do", () => {
		expect(statusOf(ready)).toStrictEqual({
			sources: "done",
			practiceReviews: "done",
			practices: "done",
			reviewModel: "done",
			feedbackMode: "done",
			firstReview: "to-do",
		});
	});

	it.each([
		["practiceReviews", "to-do", { practiceReviews: { status: "off" } }],
		[
			"practiceReviews",
			"to-do",
			{ practiceReviews: { status: "on", automatic: false, onRequest: false } },
		],
		["practices", "to-do", { practices: { status: "known", chosen: 0 } }],
		["reviewModel", "to-do", { reviewModel: { status: "known", serves: false } }],
	] satisfies [keyof WorkspaceSetupFacts, string, Partial<WorkspaceSetupFacts>][])(
		"leaves %s open as %s while members cannot get reviews",
		(id, status, change) => {
			expect(statusOf({ ...ready, ...change })[id]).toBe(status);
		},
	);

	it("marks a fact incomplete where only some members or some work miss out", () => {
		const partial: WorkspaceSetupFacts = {
			...ready,
			practiceReviews: { status: "on", automatic: false, onRequest: true },
		};
		expect(statusOf(partial)).toMatchObject({ practiceReviews: "incomplete" });
	});

	it("never reads an unknown fact as set up", () => {
		const unknown: WorkspaceSetupFacts = {
			...ready,
			practices: { status: "unknown" },
		};
		expect(statusOf(unknown).practices).toBe("unknown");
		expect(setupUnreadable(unknown)).toBe(false);
	});

	it("is unreadable only when no fact could be read", () => {
		const nothing: WorkspaceSetupFacts = {
			sources: [supplied("sources", "unknown")],
			practiceReviews: { status: "unknown" },
			practices: { status: "unknown" },
			reviewModel: { status: "unknown" },
			feedbackMode: supplied("feedbackMode", "unknown"),
			firstReview: { status: "unknown" },
		};
		expect(setupUnreadable(nothing)).toBe(true);
	});
});
