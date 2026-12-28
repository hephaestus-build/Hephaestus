import type {
	ConnectionSyncStatus,
	FeedbackModeRollup,
	IntegrationCatalogEntry,
} from "@/api/types.gen";
import type { WorkspaceSetupStatus } from "@/areas/workspaces/vocabulary/workspace-setup-status-defs";
import {
	FEEDBACK_MODE_DESCRIPTIONS,
	FEEDBACK_MODE_LABELS,
	type FeedbackMode,
} from "@/lib/practice-feedback-mode";
import { integrationDetail } from "@/lib/provider/integration-details";
import { andList, capitalise } from "@/lib/text";

/** A fact whose read failed. Its row says so and never reads as set up. */
interface Unknown {
	status: "unknown";
}

export type RepositoriesFact =
	| Unknown
	| { status: "not-connected" }
	| { status: "problem" }
	| { status: "waiting-for-event" }
	| { status: "receiving-events" }
	| { status: "empty" }
	| { status: "syncing"; percent?: number }
	/** Connected and never synced, with no sync running now. */
	| { status: "waiting" }
	| { status: "paired"; reviewed: boolean }
	| { status: "synced"; repositories: number };

/**
 * The repositories fact, claimed only as far as the server's sync status proves it. "Synced" needs
 * every repository synced and none failing; a successful job alone does not prove it, since it can
 * finish with warnings or predate a repository added later.
 */
export function repositoriesFact(
	catalog: readonly IntegrationCatalogEntry[] | undefined,
	scmKind: IntegrationCatalogEntry["kind"] | undefined,
	status: ConnectionSyncStatus | undefined,
): RepositoriesFact {
	if (catalog === undefined || scmKind === undefined) {
		return { status: "unknown" };
	}
	const entry = catalog.find((candidate) => candidate.kind === scmKind);
	if (entry?.problem != null) {
		return { status: "problem" };
	}
	if (
		entry === undefined ||
		entry.connectionState !== "ACTIVE" ||
		entry.connectionId === undefined
	) {
		return { status: "not-connected" };
	}
	if (status === undefined) {
		return { status: "unknown" };
	}
	if (entry.kind === "FIGMA" && !status.backfillSupported) {
		return status.lastEventProcessedAt === undefined
			? { status: "waiting-for-event" }
			: { status: "receiving-events" };
	}
	const { total, pending, errored } = status.resourceCounts;
	if (errored > 0) {
		return { status: "problem" };
	}
	if (total > 0 && pending === 0 && errored === 0) {
		return { status: "synced", repositories: total };
	}
	if (status.activeJob?.status === "RUNNING") {
		return { status: "syncing", percent: status.backfill?.percent };
	}
	if (status.activeJob?.status === "PENDING" || status.lastSuccessfulSyncAt === undefined) {
		return { status: "waiting" };
	}
	// A sync finished and found nothing to sync. Pending or failing repositories after an earlier
	// sync cannot be judged from the counts alone.
	return total === 0 ? { status: "empty" } : { status: "unknown" };
}

export type PracticeReviewsFact =
	| Unknown
	| { status: "off" }
	| { status: "on"; automatic: boolean; onRequest: boolean };

export type PracticesFact = Unknown | { status: "known"; chosen: number };

/** Whether a review model serves members, from `reviewModelServes`. */
export type ReviewModelFact = Unknown | { status: "known"; serves: boolean };

export type FeedbackModeFact =
	| Unknown
	| { status: "results-only" }
	| ({ status: "known" } & FeedbackModeRollup);

export type FirstReviewFact = Unknown | { status: "none" } | { status: "done" };

/** What decides whether members get value from the workspace, each fact read from the server. */
export interface WorkspaceSetupFacts {
	repositories: RepositoriesFact;
	source?: { kind: string; name: string };
	practiceReviews: PracticeReviewsFact;
	practices: PracticesFact;
	reviewModel: ReviewModelFact;
	feedbackMode: FeedbackModeFact;
	firstReview: FirstReviewFact;
}

export type WorkspaceSetupRowId = Exclude<keyof WorkspaceSetupFacts, "source">;

export interface WorkspaceSetupRow {
	id: WorkspaceSetupRowId;
	title: string;
	status: WorkspaceSetupStatus;
	/** The fact in a sentence or two, such as "Syncing · 40%. Work appears after the first sync." */
	summary: string;
}

const UNKNOWN_SUMMARY = "We could not check the status.";

function row(
	id: WorkspaceSetupRowId,
	title: string,
	status: WorkspaceSetupStatus,
	summary: string,
): WorkspaceSetupRow {
	return { id, title, status, summary };
}

function repositoriesRow(
	fact: RepositoriesFact,
	source?: WorkspaceSetupFacts["source"],
): WorkspaceSetupRow {
	const service = integrationDetail(source?.kind);
	const { one: unit, many: units } = service.resource;
	const title = source === undefined ? "Work source" : capitalise(units);
	const connect =
		source === undefined
			? "Connect a source to bring work into the workspace."
			: `Connect ${source.name} to bring work into the workspace.`;
	switch (fact.status) {
		case "unknown": {
			return row("repositories", title, "unknown", UNKNOWN_SUMMARY);
		}
		case "problem": {
			return row(
				"repositories",
				title,
				"to-do",
				"Open the integration to check its connection or sync problem.",
			);
		}
		case "waiting-for-event": {
			return row("repositories", title, "in-progress", "Connected. Waiting for the first event.");
		}
		case "receiving-events": {
			return row(
				"repositories",
				title,
				"done",
				"Hephaestus has received work from this connection.",
			);
		}
		case "not-connected": {
			return row("repositories", title, "to-do", `Not connected. ${connect}`);
		}
		case "empty": {
			return row("repositories", title, "to-do", `Connected. Add a ${unit} to start syncing work.`);
		}
		case "waiting": {
			return row(
				"repositories",
				title,
				"in-progress",
				"Waiting for the first sync. Work appears when it finishes.",
			);
		}
		case "syncing": {
			return row(
				"repositories",
				title,
				"in-progress",
				`${fact.percent === undefined ? "Syncing" : `Syncing · ${fact.percent}%`}. Work appears after the first sync.`,
			);
		}
		case "paired": {
			return row(
				"repositories",
				title,
				fact.reviewed ? "done" : "to-do",
				service.personalSetup ?? "Each person connects their own account.",
			);
		}
		case "synced": {
			return row(
				"repositories",
				title,
				"done",
				`${fact.repositories} ${fact.repositories === 1 ? unit : units} synced.`,
			);
		}
	}
}

function practiceReviewsRow(fact: PracticeReviewsFact): WorkspaceSetupRow {
	const title = "Practice reviews";
	if (fact.status === "unknown") {
		return row("practiceReviews", title, "unknown", UNKNOWN_SUMMARY);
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
		? row("practiceReviews", title, "done", "Reviews start only on request.")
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
		return row("practices", title, "unknown", UNKNOWN_SUMMARY);
	}
	return fact.chosen === 0
		? row("practices", title, "to-do", "None chosen. Add practices from the catalog.")
		: row("practices", title, "done", `${fact.chosen} chosen.`);
}

function reviewModelRow(fact: ReviewModelFact): WorkspaceSetupRow {
	const title = "Review model";
	if (fact.status === "unknown") {
		return row("reviewModel", title, "unknown", UNKNOWN_SUMMARY);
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
				"Only practices that need no model can run until a review model is ready.",
			);
}

function feedbackModeRow(fact: FeedbackModeFact): WorkspaceSetupRow {
	const title = "Feedback mode";
	if (fact.status === "unknown") {
		return row("feedbackMode", title, "unknown", UNKNOWN_SUMMARY);
	}
	if (fact.status === "results-only") {
		return row("feedbackMode", title, "done", "Reviews record results for the selected practices.");
	}
	// Set up means an admin chose a default mode, with the work copy on or off. With no choice, nothing is
	// posted on the work.
	if (!fact.defaultModeChosen) {
		return row(
			"feedbackMode",
			title,
			"incomplete",
			"Choose a default feedback mode. Until then, Hephaestus posts nothing on the work.",
		);
	}
	const counts: [FeedbackMode, number][] = [
		["AUTOMATIC", fact.automatic + fact.automaticWorkCopyOff],
		["OFF", fact.off],
		["ON_REQUEST", fact.onRequest],
	];
	const used = counts.filter(([, count]) => count > 0);
	let summary: string;
	if (used.length <= 1) {
		// With no practice yet, the workspace default is what the first practices get.
		const mode = used[0]?.[0] ?? fact.defaultMode;
		if (mode === "AUTOMATIC") {
			summary = "Automatic. Feedback reaches practice pages and conversations.";
		} else {
			summary = `${FEEDBACK_MODE_LABELS[mode]}. ${FEEDBACK_MODE_DESCRIPTIONS[mode]}`;
		}
	} else {
		const parts = used.map(
			([mode, count]) =>
				`${FEEDBACK_MODE_LABELS[mode].toLowerCase()} for ${count} ${count === 1 ? "practice" : "practices"}`,
		);
		const list = andList.format(parts);
		summary = `${list.charAt(0).toUpperCase()}${list.slice(1)}.`;
	}
	summary += workCopySentence(fact, used.length === 0);
	return row("feedbackMode", title, "done", summary);
}

// Only Automatic posts on the work, so the sentence follows the Automatic practices, not the workspace switch alone:
// a group or practice can turn its copy off under a workspace that has it on.
function workCopySentence(
	fact: Extract<FeedbackModeFact, { status: "known" }>,
	noPractices: boolean,
): string {
	const automatic = fact.automatic + fact.automaticWorkCopyOff;
	if (automatic === 0) {
		if (!noPractices || fact.defaultMode !== "AUTOMATIC") {
			return "";
		}
		return fact.defaultWorkCopyEnabled
			? " Hephaestus posts copies on the work."
			: " Hephaestus posts no copies on the work.";
	}
	if (fact.automaticWorkCopyOff === 0) {
		return " Hephaestus posts copies on the work.";
	}
	if (fact.automatic === 0) {
		return " Hephaestus posts no copies on the work.";
	}
	return ` Hephaestus posts copies on the work for ${fact.automatic} of ${automatic} Automatic practices.`;
}

function firstReviewRow(fact: FirstReviewFact): WorkspaceSetupRow {
	const title = "First review";
	switch (fact.status) {
		case "unknown": {
			return row("firstReview", title, "unknown", UNKNOWN_SUMMARY);
		}
		case "none": {
			return row("firstReview", title, "to-do", "None yet.");
		}
		case "done": {
			return row(
				"firstReview",
				title,
				"done",
				"Review complete. Members can see results on their Practices pages.",
			);
		}
	}
}

/** The task list, one row for each fact, in the order an admin sets them up. */
export function workspaceSetupRows(facts: WorkspaceSetupFacts): WorkspaceSetupRow[] {
	const service = integrationDetail(facts.source?.kind);
	return [
		repositoriesRow(facts.repositories, facts.source),
		practiceReviewsRow(facts.practiceReviews),
		practicesRow(facts.practices),
		reviewModelRow(facts.reviewModel),
		...(service.observationsOnly === true || service.personalSetup !== undefined
			? []
			: [feedbackModeRow(facts.feedbackMode)]),
		firstReviewRow(facts.firstReview),
	];
}

/** Whether no fact could be read at all, so the summary has nothing to show. */
export function setupUnreadable(facts: WorkspaceSetupFacts): boolean {
	return workspaceSetupRows(facts).every((setupRow) => setupRow.status === "unknown");
}
