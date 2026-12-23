import type { FeedbackModeAssignment, FeedbackModeRollup } from "@/api/types.gen";

import { andList } from "@/lib/text";

export type FeedbackMode = FeedbackModeAssignment["effective"];

/** The level that set a feedback mode. A practice inherits from its group, then the workspace. */
export type FeedbackModeLevel = FeedbackModeAssignment["source"];

/**
 * A mode that a count holds. Approve first ended, so a stored practice in it counts as Automatic,
 * as the server does.
 */
export type CountedFeedbackMode = Exclude<FeedbackMode, "APPROVE_FIRST">;

/** Every mode a practice can be in, in the order that counts list them. */
export const FEEDBACK_MODES = [
	"OFF",
	"ON_REQUEST",
	"AUTOMATIC",
] as const satisfies readonly CountedFeedbackMode[];

/**
 * The modes the admin consoles offer. On request joins them with its destination settings.
 * Approve first ended at the cutover, so no picker offers it. The server still reports it for
 * history.
 */
export const FEEDBACK_MODE_ORDER = ["OFF", "AUTOMATIC"] as const satisfies readonly FeedbackMode[];

export const FEEDBACK_MODE_LABELS: Record<FeedbackMode, string> = {
	OFF: "Off",
	ON_REQUEST: "On request",
	APPROVE_FIRST: "Approve first",
	AUTOMATIC: "Automatic",
};

export const FEEDBACK_MODE_DESCRIPTIONS: Record<FeedbackMode, string> = {
	OFF: "Off stops feedback on the work, on practice pages, and in conversation. Reviews still run and record observations.",
	ON_REQUEST:
		"Reviews continue, but no feedback appears on the work, on practice pages, or in messages that Hephaestus starts.",
	APPROVE_FIRST:
		"Approve first has ended. No new feedback waits for approval, and no draft is posted.",
	AUTOMATIC:
		"Feedback reaches practice pages and conversations. A copy appears on the work only while Post on the work is on.",
};

/** What an Automatic scope does while its work copy is off. */
export const AUTOMATIC_WORK_COPY_OFF_DESCRIPTION =
	"Feedback reaches practice pages and conversations. Post on the work is off, so nothing is posted on the work.";

/** Whether a mode that sends feedback has its copy on the work turned off at some level. */
export function postsNothingOnTheWork(assignment: FeedbackModeAssignment): boolean {
	return assignment.effective === "AUTOMATIC" && !assignment.workCopyInEffect;
}

/** The description of the mode in force, true with the work copy on or off. */
export function feedbackModeDescription(assignment: FeedbackModeAssignment): string {
	return postsNothingOnTheWork(assignment)
		? AUTOMATIC_WORK_COPY_OFF_DESCRIPTION
		: FEEDBACK_MODE_DESCRIPTIONS[assignment.effective];
}

export const WORKSPACE_DEFAULT_SOURCE = "the workspace default";

/**
 * Where a feedback mode came from, relative to the level that shows it. A total answer, so a caller
 * cannot invent one.
 */
export type FeedbackModeSource = { kind: "inherited"; from: string } | { kind: "chosen" };

export function feedbackModeSourceOf(
	assignment: FeedbackModeAssignment,
	level: FeedbackModeLevel,
	inheritedFrom: string | null,
): FeedbackModeSource {
	if (assignment.source === level) {
		return { kind: "chosen" };
	}
	if (assignment.source === "WORKSPACE" || assignment.source === "INSTANCE") {
		return { kind: "inherited", from: WORKSPACE_DEFAULT_SOURCE };
	}
	return { kind: "inherited", from: inheritedFrom ?? "its group" };
}

export function feedbackModeSourceSentence(source: FeedbackModeSource): string {
	return source.kind === "inherited" ? `Follows ${source.from}` : "Set for this practice";
}

export function feedbackModeCounts(
	rollup: Pick<FeedbackModeRollup, "off" | "onRequest" | "automatic" | "automaticWorkCopyOff">,
): Record<CountedFeedbackMode, number> {
	return {
		OFF: rollup.off,
		ON_REQUEST: rollup.onRequest,
		// Automatic is a mode whether or not its copy on the work is on; the switch has its own sentence.
		AUTOMATIC: rollup.automatic + rollup.automaticWorkCopyOff,
	};
}

/** Empty when every Automatic practice posts on the work. */
export function workCopyOffSentence(automaticWorkCopyOff: number): string {
	if (automaticWorkCopyOff === 0) {
		return "";
	}
	return automaticWorkCopyOff === 1
		? "1 automatic practice posts nothing on the work."
		: `${automaticWorkCopyOff} automatic practices post nothing on the work.`;
}

export interface FeedbackModeCount {
	feedbackMode: CountedFeedbackMode;
	count: number;
}

export function feedbackModeDistribution(
	counts: Record<CountedFeedbackMode, number>,
): FeedbackModeCount[] {
	return FEEDBACK_MODES.map((feedbackMode) => ({
		feedbackMode,
		count: counts[feedbackMode],
	})).filter(({ count }) => count > 0);
}

export function feedbackModeTotal(counts: Record<CountedFeedbackMode, number>): number {
	return FEEDBACK_MODES.reduce((total, feedbackMode) => total + counts[feedbackMode], 0);
}

export function feedbackModeDistributionSentence(
	counts: Record<CountedFeedbackMode, number>,
): string {
	const parts = feedbackModeDistribution(counts).map(
		({ feedbackMode, count }) =>
			`${count} set to ${FEEDBACK_MODE_LABELS[feedbackMode].toLowerCase()}`,
	);
	if (parts.length === 0) {
		return "No practices yet.";
	}
	const total = feedbackModeTotal(counts);
	return `${total} ${total === 1 ? "practice" : "practices"}: ${andList.format(parts)}.`;
}
