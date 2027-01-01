import type {
	WorkSource,
	IntegrationCatalogEntry,
	ScopeWords,
	ConnectionDetail,
	ConnectionProgress,
	FeedbackModeRollup,
} from "@/api/types.gen";
import { workSourceSetup } from "@/areas/organizations/workspaces/vocabulary/work-source-setup";
import type { WorkspaceSetupStatus } from "@/areas/organizations/workspaces/vocabulary/workspace-setup-status-defs";
import { workSourceSettings } from "@/domain/integrations/setup";
import { isAvailableReference, isVisibleReference, refKey } from "@/domain/items/item-reference";
import {
	FEEDBACK_MODE_DESCRIPTIONS,
	FEEDBACK_MODE_LABELS,
	type FeedbackMode,
} from "@/domain/learning/practice-feedback-mode";
import { andList } from "@/lib/text";
import { count } from "@/domain/items/work-nouns";

/** A fact whose read failed. Its row says so and never reads as set up. */
interface Unknown {
	status: "unknown";
}

export type SyncFact =
	| Unknown
	| { status: "empty" }
	| { status: "syncing"; percent?: number }
	/** Connected and never synced, with no sync running now. */
	| { status: "waiting" }
	| { status: "synced"; total: number };

/**
 * The progress of a connection, claimed only as far as the server's answer proves it. "Synced" needs
 * every resource synced and none failing; a successful job alone does not prove it, since it can
 * finish with warnings or predate a resource added later.
 */
export function syncFact(progress: ConnectionProgress | undefined): SyncFact {
	if (progress === undefined) {
		return { status: "unknown" };
	}
	const { total, pending, errored } = progress.included;
	if (total > 0 && pending === 0 && errored === 0) {
		return { status: "synced", total };
	}
	const job = progress.activeJob;
	if (job?.status === "RUNNING") {
		const { itemsProcessed, itemsTotal } = job;
		return {
			status: "syncing",
			percent:
				itemsProcessed === undefined || itemsTotal === undefined || itemsTotal === 0
					? undefined
					: Math.floor((100 * itemsProcessed) / itemsTotal),
		};
	}
	if (job?.status === "PENDING" || progress.lastSuccessfulSyncAt === undefined) {
		return { status: "waiting" };
	}
	// A sync finished and found nothing to sync. Pending or failing resources after an earlier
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

export type FeedbackModeFact = Unknown | ({ status: "known" } & FeedbackModeRollup);

export type FirstReviewFact = Unknown | { status: "none" } | { status: "done" };

/** What decides whether members get value from the workspace, each fact read from the server. */
export interface WorkspaceSetupFacts {
	sources?: SetupSource[];
	practiceReviews: PracticeReviewsFact;
	practices: PracticesFact;
	reviewModel: ReviewModelFact;
	feedbackMode: FeedbackModeFact;
	firstReview: FirstReviewFact;
}

export type WorkspaceSetupRowId = keyof WorkspaceSetupFacts;

export interface WorkspaceSetupRow {
	id: WorkspaceSetupRowId;
	reference?: WorkSource["reference"];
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

interface SetupSource extends WorkSource {
	scope?: ScopeWords;
	progress?: SyncFact;
}

function sourceKey({ reference }: Pick<WorkSource, "reference">) {
	return isAvailableReference(reference) ? refKey(reference) : undefined;
}

/** Each source with the progress of its own connection, where its tool's summary shows one. */
export function setupSources(
	sources?: WorkSource[],
	catalog?: IntegrationCatalogEntry[],
	connections?: Pick<ConnectionDetail, "reference" | "state" | "progress">[],
): SetupSource[] | undefined {
	const scopes = new Map(catalog?.map((entry) => [sourceKey(entry), entry.scope]));
	const active = new Map(
		connections
			?.filter((connection) => connection.state === "ACTIVE")
			.map((connection) => [sourceKey(connection), connection]),
	);
	return sources?.map((source) => {
		const { reference } = source;
		const key = sourceKey(source);
		if (key === undefined || !isAvailableReference(reference)) {
			return source;
		}
		const connection = active.get(key);
		const showsProgress =
			connection !== undefined &&
			workSourceSettings(reference.origin.provider).syncProgress === true;
		return {
			...source,
			scope: scopes.get(key),
			progress: showsProgress ? syncFact(connection.progress) : undefined,
		};
	});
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
				"Choose a review model so Hephaestus can answer questions in shared threads, including Slack channels. Until then, only practices that need no model can run.",
			);
}

function feedbackModeRow(fact: FeedbackModeFact): WorkspaceSetupRow {
	const title = "Feedback mode";
	if (fact.status === "unknown") {
		return row("feedbackMode", title, "unknown", UNKNOWN_SUMMARY);
	}
	// An unset mode always disables the work copy, even if a stored switch is on.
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
	const used = counts.filter(([, total]) => total > 0);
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
			([mode, total]) =>
				`${FEEDBACK_MODE_LABELS[mode].toLowerCase()} for ${total} ${total === 1 ? "practice" : "practices"}`,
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
				"Review complete. Members can see what it found on their Practices pages.",
			);
		}
	}
}

function sourceRows({ sources }: WorkspaceSetupFacts): WorkspaceSetupRow[] {
	if (sources === undefined) {
		return [row("sources", "Tools", "unknown", UNKNOWN_SUMMARY)];
	}
	if (sources.length === 0) {
		return [{ id: "sources", title: "Tools", ...workSourceSetup() }];
	}
	const peers = sources.map(({ reference }) => reference);
	return sources.map((source): WorkspaceSetupRow => {
		const { reference, progress } = source;
		if (!isVisibleReference(reference)) {
			return { id: "sources", title: "Unavailable connection", ...workSourceSetup(source) };
		}
		const { scope } = workSourceSettings(reference.origin.provider, source.scope);
		const { status, summary } = workSourceSetup(source, peers, scope);
		const result = {
			id: "sources",
			reference,
			title: scope?.many ?? "",
			status,
			summary,
		} satisfies WorkspaceSetupRow;
		if (status === "done" && progress?.status === "synced" && scope) {
			result.summary = `${count(progress.total, scope)} synced.`;
		}
		if (status === "in-progress" && progress?.status === "waiting") {
			result.summary = "Waiting for the first sync. Work appears when it finishes.";
		}
		if (
			status === "in-progress" &&
			progress?.status === "syncing" &&
			progress.percent !== undefined
		) {
			result.summary = `Syncing · ${progress.percent}%. Work appears after the first sync.`;
		}
		return result;
	});
}

/** The task list, one row for each fact, in the order an admin sets them up. */
export function workspaceSetupRows(facts: WorkspaceSetupFacts): WorkspaceSetupRow[] {
	return [
		...sourceRows(facts),
		practiceReviewsRow(facts.practiceReviews),
		practicesRow(facts.practices),
		reviewModelRow(facts.reviewModel),
		feedbackModeRow(facts.feedbackMode),
		firstReviewRow(facts.firstReview),
	];
}

/** Whether no fact could be read at all, so the summary has nothing to show. */
export function setupUnreadable(facts: WorkspaceSetupFacts): boolean {
	return workspaceSetupRows(facts).every((setupRow) => setupRow.status === "unknown");
}
