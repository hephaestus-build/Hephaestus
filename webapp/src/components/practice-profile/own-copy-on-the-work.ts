import type {
	CardCommandKind,
	CardProblem,
	FeedbackCard,
	FeedbackCopySummary,
} from "@/api/types.gen";
import type { CopyCommand, CopyCommands } from "@/components/practice-vocabulary/copy-commands";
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
		APPROVAL_REQUIRED: "UNKNOWN",
		POSTING: "POSTING",
		READBACK_FAILED: "READBACK_FAILED",
		POSTED: "POSTED",
		WITHDRAWN: "WITHDRAWN",
		DEADLINE_PASSED: "DEADLINE_PASSED",
		WITHHELD: "WITHHELD",
	} satisfies Record<FeedbackCopySummary["state"], CopyState>),
);

/** The page read's summary of a card's copy, in the words of the closed card. */
export function toCopySummary({ state, deadline }: FeedbackCopySummary): CopySummary {
	return {
		copyState: SUMMARY_STATE.get(state) ?? "UNKNOWN",
		deadlineAt: deadline ?? undefined,
	};
}

/**
 * The card read as the copy on the work. The server decides the state and the commands; this only
 * reshapes them. A state that this build does not know, an open code, reads as unknown. So does
 * `APPROVAL_REQUIRED`: Approve first ended, so the page says nothing about an approval.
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
		case "POSTING":
		case "READBACK_FAILED": {
			return { ...commands, copyState: card.copyState, item, startedAt: card.startedAt };
		}
		case "POSTED": {
			return {
				...commands,
				copyState: "POSTED",
				item,
				postedAt: card.postedAt,
				copies: card.copies,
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
		case "APPROVAL_REQUIRED": {
			return { ...commands, copyState: "UNKNOWN", item };
		}
		default: {
			// An open code that a newer server sends.
			return { ...commands, copyState: "UNKNOWN", item };
		}
	}
}
