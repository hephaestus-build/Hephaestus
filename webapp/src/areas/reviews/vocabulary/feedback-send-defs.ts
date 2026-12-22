import { CheckCheckIcon, CircleHelpIcon, ClockIcon, LoaderIcon } from "lucide-react";

import type { FeedbackCopy, FeedbackSend, ReviewFeedbackDetail } from "@/api/types.gen";

import type { StatusDefs } from "@/components/common/status-def";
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
 * the outbox deletes an ended send, and the copies then decide. A queued retraction can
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
	if (
		send === undefined ||
		send.state === "DONE" ||
		(send.state === "PENDING" && send.action === "RETRACT" && send.awaitingWriteProof)
	) {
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
