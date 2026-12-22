/** A command on the whole copy. The server lists the ones that apply now. */
export type CopyCommand = "WITHDRAW" | "POST_EXACT" | "REQUEST_NEW_COPY";

/** What the person confirms: a command on the copy, or on one of its problems. */
export type CopyCommandChoice =
	| { command: CopyCommand }
	| { command: "EXCLUDE_PROBLEM" | "INCLUDE_PROBLEM"; problemId: string };

/** The card's commands: what applies now, and the one still running. */
export interface CopyCommands {
	/** The server's digest of the rows the card read. A confirmation names the one its preview showed. */
	revision: string;
	allowedCommands: CopyCommand[];
	/**
	 * While present, nothing else applies: the server lists no command and allows no exclusion. Its
	 * command is an open code, since the card names no problem for it.
	 */
	pendingCommand?: { command: string };
}

/**
 * What the last confirmation came back with, when it changed nothing: a rejection (its label code),
 * or a command that settled refused (its reason). Both are open codes.
 */
export type CopyCommandOutcome =
	| { kind: "rejected"; code: string }
	| { kind: "refused"; reason: string };

export const COMMAND_LABEL: Record<CopyCommand, string> = {
	WITHDRAW: "Withdraw",
	POST_EXACT: "Post these exact words",
	REQUEST_NEW_COPY: "Request a new copy",
};

/**
 * A card that shows only its copy offers POST_EXACT only to undo the person's withdrawal. The person
 * never read the words on that card, so its label, preview and running line speak of the copy.
 */
export const RESTORE_COPY = {
	label: "Put the copy back on the work",
	pending: "Putting the copy back on the work…",
	preview: {
		title: "Put the copy back on the work?",
		result: "Hephaestus posts the same copy on the work again. The card shows whether it is on it.",
		reverse: "Later, you may be able to withdraw it again. The card shows it when you can.",
	},
};

/** The label of a command's button and of its confirmation. */
export function commandLabel(command: CopyCommand, copyOnly: boolean): string {
	return command === "POST_EXACT" && copyOnly ? RESTORE_COPY.label : COMMAND_LABEL[command];
}

/**
 * What a withdrawal leaves on a card that shows the feedback's words. A card that shows only its copy
 * leaves it out: the page no longer shows that feedback.
 */
export const PAGE_KEEPS_FEEDBACK = "Your practice page keeps this feedback.";

/** What a command does, said before the person confirms it, with the way back. */
export const COMMAND_PREVIEW: Record<
	CopyCommand,
	{ title: string; result: string; reverse: string }
> = {
	WITHDRAW: {
		title: "Withdraw the copy from the work?",
		result: "These copies are removed from the work.",
		reverse: "Later, you may be able to post the same words again. The card shows it when you can.",
	},
	POST_EXACT: {
		title: "Post these exact words?",
		result:
			"Hephaestus posts exactly these words on the work. The card shows whether they are on it.",
		reverse: "Later, you may be able to withdraw them. The card shows it when you can.",
	},
	REQUEST_NEW_COPY: {
		title: "Request a new copy?",
		result:
			"Hephaestus writes a new copy. Nothing is posted before it is written. The card shows what happens to it.",
		reverse: "Once it is posted, you may be able to withdraw it. The card shows it when you can.",
	},
};

/** An exclusion of a posted copy edits it on the work; before that, it changes what will be posted. */
export function problemPreview(
	command: "EXCLUDE_PROBLEM" | "INCLUDE_PROBLEM",
	posted: boolean,
): { title: string; result: string; reverse: string; confirm: string } {
	const edited = "The posted copy is edited.";
	return command === "EXCLUDE_PROBLEM"
		? {
				title: "Leave this problem out of the copy?",
				result: posted ? edited : "The copy leaves it out.",
				reverse: "Later, you can include it again.",
				confirm: "Exclude",
			}
		: {
				title: "State this problem in the copy again?",
				result: posted ? edited : "The copy states it again.",
				reverse: "Later, you can exclude it again.",
				confirm: "Include again",
			};
}

const PENDING_TEXT = new Map([
	["WITHDRAW", "Taking the copy off the work…"],
	["POST_EXACT", "Posting these words…"],
	["REQUEST_NEW_COPY", "Asking Hephaestus for a new copy…"],
	["EXCLUDE_PROBLEM", "Leaving the problem out of the copy…"],
	["INCLUDE_PROBLEM", "Stating the problem in the copy again…"],
]);

/** What the card says while a confirmation is on its way. */
export const SENDING_TEXT = "Sending your command…";

/** What the card says while it reads the copy again after a command, and offers nothing meanwhile. */
export const CHECKING_TEXT = "Checking the copy again…";

/** What a running command says; a command that this build does not know says only that it runs. */
export function pendingText(command: string, copyOnly: boolean): string {
	if (command === "POST_EXACT" && copyOnly) {
		return RESTORE_COPY.pending;
	}
	return PENDING_TEXT.get(command) ?? "A change to the copy is running…";
}

const REJECTION_TEXT = new Map([
	[
		"card-command.rejected.stale-revision",
		"The copy changed while you looked at it. Check it again, then confirm.",
	],
	[
		"card-command.rejected.not-allowed-now",
		"This is not possible now. The card shows what you can do.",
	],
	["card-command.rejected.not-yet-available", "This is not available yet."],
	["card-command.rejected.exclusion-forbidden", "Your workspace keeps this problem in the copy."],
	["card-command.rejected.open-proposal", "Hephaestus is already writing a new copy."],
	[
		"card-command.rejected.operation-id-reused",
		"This confirmation was already used for another change. Choose the command again.",
	],
	["card-command.person-erased", "Your data was erased, so the copy cannot change."],
]);

const REFUSAL_TEXT = new Map([
	["attempt-limit", "Hephaestus stopped after too many attempts."],
	["edit-refused", "The work's host refused the edit twice. The posted copy stays as it was."],
	["deadline", "Could not post in time."],
	["publish-refused", "The new copy did not pass its checks twice, so it was not posted."],
	["work-moved-on", "The work was merged, closed or updated first, so nothing was posted."],
	["restored", "The withdrawal was undone, so the copy stays on the work."],
]);

/** Whether a chosen command is still one the card offers: nothing is while another runs. */
export function stillOffered(
	commands: CopyCommands,
	problems: { problemId: string; excluded: boolean; exclusionAllowed: boolean }[],
	choice: CopyCommandChoice,
): boolean {
	if (commands.pendingCommand !== undefined) {
		return false;
	}
	if (choice.command === "EXCLUDE_PROBLEM" || choice.command === "INCLUDE_PROBLEM") {
		const excluding = choice.command === "EXCLUDE_PROBLEM";
		return problems.some(
			(problem) =>
				problem.problemId === choice.problemId &&
				problem.exclusionAllowed &&
				problem.excluded !== excluding,
		);
	}
	return commands.allowedCommands.includes(choice.command);
}

/** What a confirmation that changed nothing says. An unknown code says only that. */
export function outcomeText(outcome: CopyCommandOutcome): string {
	return outcome.kind === "rejected"
		? (REJECTION_TEXT.get(outcome.code) ?? "We could not confirm this. Try again.")
		: (REFUSAL_TEXT.get(outcome.reason) ?? "This did not work.");
}
