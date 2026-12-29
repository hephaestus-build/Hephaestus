import { CheckCheckIcon, CircleHelpIcon, ClockIcon, LoaderIcon } from "lucide-react";

import type { FeedbackCopy, FeedbackSend, ReviewFeedbackDetail } from "@/api/types.gen";

import { definitionFor, type StatusDefs } from "@/components/patterns/status/status-def";
import {
	copyNotFound,
	FEEDBACK_COPY_STATE_DEFS,
} from "@/components/practice-vocabulary/feedback-copy-defs";
import {
	isPartialDelivery,
	partialDeliveryDescription,
} from "@/components/practice-vocabulary/own-delivery-state-defs";
import { hasText } from "@/lib/text";

export type FeedbackSendState = FeedbackSend["state"];
export type FeedbackSendAction = FeedbackSend["action"];

// Send labels describe the provider attempt, separate from the feedback's delivery state.
export const FEEDBACK_SEND_STATE_DEFS: StatusDefs<FeedbackSendState> = {
	PENDING: {
		label: "Waiting to be sent",
		icon: ClockIcon,
		badgeVariant: "outline",
		description: "Delivery is scheduled for the next attempt.",
	},
	SENDING: {
		label: "Being sent",
		icon: LoaderIcon,
		badgeVariant: "secondary",
		description: "A server is sending it now.",
	},
	UNCERTAIN: {
		label: "Not confirmed",
		icon: CircleHelpIcon,
		badgeVariant: "warning",
		description:
			"The provider may have posted it without confirming. It’s checked before anything is posted again.",
	},
	DONE: {
		label: "Done",
		icon: CheckCheckIcon,
		badgeVariant: "success",
		description: "Every copy in this send reached its final state.",
	},
};

export const FEEDBACK_SEND_ACTION_LABELS: Record<FeedbackSendAction, string> = {
	POST: "Post the copies",
	RETRACT: "Retract the posted copies",
	EDIT: "Correct the posted copies",
	READBACK: "Read the posted copies",
};

/**
 * Where removing withdrawn feedback from the work stands, read from the copies' receipts and not from
 * the send alone: a finished send can leave a copy on the work, and the outbox deletes an ended send.
 * `retryable` means that another try can remove a copy: the provider did not acknowledge its removal
 * or its restore, or another account than the current one wrote it. `needsAttention` means a copy may
 * still be on the work and a retry cannot remove it: the provider cannot correct it, or its write was
 * never confirmed.
 * Undefined when nothing on the work is being withdrawn.
 */
export type WithdrawalCorrection = "pending" | "retryable" | "needsAttention" | "complete";

export function withdrawalCorrection(
	feedback: Pick<ReviewFeedbackDetail, "withdrawn" | "destination" | "sends" | "copies">,
): WithdrawalCorrection | undefined {
	if (!feedback.withdrawn || feedback.destination !== "ON_WORK") {
		return undefined;
	}
	if (feedback.sends.some((send) => send.state !== "DONE")) {
		return "pending";
	}
	if (copiesStillOnWork(feedback.copies).length === 0) {
		return "complete";
	}
	return feedback.copies.some(
		(copy) =>
			hasText(copy.externalRef) &&
			(restoreUnconfirmed(copy) ||
				(copy.state === "POSTED" &&
					(copy.readback === "TRANSIENT" || writtenByAnotherAccount(copy)))),
	)
		? "retryable"
		: "needsAttention";
}

/** Whether the last change of a copy stopped because the current account did not write it. */
export function writtenByAnotherAccount(copy: Pick<FeedbackCopy, "stopReason">): boolean {
	return copy.stopReason === "WRITTEN_BY_ANOTHER_ACCOUNT";
}

/**
 * A write with unknown visibility can be checked after its send settles, or when the send is gone:
 * the outbox deletes an ended send, and the copies then decide. A queued retraction or readback can
 * also be checked when the server says it waits for proof of that write. A post or edit already
 * in progress reports `checking`. The same rules apply to withdrawn feedback, whose found copies
 * can be retracted after the check.
 */
export type DeliveryCheck = "available" | "checking";

export function deliveryCheck(
	feedback: Pick<ReviewFeedbackDetail, "destination" | "sends" | "copies">,
): DeliveryCheck | undefined {
	const [send] = feedback.sends;
	if (
		feedback.destination !== "ON_WORK" ||
		!feedback.copies.some(
			(copy) =>
				copy.state === "WRITE_STARTED" &&
				copy.writeStartedAt !== null &&
				copy.postedAt === null &&
				copy.externalRef === null &&
				copy.readback !== "ABSENT",
		)
	) {
		return undefined;
	}
	if (send === undefined || send.state === "DONE" || send.awaitingWriteProof) {
		return "available";
	}
	return send.action === "POST" || send.action === "EDIT" ? "checking" : undefined;
}

/** Whether a restore of a retracted copy lost its answer, so its words may be back on the work. */
export function restoreUnconfirmed(copy: Pick<FeedbackCopy, "state" | "readback">): boolean {
	return copy.state === "RETRACTED" && copy.readback === "TRANSIENT";
}

/**
 * Copies that are, or may be, on the work: posted, written without a receipt proving them absent, or
 * restored without an answer.
 */
export function copiesStillOnWork(copies: readonly FeedbackCopy[]): FeedbackCopy[] {
	return copies.filter(
		(copy) =>
			copy.state === "POSTED" ||
			copy.state === "WRITE_STARTED" ||
			restoreUnconfirmed(copy) ||
			(copy.state === "FAILED" && copy.writeStartedAt !== null && copy.readback !== "ABSENT"),
	);
}

/** What another account's authorship stopped, as far as the copy records it. */
export function anotherAccountLine(copy: FeedbackCopy): string {
	const cause = "A different account posted the comment, so Hephaestus couldn’t";
	if (copy.state === "POSTED") {
		return `${cause} remove it.`;
	}
	return restoreUnconfirmed(copy)
		? `An earlier restore may have put its words back. ${cause} change it.`
		: `${cause} restore its words.`;
}

/** What one send does or did, as the feedback's history says it. */
export interface SendWords {
	title: string;
	action: string;
	/** What the action does not say: that a check posts nothing, or that the record cannot tell. */
	note?: string;
	/** Whether the time of its next attempt says something: not once it ended, or while it waits for a check. */
	nextAttempt: boolean;
}

/** The words of one send. Undefined for a send that ended and left nothing to say beside its copies. */
export function sendWords(
	feedback: Pick<ReviewFeedbackDetail, "withdrawn" | "destination" | "sends" | "copies">,
	send: FeedbackSend,
): SendWords | undefined {
	const check = deliveryCheck(feedback);
	const action = definitionFor(
		FEEDBACK_SEND_ACTION_LABELS,
		send.action,
		"Another action on the copies",
	);
	// A post claimed while a write is unknown only reads it back. One already being sent may
	// instead be making its first write, and the record does not say which.
	if (send.action === "POST" && check === "checking") {
		const nextAttempt = send.state !== "DONE";
		return send.state === "SENDING"
			? {
					title: "Writing or checking",
					action: "Write the comment, or read back the one already started",
					note: "The record doesn’t say which.",
					nextAttempt,
				}
			: {
					title:
						send.state === "PENDING"
							? "Waiting to check"
							: definitionFor(FEEDBACK_SEND_STATE_DEFS, send.state).label,
					action: "Read the work for the unconfirmed comment",
					note: "This check posts nothing.",
					nextAttempt,
				};
	}
	if (send.action === "RETRACT" && send.state === "PENDING" && check === "available") {
		return { title: "Waiting for delivery check", action, nextAttempt: false };
	}
	if (send.state !== "DONE") {
		return {
			title: definitionFor(FEEDBACK_SEND_STATE_DEFS, send.state).label,
			action,
			nextAttempt: true,
		};
	}
	if (send.action === "RETRACT") {
		const correction = withdrawalCorrection(feedback);
		const incomplete = correction === "retryable" || correction === "needsAttention";
		return {
			title: incomplete ? "Retraction incomplete" : FEEDBACK_COPY_STATE_DEFS.RETRACTED.label,
			action,
			nextAttempt: false,
		};
	}
	return feedback.copies.some((copy) => copy.state === "FAILED")
		? { title: "Stopped trying", action, nextAttempt: false }
		: undefined;
}

const WITHDRAWN = "Feedback withdrawn. The review results haven’t changed.";

export const WITHDRAWN_NOW = {
	ON_WORK:
		"Feedback withdrawn. Hephaestus retracted the posted copies. Their delivery records remain in this history. The review results haven’t changed.",
	PRACTICE_PAGE:
		"Hephaestus removed the feedback from the developer’s practice pages and excluded it from future reviews and conversations. The review results haven’t changed.",
	CONVERSATION:
		"Feedback withdrawn. Hephaestus won’t mention it in conversation. The review results haven’t changed.",
} satisfies Record<string, string>;

/** Where removing withdrawn feedback from the work stands; the copy counts come from their receipts. */
function withdrawnOnWorkNow(feedback: ReviewFeedbackDetail): string {
	const remaining = copiesStillOnWork(feedback.copies).length;
	const one = remaining === 1;
	const copies = one ? "One copy" : `${String(remaining)} copies`;
	// An unknown write is settled by reading the work again, not by a removal.
	const check = deliveryCheck(feedback);
	if (check === "available") {
		return `Feedback withdrawn. The provider hasn’t confirmed the post, so ${copies.toLowerCase()} may still be visible. Check delivery. Hephaestus will retract any comment it finds. The review results haven’t changed.`;
	}
	if (check === "checking") {
		return "Feedback withdrawn. Hephaestus is checking whether the comment was posted and will retract it if found. The review results haven’t changed.";
	}
	switch (withdrawalCorrection(feedback)) {
		case "pending": {
			return "Feedback withdrawn. Hephaestus is still removing posted copies. The review results haven’t changed.";
		}
		case "retryable": {
			const kept = copiesStillOnWork(feedback.copies).filter(writtenByAnotherAccount).length;
			if (kept > 0) {
				const them = kept === 1 ? "it" : "them";
				const which = kept === remaining ? them : `${String(kept)} of them`;
				return `Feedback withdrawn. ${copies} may still be visible. A different account posted ${which}, so Hephaestus couldn’t remove ${them}. Ask someone with permission to delete other people’s comments to remove ${them}. Or reconnect the original account and select Retry removal. The review results haven’t changed.`;
			}
			return `Feedback withdrawn. At least one removal is unconfirmed, so ${copies.toLowerCase()} may still be visible. Check each copy above for details. The review results haven’t changed.`;
		}
		case "needsAttention": {
			return `Feedback withdrawn. ${copies} may still be visible, and Hephaestus can’t remove ${one ? "it" : "them"}. The review results haven’t changed.`;
		}
		case "complete":
		case undefined: {
			return feedback.copies.some((copy) => copy.state === "RETRACTED")
				? WITHDRAWN_NOW.ON_WORK
				: WITHDRAWN;
		}
	}
}

/**
 * What staff read of the comments that rest on a result marked as incorrect. The server does not
 * say how a removal went: a developer can ask for the same removal, and staff must not learn that.
 */
export const MARKED_COMMENT_NOW: Record<
	NonNullable<ReviewFeedbackDetail["markedComment"]>,
	string
> = {
	ON_WORK:
		"A comment based on a result marked incorrect may still be visible. Hephaestus tries to remove it for a few minutes. If it’s still there, select Retry removal. If a different account posted it, reconnect that account first or ask someone with permission to delete the comment.",
	TAKEN_BACK: "Hephaestus removed all comments based on results marked incorrect.",
};

/** What the current state means, in place of an alert. */
export function feedbackNow(feedback: ReviewFeedbackDetail): string | undefined {
	const { markedComment } = feedback;
	const lines = [
		stateNow(feedback),
		markedComment === null
			? undefined
			: definitionFor(MARKED_COMMENT_NOW, markedComment, undefined),
	].filter(hasText);
	return lines.length === 0 ? undefined : lines.join(" ");
}

function stateNow(feedback: ReviewFeedbackDetail): string | undefined {
	if (feedback.withdrawn) {
		return feedback.destination === "ON_WORK"
			? withdrawnOnWorkNow(feedback)
			: definitionFor(WITHDRAWN_NOW, feedback.destination, WITHDRAWN);
	}
	switch (feedback.state) {
		case "AWAITING_APPROVAL": {
			return "This feedback required workspace admin approval. The Approve first mode ended before approval.";
		}
		case "READY": {
			return readyLine(feedback);
		}
		case "UNCONFIRMED": {
			return unconfirmedLine(feedback);
		}
		case "FAILED": {
			return isPartialDelivery(feedback) ? partialDeliveryDescription(feedback) : undefined;
		}
		case "DELIVERED":
		case "WITHHELD":
		case "REJECTED":
		case "REPLACED": {
			return undefined;
		}
		// Its state badge already says that this build does not know the state.
		default: {
			return undefined;
		}
	}
}

function unconfirmedLine(feedback: ReviewFeedbackDetail): string {
	if (feedback.destination !== "ON_WORK") {
		return "A conversation linked it, but its appearance wasn’t recorded, so it doesn’t count as delivered.";
	}
	const check = deliveryCheck(feedback);
	const notFound = feedback.copies.some(copyNotFound);
	if (isPartialDelivery(feedback)) {
		const description = partialDeliveryDescription(feedback);
		switch (check) {
			case "available": {
				return `${description} Check delivery to find out whether the remaining copies appeared. Until then, later reviews post no new feedback for this developer on this work.`;
			}
			case "checking": {
				return `${description} Hephaestus is checking whether the remaining copies appeared on the work.`;
			}
			case undefined: {
				return notFound
					? `${description} Hephaestus does not post a comment again that it began to write and then did not find.`
					: description;
			}
		}
	}
	// Only the approval stage holds later feedback; preparation and the write stop it instead.
	switch (check) {
		case "available": {
			return "A comment was being written to the work, but the provider hasn’t confirmed whether it appeared. It doesn’t count as delivered until that’s known. Until then, later reviews post no new feedback for this developer on this work.";
		}
		case "checking": {
			return "Hephaestus is confirming whether a comment it began writing appeared on the work. Until the provider confirms it, it doesn’t count as delivered.";
		}
		case undefined: {
			return notFound
				? "Hephaestus began to write a comment on the work, and then didn’t find it there. It doesn’t count as delivered. A person may have removed it, so Hephaestus doesn’t post it again."
				: "The provider hasn’t confirmed the post, so it doesn’t count as delivered.";
		}
	}
}

function readyLine(feedback: ReviewFeedbackDetail): string {
	switch (feedback.destination) {
		case "PRACTICE_PAGE": {
			return "It’s ready on the developer’s practice pages. It counts as delivered when they open it.";
		}
		case "CONVERSATION": {
			return "It’s ready for the developer’s next conversation with Hephaestus, which is what delivers it.";
		}
		case "ON_WORK": {
			return feedback.sends.some((send) => send.state === "UNCERTAIN")
				? "A write wasn’t confirmed. The provider is checked before anything is posted again."
				: "Delivery is in progress. This status updates as Hephaestus retries the remaining copies.";
		}
		default: {
			return "It’s ready. This version of Hephaestus doesn’t recognize where it goes.";
		}
	}
}

/** What an admin can do about the feedback now. Undefined when nothing can help. */
export function feedbackActions(
	feedback: ReviewFeedbackDetail,
): { checkDelivery: boolean; retryRemoval: boolean } | undefined {
	const checkDelivery = deliveryCheck(feedback) === "available";
	const retryRemoval =
		withdrawalCorrection(feedback) === "retryable" || feedback.markedComment === "ON_WORK";
	return checkDelivery || retryRemoval ? { checkDelivery, retryRemoval } : undefined;
}
