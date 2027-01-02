import type { FeedbackCopy, FeedbackSend, ReviewFeedbackDetail } from "@/api/types.gen";

import {
	longFeedbackDetail,
	uncertainWriteFeedbackDetail,
	withdrawnFeedbackDetail,
} from "@/mocks/fixtures/review-records";

const WITHDRAWN_AT = new Date("2026-07-28T16:10:00Z");

/**
 * Feedback whose summary and comments at specific places were posted on the work and then withdrawn. The summary was
 * retracted. `lines` is what the removal left on each comment at a place, and `send` is the removal itself.
 */
export function withdrawnFromWork(
	lines: Pick<FeedbackCopy, "state" | "readback" | "lastError"> &
		Partial<Pick<FeedbackCopy, "stopReason">>,
	send: Pick<FeedbackSend, "state" | "attemptCount" | "lastError">,
): ReviewFeedbackDetail {
	const summary = longFeedbackDetail.copies.find((copy) => copy.kind === "SUMMARY");
	const copies = longFeedbackDetail.copies.map((copy): FeedbackCopy => {
		const posted = {
			...copy,
			postedAt: summary?.postedAt ?? WITHDRAWN_AT,
			externalRef: String(2_481_933 + copy.position),
			stopReason: null,
		};
		return copy.kind === "SUMMARY"
			? { ...posted, state: "RETRACTED", readback: null, lastError: null }
			: { ...posted, ...lines };
	});
	const count = (state: FeedbackCopy["state"]) =>
		copies.filter((copy) => copy.state === state).length;
	return {
		...longFeedbackDetail,
		withdrawn: true,
		copies,
		copyCounts: {
			planned: 0,
			writeStarted: 0,
			posted: count("POSTED"),
			failed: 0,
			withheld: 0,
			retracted: count("RETRACTED"),
		},
		decisions: withdrawnFeedbackDetail.decisions.map((decision) => ({
			...decision,
			feedbackId: longFeedbackDetail.id,
		})),
		sends: [
			{
				feedbackId: longFeedbackDetail.id,
				action: "RETRACT",
				awaitingWriteProof: false,
				createdAt: WITHDRAWN_AT,
				updatedAt: WITHDRAWN_AT,
				nextAttemptAt: WITHDRAWN_AT,
				...send,
			},
		],
	};
}

/**
 * Feedback whose summary write on the work the provider never confirmed. `send` is where its post
 * stands. A withdrawal can only remove a copy with a confirmed provider reference.
 */
export function unknownWriteOnWork(
	send: FeedbackSend["state"],
	{ withdrawn = false }: { withdrawn?: boolean } = {},
): ReviewFeedbackDetail {
	const { id } = uncertainWriteFeedbackDetail;
	return {
		...uncertainWriteFeedbackDetail,
		state: "UNCONFIRMED",
		stopReason: "DELIVERY_UNCONFIRMED",
		withdrawn,
		copies: uncertainWriteFeedbackDetail.copies.map((copy) => ({
			...copy,
			readback: "UNKNOWN" as const,
			stopReason: "DELIVERY_UNCONFIRMED" as const,
			lastError: "Provider visibility is unknown.",
		})),
		sends: uncertainWriteFeedbackDetail.sends.map((post) => ({
			...post,
			state: send,
			attemptCount: 8,
			lastError: "Provider visibility is unknown.",
		})),
		decisions: withdrawn
			? withdrawnFeedbackDetail.decisions.map((decision) => ({ ...decision, feedbackId: id }))
			: [],
	};
}

/**
 * A package whose summary was posted while its comments at specific places' writes stayed unknown. A retraction
 * means it was withdrawn. The summary stays posted if the retraction still waits for proof.
 */
export function partlyUnknownOnWork(
	send: Pick<FeedbackSend, "action" | "state" | "attemptCount" | "awaitingWriteProof">,
): ReviewFeedbackDetail {
	const withdrawn = send.action === "RETRACT";
	const summaryRetracted = withdrawn && !send.awaitingWriteProof;
	const copies = longFeedbackDetail.copies.map((copy): FeedbackCopy =>
		copy.kind === "SUMMARY"
			? {
					...copy,
					state: summaryRetracted ? "RETRACTED" : "POSTED",
					postedAt: copy.postedAt ?? WITHDRAWN_AT,
					externalRef: "2481933",
					readback: null,
					stopReason: null,
					lastError: null,
				}
			: {
					...copy,
					state: "WRITE_STARTED",
					postedAt: null,
					externalRef: null,
					readback: "UNKNOWN",
					stopReason: "DELIVERY_UNCONFIRMED",
					lastError: "Provider visibility is unknown.",
				},
	);
	return {
		...longFeedbackDetail,
		destination: "ON_WORK",
		state: "UNCONFIRMED",
		stopReason: "DELIVERY_UNCONFIRMED",
		withdrawn,
		copies,
		copyCounts: {
			planned: 0,
			writeStarted: copies.length - 1,
			posted: summaryRetracted ? 0 : 1,
			failed: 0,
			withheld: 0,
			retracted: summaryRetracted ? 1 : 0,
		},
		decisions: withdrawn
			? withdrawnFeedbackDetail.decisions.map((decision) => ({
					...decision,
					feedbackId: longFeedbackDetail.id,
				}))
			: [],
		sends: [
			{
				feedbackId: longFeedbackDetail.id,
				createdAt: WITHDRAWN_AT,
				updatedAt: WITHDRAWN_AT,
				nextAttemptAt: WITHDRAWN_AT,
				lastError: "Provider visibility is unknown.",
				...send,
			},
		],
	};
}

export const UNACKNOWLEDGED_REMOVAL = {
	state: "POSTED",
	readback: "TRANSIENT",
	lastError: "Provider correction is not confirmed.",
} as const;

const partlyRetracted = partlyUnknownOnWork({
	action: "RETRACT",
	state: "DONE",
	attemptCount: 8,
	awaitingWriteProof: false,
});

/**
 * The retraction settled with the summary's removal unacknowledged and the notes unknown, so both
 * recoveries apply: retrying the removal, and reading the work for the notes.
 */
export const RETRACTABLE_AND_UNKNOWN: ReviewFeedbackDetail = {
	...partlyRetracted,
	copies: partlyRetracted.copies.map((copy) =>
		copy.kind === "SUMMARY" ? { ...copy, ...UNACKNOWLEDGED_REMOVAL } : copy,
	),
	copyCounts: { ...partlyRetracted.copyCounts, posted: 1, retracted: 0 },
};

/** The feedback after a complete read of the work did not find the copies whose write is unknown. */
export function notFoundOnWork(
	feedback: ReviewFeedbackDetail = unknownWriteOnWork("DONE"),
): ReviewFeedbackDetail {
	const copies = feedback.copies.map((copy): FeedbackCopy =>
		copy.state === "WRITE_STARTED"
			? {
					...copy,
					state: "FAILED",
					readback: "ABSENT",
					stopReason: null,
					lastError: "The read of the work did not find the copy.",
				}
			: copy,
	);
	return {
		...feedback,
		copies,
		copyCounts: {
			...feedback.copyCounts,
			writeStarted: 0,
			failed: copies.filter((copy) => copy.state === "FAILED").length,
		},
		sends: feedback.sends.map((send) => ({ ...send, lastError: null })),
	};
}
