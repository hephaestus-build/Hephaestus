import type { PracticeScriptRun } from "@/api/types.gen";
import { definitionFor } from "@/components/patterns/status/status-def";
import type { DocKey } from "@/lib/doc-targets";

export type PracticeScriptRunStatus = PracticeScriptRun["status"];
export type PracticeScriptStopReason = NonNullable<PracticeScriptRun["stopReason"]>;
export type PracticeScriptNoResultCause = NonNullable<PracticeScriptRun["noResultCause"]>;

const scriptName = (run: Pick<PracticeScriptRun, "scriptKind">) =>
	run.scriptKind === "BUILTIN" ? "Built-in review" : "Practice script";

export const PRACTICE_SCRIPT_STOP_REASON_DEFS = {
	UNAVAILABLE: "evidence, a model or a check it needed was unavailable",
	BUDGET: "it used up its budget",
	DEADLINE: "it ran out of time",
	TOO_LARGE: "a call was too large",
	OFF_FORMAT: "a model answered in the wrong format",
	REFUSED: "a read or a model call was refused",
	ERROR: "it raised an error",
	CANCELLED: "the review was cancelled",
	INVALID_SCRIPT: "it is not a script the review can run",
	INVALID_CANDIDATE: "what it returned is not a candidate observation",
	UNREAD_EVIDENCE: "it decided without evidence that it asked for and did not get",
	UNCHECKED_ANSWER: "an answer to a practice question failed its check after one correction",
} satisfies Record<PracticeScriptStopReason, string>;

/** What the server proved about a review session that ended without a candidate observation; it says more than the stop reason. */
export const PRACTICE_SCRIPT_NO_RESULT_CAUSE_DEFS = {
	EVIDENCE_NOT_READ:
		"its candidate observation was refused because it had not read the evidence it needed",
	SESSION_ENDED: "its review session ended without an accepted candidate observation",
} satisfies Record<PracticeScriptNoResultCause, string>;

function failedReason(run: PracticeScriptRun): string | undefined {
	if (run.noResultCause !== null) {
		return definitionFor(
			PRACTICE_SCRIPT_NO_RESULT_CAUSE_DEFS,
			run.noResultCause,
			UNKNOWN_SCRIPT_REASON_DEF,
		);
	}
	return run.stopReason === null
		? undefined
		: definitionFor(PRACTICE_SCRIPT_STOP_REASON_DEFS, run.stopReason, UNKNOWN_SCRIPT_REASON_DEF);
}

export const UNKNOWN_SCRIPT_REASON_DEF = "this version of Hephaestus does not recognize the reason";

/** How each run ended, as a sentence in the list of practices of its review. */
export const PRACTICE_SCRIPT_RUN_SENTENCES = {
	OK: (run) => `${scriptName(run)} returned a candidate observation.`,
	WITHHELD: (run) => `${scriptName(run)} did not run: the practice was withheld.`,
	FAILED: (run) => {
		const reason = failedReason(run);
		return reason === undefined
			? `${scriptName(run)} stopped without a candidate observation.`
			: `${scriptName(run)} stopped without a candidate observation: ${reason}.`;
	},
	NOT_REACHED: (run) => `The review ended before the ${scriptName(run).toLowerCase()} started.`,
	// A lost report leaves this status too, so the words claim nothing about the script itself.
	NOT_FINISHED: (run) =>
		`The review has no record of how the ${scriptName(run).toLowerCase()} ended.`,
} satisfies Record<PracticeScriptRunStatus, (run: PracticeScriptRun) => string>;

export function practiceScriptRunSentence(run: PracticeScriptRun): string {
	return definitionFor(
		PRACTICE_SCRIPT_RUN_SENTENCES,
		run.status,
		() => "This version of Hephaestus does not recognize the script run status.",
	)(run);
}

interface PracticeScriptGuideDef {
	/** The link's words: what the section answers. */
	label: string;
	/** The section of the operations guide. */
	doc: DocKey;
}

export const PRACTICE_SCRIPT_GUIDE_DEFS = {
	/** Why a program ran out of time or budget, or left no record of its end, and what to raise or speed up. */
	STOPPED_EARLY: { label: "Why scripts stop early", doc: "practiceScriptTraceLine" },
} satisfies Record<string, PracticeScriptGuideDef>;

export type PracticeScriptGuide = keyof typeof PRACTICE_SCRIPT_GUIDE_DEFS;

export type PracticeScriptFix = { kind: "EDIT" } | { kind: "GUIDE"; guide: PracticeScriptGuide };

export function practiceScriptFix(run: PracticeScriptRun): PracticeScriptFix | undefined {
	switch (run.status) {
		case "FAILED": {
			return failedFix(run);
		}
		case "NOT_REACHED":
		case "NOT_FINISHED": {
			return { kind: "GUIDE", guide: "STOPPED_EARLY" };
		}
		case "OK":
		case "WITHHELD": {
			return undefined;
		}
	}
}

// Time and budget stops link to operating limits; cancellation needs no script fix.
function failedFix(run: PracticeScriptRun): PracticeScriptFix | undefined {
	if (run.stopReason === "DEADLINE" || run.stopReason === "BUDGET") {
		return { kind: "GUIDE", guide: "STOPPED_EARLY" };
	}
	if (run.stopReason === "CANCELLED" || run.scriptKind === "BUILTIN") {
		return undefined;
	}
	return { kind: "EDIT" };
}
