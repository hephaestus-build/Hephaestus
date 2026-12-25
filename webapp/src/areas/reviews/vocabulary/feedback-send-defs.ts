import { CheckCheckIcon, CircleHelpIcon, ClockIcon, LoaderIcon } from "lucide-react";

import type { FeedbackCopy, FeedbackSend, ReviewFeedbackDetail } from "@/api/types.gen";

import { definitionFor, type StatusDefs } from "@/components/common/status-def";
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
		description: "It is sent at its next attempt.",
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
			"The provider may have posted it without confirming. It is checked before anything is posted again.",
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
	const cause =
		"Another account than the one Hephaestus uses now wrote it, so Hephaestus could not";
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
	const action = FEEDBACK_SEND_ACTION_LABELS[send.action];
	// A post claimed while a write is unknown only reads it back. One already being sent may
	// instead be making its first write, and the record does not say which.
	if (send.action === "POST" && check === "checking") {
		const nextAttempt = send.state !== "DONE";
		return send.state === "SENDING"
			? {
					title: "Writing or checking",
					action: "Write the comment, or read back the one already started",
					note: "The record does not say which.",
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

export const WITHDRAWN_NOW = {
	ON_WORK:
		"It is withdrawn. Copies it posted on the work are retracted there, and their receipts stay in this history. The observations behind it are unchanged.",
	PRACTICE_PAGE:
		"It is off the developer’s practice pages and out of the feedback given to later reviews and conversations. The observations behind it are unchanged.",
	CONVERSATION:
		"It is withdrawn, so Hephaestus does not raise it in a conversation. The observations behind it are unchanged.",
} satisfies Record<string, string>;

/** Where removing withdrawn feedback from the work stands; the copy counts come from their receipts. */
function withdrawnOnWorkNow(feedback: ReviewFeedbackDetail): string {
	const remaining = copiesStillOnWork(feedback.copies).length;
	const one = remaining === 1;
	const copies = one ? "one copy" : `${String(remaining)} copies`;
	// An unknown write is settled by reading the work again, not by a removal.
	const check = deliveryCheck(feedback);
	if (check === "available") {
		return `It is withdrawn, but ${copies} may still be on the work, because a write was never confirmed. Check delivery to find out. A comment found there is then retracted. The observations behind it are unchanged.`;
	}
	if (check === "checking") {
		return "It is withdrawn. Hephaestus is confirming whether a comment it began writing appeared on the work. A comment found there is then retracted. The observations behind it are unchanged.";
	}
	switch (withdrawalCorrection(feedback)) {
		case "pending": {
			return "It is withdrawn. Hephaestus is still removing the copies it posted on the work. The observations behind it are unchanged.";
		}
		case "retryable": {
			const kept = copiesStillOnWork(feedback.copies).filter(writtenByAnotherAccount).length;
			if (kept > 0) {
				const them = kept === 1 ? "it" : "them";
				const which = kept === remaining ? them : `${String(kept)} of them`;
				return `It is withdrawn, but ${copies} may still be on the work. Another account than the one Hephaestus uses now wrote ${which}, so Hephaestus could not remove ${them}. Someone who can delete other people’s comments there can remove ${them}. Or connect the earlier account again and select Retry withdrawal. The observations behind it are unchanged.`;
			}
			return `It is withdrawn, but ${copies} may still be on the work. At least one removal is unconfirmed. Check each copy above for details. The observations behind it are unchanged.`;
		}
		case "needsAttention": {
			return `It is withdrawn, but ${copies} may still be on the work, and Hephaestus cannot remove ${one ? "it" : "them"}. The observations behind it are unchanged.`;
		}
		case "complete":
		case undefined: {
			return WITHDRAWN_NOW.ON_WORK;
		}
	}
}

/** What the current state means, in one sentence, in place of an alert. */
export function feedbackNow(feedback: ReviewFeedbackDetail): string | undefined {
	if (feedback.withdrawn) {
		return feedback.destination === "ON_WORK"
			? withdrawnOnWorkNow(feedback)
			: definitionFor(
					WITHDRAWN_NOW,
					feedback.destination,
					"It is withdrawn. The observations behind it are unchanged.",
				);
	}
	switch (feedback.state) {
		case "AWAITING_APPROVAL": {
			return "It waited for a workspace admin to approve it. Approve first has ended, so nothing decides it now.";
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
		return "A conversation linked it, but its appearance was not recorded, so it does not count as delivered.";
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
			return "A comment was being written to the work, but the provider has not confirmed whether it appeared. It does not count as delivered until that is known. Until then, later reviews post no new feedback for this developer on this work.";
		}
		case "checking": {
			return "Hephaestus is confirming whether a comment it began writing appeared on the work. Until the provider confirms it, it does not count as delivered.";
		}
		case undefined: {
			return notFound
				? "Hephaestus began to write a comment on the work, and then did not find it there. It does not count as delivered. A person may have removed it, so Hephaestus does not post it again."
				: "A write to the work was not confirmed, so it does not count as delivered.";
		}
	}
}

function readyLine(feedback: ReviewFeedbackDetail): string {
	switch (feedback.destination) {
		case "PRACTICE_PAGE": {
			return "It is ready on the developer’s practice pages. It counts as delivered when they open it.";
		}
		case "CONVERSATION": {
			return "It is ready for the developer’s next conversation with Hephaestus, which is what delivers it.";
		}
		case "ON_WORK": {
			return feedback.sends.some((send) => send.state === "UNCERTAIN")
				? "A write was not confirmed. The provider is checked before anything is posted again."
				: "Delivery is still in progress. This updates as the copies not yet posted are tried again.";
		}
		default: {
			return "It is ready. This version of Hephaestus does not recognize where it goes.";
		}
	}
}

function canChangeWithdrawal(feedback: ReviewFeedbackDetail): boolean {
	return (
		feedback.withdrawn ||
		feedback.state === "READY" ||
		feedback.state === "DELIVERED" ||
		feedback.state === "UNCONFIRMED" ||
		isPartialDelivery(feedback)
	);
}

/**
 * What an admin can do about the feedback now, besides withdrawing or restoring it. Undefined for
 * feedback that can be neither withdrawn nor restored.
 */
export function feedbackActions(
	feedback: ReviewFeedbackDetail,
): { checkDelivery: boolean; retryWithdrawal: boolean } | undefined {
	return canChangeWithdrawal(feedback)
		? {
				checkDelivery: deliveryCheck(feedback) === "available",
				retryWithdrawal: withdrawalCorrection(feedback) === "retryable",
			}
		: undefined;
}

export const WITHDRAW_DESCRIPTIONS = {
	ON_WORK:
		"Copies already posted on the work are retracted there, and nothing more is posted. Their receipts stay on this sheet, and the observations behind it are unchanged.",
	PRACTICE_PAGE:
		"It comes off the developer’s practice pages and out of the feedback given to later reviews and conversations. The observations behind it are unchanged. A developer who already saw it sees that it was withdrawn, not your reason.",
	CONVERSATION:
		"Hephaestus does not raise it in a conversation, and it leaves the feedback given to later reviews. The observations behind it are unchanged.",
} satisfies Record<string, string>;

// No removal can reach a comment whose write is unknown: it has no provider reference until found.
const UNKNOWN_WRITE_WITHDRAW_DESCRIPTION =
	"An unconfirmed comment may still be on the work. Hephaestus can retract that comment only if a check finds it. Receipts and observations are kept.";

/** What withdrawing the feedback does, before the admin confirms it. */
export function withdrawDescription(feedback: ReviewFeedbackDetail): string {
	if (deliveryCheck(feedback) === undefined) {
		return definitionFor(
			WITHDRAW_DESCRIPTIONS,
			feedback.destination,
			"It is withdrawn wherever it went. The observations behind it are unchanged.",
		);
	}
	// Posted copies beside the unknown one are still retracted the usual way.
	return feedback.copies.some((copy) => copy.state === "POSTED")
		? `Copies already posted on the work are retracted there. ${UNKNOWN_WRITE_WITHDRAW_DESCRIPTION}`
		: UNKNOWN_WRITE_WITHDRAW_DESCRIPTION;
}
