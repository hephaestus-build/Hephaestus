import type {
	CardCommandKind,
	CardProblem,
	FeedbackCard,
	FeedbackCopySummary,
} from "@/api/types.gen";
import type { CopyCommand, CopyCommands } from "@/areas/mentor/feedback/copy-commands";
import type {
	CopyOnTheWork,
	CopyProblem,
	CopyState,
	CopySummary,
} from "@/components/practice-vocabulary/copy-on-the-work";

/** The commands that act on the whole copy. The problem commands live in each problem. */
const CARD_COMMANDS: ReadonlySet<CardCommandKind> = new Set<CopyCommand>([
	"WITHDRAW",
	"POST_EXACT",
	"REQUEST_NEW_COPY",
]);

function isCardCommand(command: CardCommandKind): command is CopyCommand {
	return CARD_COMMANDS.has(command);
}

/**
 * A problem as the card states it. The wire does not carry whether it is left out or whether the
 * person may change that, so the card draws no control for it: the screen never derives it.
 */
function problemOf({ problemId, label }: CardProblem): CopyProblem {
	return { problemId, label, excluded: false, exclusionAllowed: false };
}

/** The state that the page shows for each state of the summary. Any other code reads as unknown. */
const SUMMARY_STATE = new Map<string, CopyState>(
	Object.entries({
		NONE: "NONE",
		STAGED: "STAGED",
		POSTING: "POSTING",
		READBACK_FAILED: "READBACK_FAILED",
		POSTED: "POSTED",
		WITHDRAWN: "WITHDRAWN",
		DEADLINE_PASSED: "DEADLINE_PASSED",
		WITHHELD: "WITHHELD",
		UPDATED_LATER: "UPDATED_LATER",
		REMOVAL_ASKED: "REMOVAL_ASKED",
		REMOVED: "REMOVED",
	} satisfies Record<FeedbackCopySummary["state"], CopyState>),
);

/** The page read's summary of a card's copy, in the words of the closed card. */
export function toCopySummary({ state, deadline, removable }: FeedbackCopySummary): CopySummary {
	return {
		copyState: SUMMARY_STATE.get(state) ?? "UNKNOWN",
		deadlineAt: deadline ?? undefined,
		removable,
	};
}

/**
 * The card read as the copy on the work. The server decides the state and the commands; this only
 * reshapes them. A state that this build does not know reads as unknown.
 */
export function toCopyOnTheWork(card: FeedbackCard): CopyOnTheWork & CopyCommands {
	const commands: CopyCommands = {
		revision: card.revision,
		// A command that this build has no words for cannot be previewed, so it is not offered.
		allowedCommands: card.allowedCommands.filter(isCardCommand),
		pendingCommand: card.pendingCommand && { command: card.pendingCommand.command },
	};
	const { item } = card;
	switch (card.copyState) {
		case "NONE": {
			return { ...commands, copyState: "NONE", item };
		}
		case "STAGED": {
			return {
				...commands,
				copyState: "STAGED",
				item,
				deadlineAt: card.deadlineAt,
				words: card.words,
				problems: card.problems.map(problemOf),
			};
		}
		case "POSTING": {
			return { ...commands, copyState: "POSTING", item, startedAt: card.startedAt };
		}
		case "READBACK_FAILED": {
			return {
				...commands,
				copyState: "READBACK_FAILED",
				item,
				startedAt: card.startedAt,
				checkable: card.checkable,
			};
		}
		case "POSTED": {
			return {
				...commands,
				copyState: "POSTED",
				item,
				postedAt: card.postedAt,
				copies: card.copies,
				edit: card.edit,
				problems: card.problems.map(problemOf),
			};
		}
		case "WITHDRAWN": {
			return {
				...commands,
				copyState: "WITHDRAWN",
				item,
				words: card.words,
				withdrawnAt: card.withdrawnAt,
				withdrawnBy: card.withdrawnBy,
			};
		}
		case "DEADLINE_PASSED": {
			// The wire gives a composed copy with its words only; one that was never composed has no state yet.
			return { ...commands, copyState: "DEADLINE_PASSED", item, composed: true, words: card.words };
		}
		case "WITHHELD": {
			return { ...commands, copyState: "WITHHELD", item, reason: card.reason };
		}
		case "UPDATED_LATER": {
			return { ...commands, copyState: "UPDATED_LATER", item };
		}
		case "REMOVAL_ASKED":
		case "REMOVED": {
			return { ...commands, copyState: card.copyState, item };
		}
		default: {
			// An open code that a newer server sends.
			return { ...commands, copyState: "UNKNOWN", item };
		}
	}
}
