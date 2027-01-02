import {
	UNKNOWN_SETUP_SUMMARY,
	type WorkspaceSetupRow,
	type WorkspaceSetupRowId,
} from "@/domain/workspaces/workspace-setup-row";
import type { WorkspaceSetupStatus } from "@/domain/workspaces/workspace-setup-status-defs";

/** A fact whose read failed. Its row says so and never reads as set up. */
interface Unknown {
	status: "unknown";
}

export type PracticeReviewsFact =
	| Unknown
	| { status: "off" }
	| { status: "on"; automatic: boolean; onRequest: boolean };

export type PracticesFact = Unknown | { status: "known"; count: number };

/** Whether a review model serves members, from `reviewModelServes`. */
export type ReviewModelFact = Unknown | { status: "known"; serves: boolean };

export type FirstReviewFact = Unknown | { status: "none" } | { status: "done" };

/** What decides whether members get value from the workspace, each fact read from the server. */
export interface WorkspaceSetupFacts {
	/** One row for each tool, or one that says there is none. */
	sources: readonly WorkspaceSetupRow[];
	practiceReviews: PracticeReviewsFact;
	practices: PracticesFact;
	reviewModel: ReviewModelFact;
	feedbackMode: WorkspaceSetupRow;
	firstReview: FirstReviewFact;
}

function row(
	id: WorkspaceSetupRowId,
	title: string,
	status: WorkspaceSetupStatus,
	summary: string,
): WorkspaceSetupRow {
	return { id, title, status, summary };
}

function practiceReviewsRow(fact: PracticeReviewsFact): WorkspaceSetupRow {
	const title = "Practice reviews";
	if (fact.status === "unknown") {
		return row("practiceReviews", title, "unknown", UNKNOWN_SETUP_SUMMARY);
	}
	if (fact.status === "off") {
		return row(
			"practiceReviews",
			title,
			"to-do",
			"Off. Turn on practice reviews to review members’ work.",
		);
	}
	if (fact.automatic) {
		return row(
			"practiceReviews",
			title,
			"done",
			fact.onRequest
				? "Reviews start automatically or on request."
				: "Reviews start automatically.",
		);
	}
	return fact.onRequest
		? row("practiceReviews", title, "incomplete", "Reviews start only on request.")
		: row(
				"practiceReviews",
				title,
				"to-do",
				"No review trigger is active. Turn on automatic reviews or reviews on request.",
			);
}

function practicesRow(fact: PracticesFact): WorkspaceSetupRow {
	const title = "Practices";
	if (fact.status === "unknown") {
		return row("practices", title, "unknown", UNKNOWN_SETUP_SUMMARY);
	}
	return fact.count === 0
		? row("practices", title, "to-do", "None yet. Create a practice.")
		: row(
				"practices",
				title,
				"done",
				fact.count === 1 ? "1 practice." : `${fact.count} practices.`,
			);
}

function reviewModelRow(fact: ReviewModelFact): WorkspaceSetupRow {
	const title = "Review model";
	if (fact.status === "unknown") {
		return row("reviewModel", title, "unknown", UNKNOWN_SETUP_SUMMARY);
	}
	return fact.serves
		? row(
				"reviewModel",
				title,
				"done",
				"Ready. No AI excludes a member’s work from reviews. In-house limits reviews to in-house models.",
			)
		: row(
				"reviewModel",
				title,
				"to-do",
				"Choose a review model so Hephaestus can answer questions in shared threads. Until then, only practices that need no model can run.",
			);
}

function firstReviewRow(fact: FirstReviewFact): WorkspaceSetupRow {
	const title = "First review";
	switch (fact.status) {
		case "unknown": {
			return row("firstReview", title, "unknown", UNKNOWN_SETUP_SUMMARY);
		}
		case "none": {
			return row("firstReview", title, "to-do", "None yet.");
		}
		case "done": {
			return row(
				"firstReview",
				title,
				"done",
				"Review complete. Members can see what it found on their Practices pages.",
			);
		}
	}
}

/** The task list, one row for each fact, in the order an admin sets them up. */
export function workspaceSetupRows(facts: WorkspaceSetupFacts): WorkspaceSetupRow[] {
	return [
		...facts.sources,
		practiceReviewsRow(facts.practiceReviews),
		practicesRow(facts.practices),
		reviewModelRow(facts.reviewModel),
		facts.feedbackMode,
		firstReviewRow(facts.firstReview),
	];
}

/** Whether no fact could be read at all, so the summary has nothing to show. */
export function setupUnreadable(facts: WorkspaceSetupFacts): boolean {
	return workspaceSetupRows(facts).every((setupRow) => setupRow.status === "unknown");
}
