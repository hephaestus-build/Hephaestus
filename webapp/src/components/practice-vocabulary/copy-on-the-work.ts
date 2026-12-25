import type { ItemRef, OwnFeedbackCopyRef } from "@/api/types.gen";

/**
 * The copy on the work of one piece of feedback, as its owner's card reads it. The server derives
 * each state from rows; the screen never derives one. Each field is present only in the states
 * that give it a value.
 */
export type CopyOnTheWork =
	| { copyState: "NONE"; item: ItemRef }
	| { copyState: "PENDING"; item: ItemRef; deadlineAt: Date; problems: CopyProblem[] }
	| {
			copyState: "STAGED";
			item: ItemRef;
			/** Only while the copy's send has a deadline; a repair's send has none. */
			deadlineAt?: Date;
			words: CopyWords;
			problems: CopyProblem[];
	  }
	| { copyState: "POSTING"; item: ItemRef; startedAt: Date }
	/** `checkable` says whether an admin can still check the copy. The server decides it. */
	| { copyState: "READBACK_FAILED"; item: ItemRef; startedAt: Date; checkable: boolean }
	| {
			copyState: "POSTED";
			item: ItemRef;
			postedAt: Date;
			copies: OwnFeedbackCopyRef[];
			/** Only while an edit is not on each comment of the copy. */
			edit?: string;
			problems: CopyProblem[];
	  }
	| {
			copyState: "WITHDRAWN";
			item: ItemRef;
			words: CopyWords;
			withdrawnAt: Date;
			withdrawnBy: "PERSON" | "ADMIN";
	  }
	| { copyState: "DEADLINE_PASSED"; item: ItemRef; composed: true; words: CopyWords }
	| { copyState: "DEADLINE_PASSED"; item: ItemRef; composed: false }
	| { copyState: "WITHHELD"; item: ItemRef; reason: string }
	/** A later review of the same work updated the copy. Only that review's card has its commands. */
	| { copyState: "UPDATED_LATER"; item: ItemRef }
	/** The reader asked to remove the comment with a disagreement. It does not come back. */
	| { copyState: "REMOVAL_ASKED" | "REMOVED"; item: ItemRef }
	/** A state that this build does not know: an open code. It says only what is certain. */
	| { copyState: "UNKNOWN"; item: ItemRef };

export type CopyState = CopyOnTheWork["copyState"];

/** The exact words of one copy: one summary and the notes anchored in the work. */
export interface CopyWords {
	/** A copy whose notes say everything has none. */
	summary?: string;
	notes: CopyNote[];
}

export type CopyNote =
	| {
			kind: "LINE_NOTE";
			path: string;
			startLine: number;
			endLine: number;
			/** Where the line sits in a diff; not every note names it. */
			side?: string;
			body: string;
	  }
	| { kind: "FILE_NOTE"; path: string; body: string };

/** A problem that the copy states, or that its owner left out of it. */
export interface CopyProblem {
	problemId: string;
	/** Server-owned text: the problem's summary. */
	label: string;
	excluded: boolean;
	/** Whether Exclude, or Include again for a left-out problem, applies now. The server decides it. */
	exclusionAllowed: boolean;
}

/** The name of the section, and of the control on a feedback card that opens it. */
export const COPY_TITLE = "Copy on the work";

/** What the card says about the copy in each state. The server's state names it; no rule here derives it. */
export const COPY_STATE_TEXT: Record<Exclude<CopyState, "WITHDRAWN" | "UNKNOWN">, string> = {
	// An admin's withdrawal also reads as no copy, even of a copy that was never confirmed, so this
	// does not say that the work has none.
	NONE: "There is no copy on the work to show.",
	PENDING: "Hephaestus is writing the copy on the work.",
	STAGED: "The copy is ready. Hephaestus posts it on the work.",
	POSTING: "Hephaestus is posting the copy on the work.",
	POSTED: "The copy is on the work.",
	READBACK_FAILED: "Hephaestus could not confirm that the copy is on the work.",
	DEADLINE_PASSED: "The copy was not posted in time.",
	WITHHELD: "The copy was not posted on the work.",
	UPDATED_LATER:
		"A later review of this work updated the copy. Use the newer card for this work to manage it.",
	REMOVAL_ASKED:
		"You asked Hephaestus to remove its comment. Until the removal is confirmed, the comment can still be on your work.",
	REMOVED: "Hephaestus removed its comment from your work, as you asked.",
};

/** Follows the unconfirmed copy in the opened section, only when a check is still possible. */
export const COPY_CHECKABLE_TEXT = "An admin can check it again.";

/** How far an edit of a posted copy is; a state that this build does not know says nothing. */
const COPY_EDIT_TEXT = new Map([
	[
		"RUNNING",
		"Hephaestus is changing it. Until it finishes, a comment can still show the earlier words.",
	],
	[
		"PARTIAL",
		"Hephaestus could not confirm its last change on every comment. Some can still show the earlier words.",
	],
]);

export function copyEditText(edit: string): string | undefined {
	return COPY_EDIT_TEXT.get(edit);
}

/** The deadline is for the start of the write. The post can land after it. */
export function stagedDeadlineText(at: string): string {
	return `If posting has not started by ${at}, the copy is not posted.`;
}

/** What a feedback card knows about its copy before the reader opens it. */
export interface CopySummary {
	copyState: CopyState;
	/** Only a staged copy has one, and not every staged copy. */
	deadlineAt?: Date;
	/** Whether a disagreement with this card can also remove a comment. The server decides it. */
	removable?: boolean;
}

/** The one line of a closed card: the sentences that the opened section says for the same state. */
export function copySummaryText(
	{ copyState, deadlineAt }: CopySummary,
	formatTime: (date: Date) => string,
): string {
	// The page states a withdrawal only when it is the reader's own.
	if (copyState === "WITHDRAWN") {
		return withdrawnText("PERSON");
	}
	if (copyState === "UNKNOWN") {
		return UNKNOWN_COPY_STATE_TEXT;
	}
	if (copyState === "STAGED" && deadlineAt !== undefined) {
		return `${COPY_STATE_TEXT.STAGED} ${stagedDeadlineText(formatTime(deadlineAt))}`;
	}
	return COPY_STATE_TEXT[copyState];
}

/** Who took the copy off the work; an unknown actor, an open code, gets the sentence that names none. */
const WITHDRAWN_TEXT = new Map([
	["PERSON", "You took the copy off the work."],
	["ADMIN", "An admin took the copy off the work."],
]);

export function withdrawnText(withdrawnBy: string): string {
	return WITHDRAWN_TEXT.get(withdrawnBy) ?? "The copy was taken off the work.";
}

/** A state that this build does not know yet: the card says only what is certain. */
export const UNKNOWN_COPY_STATE_TEXT =
	"The copy on the work has a state that this page cannot show.";

/** Why a copy was not posted. The reasons other than a failed delivery say nothing more. */
export function withheldReasonText(reason: string): string | undefined {
	return reason === "DELIVERY_FAILED"
		? "Hephaestus checked, and it is not on the work."
		: undefined;
}

/** Where a note sits in the work: a path, with its lines for a line note. */
export function noteLocation(note: CopyNote): string {
	// Only a line note has lines; a note of a kind this build does not know shows its path alone.
	if (note.kind !== "LINE_NOTE") {
		return note.path;
	}
	return note.startLine === note.endLine
		? `${note.path}, line ${note.startLine}`
		: `${note.path}, lines ${note.startLine} to ${note.endLine}`;
}
