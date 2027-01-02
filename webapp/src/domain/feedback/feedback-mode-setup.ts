import type { FeedbackModeRollup } from "@/api/types.gen";
import {
	FEEDBACK_MODE_DESCRIPTIONS,
	FEEDBACK_MODE_LABELS,
	type FeedbackMode,
} from "@/domain/learning/practice-feedback-mode";
import {
	UNKNOWN_SETUP_SUMMARY,
	type WorkspaceSetupRow,
} from "@/domain/workspaces/workspace-setup-row";
import { andList } from "@/lib/text";

/** The setup row of the feedback mode. Without an answer it says that it does not know. */
export function feedbackModeSetupRow(rollup: FeedbackModeRollup | undefined): WorkspaceSetupRow {
	return { id: "feedbackMode", title: "Feedback mode", ...feedbackModeStatus(rollup) };
}

function feedbackModeStatus(
	fact: FeedbackModeRollup | undefined,
): Pick<WorkspaceSetupRow, "status" | "summary"> {
	if (fact === undefined) {
		return { status: "unknown", summary: UNKNOWN_SETUP_SUMMARY };
	}
	// An unset mode always disables the work copy, even if a stored switch is on.
	if (!fact.defaultModeChosen) {
		return {
			status: "incomplete",
			summary: "Choose a default feedback mode. Until then, Hephaestus posts nothing on the work.",
		};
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
	return { status: "done", summary };
}

// Only Automatic posts on the work, so the sentence follows the Automatic practices, not the workspace switch alone:
// a group or practice can turn its copy off under a workspace that has it on.
function workCopySentence(fact: FeedbackModeRollup, noPractices: boolean): string {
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
