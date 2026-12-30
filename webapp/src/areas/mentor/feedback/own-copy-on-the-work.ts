import type { FeedbackCard, FeedbackCopySummary, OwnFeedbackCopyRef } from "@/api/types.gen";
import type {
	CopyOnTheWork,
	CopyState,
	CopySummary,
} from "@/components/practice-vocabulary/copy-on-the-work";
import { address } from "@/lib/external-address";

/** Several receipts can point at one comment. Keep them in their original order, by receipt ID. */
export function linkedCopies(copies: readonly OwnFeedbackCopyRef[]) {
	return copies.flatMap((copy) => {
		const url = address(copy.externalUrl)?.href;
		return url === undefined ? [] : [{ id: copy.id, url }];
	});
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

/** The card read as the copy on the work. A state that this build does not know reads as unknown. */
export function toCopyOnTheWork(card: FeedbackCard): CopyOnTheWork {
	const { item } = card;
	switch (card.copyState) {
		case "NONE": {
			return { copyState: "NONE", item };
		}
		case "STAGED": {
			return {
				copyState: "STAGED",
				item,
				deadlineAt: card.deadlineAt,
				words: card.words,
				problems: card.problems,
			};
		}
		case "POSTING": {
			return { copyState: "POSTING", item, startedAt: card.startedAt };
		}
		case "READBACK_FAILED": {
			return {
				copyState: "READBACK_FAILED",
				item,
				startedAt: card.startedAt,
				checkable: card.checkable,
			};
		}
		case "POSTED": {
			return {
				copyState: "POSTED",
				item,
				postedAt: card.postedAt,
				copies: card.copies,
				edit: card.edit,
				problems: card.problems,
			};
		}
		case "WITHDRAWN": {
			return {
				copyState: "WITHDRAWN",
				item,
				words: card.words,
				withdrawnAt: card.withdrawnAt,
				withdrawnBy: card.withdrawnBy,
			};
		}
		case "DEADLINE_PASSED": {
			return { copyState: "DEADLINE_PASSED", item, words: card.words };
		}
		case "WITHHELD": {
			return { copyState: "WITHHELD", item, reason: card.reason };
		}
		case "UPDATED_LATER": {
			return { copyState: "UPDATED_LATER", item };
		}
		case "REMOVAL_ASKED":
		case "REMOVED": {
			return { copyState: card.copyState, item };
		}
		default: {
			// An open code that a newer server sends.
			return { copyState: "UNKNOWN", item };
		}
	}
}
