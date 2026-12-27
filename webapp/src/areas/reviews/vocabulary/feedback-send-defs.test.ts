import { describe, expect, it } from "vitest";

import { FeedbackDestinationSchema, FeedbackSendActionSchema } from "@/api/schemas.gen";
import type { FeedbackCopy, FeedbackSend, ReviewFeedbackDetail } from "@/api/types.gen";
import {
	notFoundOnWork,
	partlyUnknownOnWork,
	RETRACTABLE_AND_UNKNOWN,
	UNACKNOWLEDGED_REMOVAL,
	unknownWriteOnWork,
	withdrawnFromWork,
} from "@/areas/reviews/admin/practice-reviews/feedback-delivery-fixtures";
import {
	deliveredFeedbackDetail,
	withdrawnFeedbackDetail,
	uncertainWriteFeedbackDetail,
} from "@/areas/reviews/admin/practice-reviews/fixtures";

import {
	anotherAccountLine,
	deliveryCheck,
	FEEDBACK_SEND_ACTION_LABELS,
	feedbackActions,
	feedbackNow,
	MARKED_COMMENT_NOW,
	sendWords,
	withdrawalCorrection,
	WITHDRAWN_NOW,
} from "./feedback-send-defs";

type Checked = Pick<ReviewFeedbackDetail, "destination" | "sends" | "copies">;

/** A summary on the work whose write the provider never confirmed, after its post stopped trying. */
function unknownWrite({
	copy = {},
	send = {},
	destination = "ON_WORK",
}: {
	copy?: Partial<FeedbackCopy>;
	send?: Partial<FeedbackSend>;
	destination?: ReviewFeedbackDetail["destination"];
} = {}): Checked {
	return {
		destination,
		sends: uncertainWriteFeedbackDetail.sends.map((post) => ({
			...post,
			action: "POST" as const,
			state: "DONE" as const,
			...send,
		})),
		copies: uncertainWriteFeedbackDetail.copies.map((written) => ({
			...written,
			state: "WRITE_STARTED" as const,
			postedAt: null,
			externalRef: null,
			readback: "UNKNOWN" as const,
			...copy,
		})),
	};
}

describe("send action words", () => {
	it("names every action that the API lists", () => {
		expect(Object.keys(FEEDBACK_SEND_ACTION_LABELS).sort()).toStrictEqual(
			[...FeedbackSendActionSchema.examples].sort(),
		);
	});

	it("says no more than it knows about an action of a newer server", () => {
		const words = deliveredFeedbackDetail.sends.map((send) =>
			sendWords(deliveredFeedbackDetail, {
				...send,
				action: "ACTION_OF_A_NEWER_SERVER",
				state: "PENDING",
			}),
		);
		expect(words).toStrictEqual([
			{
				title: "Waiting to be sent",
				action: "Another action on the copies",
				nextAttempt: true,
			},
		]);
	});
});

describe("deliveryCheck", () => {
	it("offers a check once the post finished with the write still unknown", () => {
		expect(deliveryCheck(unknownWrite())).toBe("available");
	});

	// The outbox deletes an ended send. The server then rechecks the copies alone.
	it("offers a check when the send is gone with the write still unknown", () => {
		expect(deliveryCheck({ ...unknownWrite(), sends: [] })).toBe("available");
		expect(
			deliveryCheck({ ...unknownWrite({ copy: { readback: "ABSENT" } }), sends: [] }),
		).toBeUndefined();
	});

	// A withdrawal with no posted copy needs a check before it can remove anything.
	it("offers a check on withdrawn feedback too", () => {
		const withdrawn: ReviewFeedbackDetail = {
			...uncertainWriteFeedbackDetail,
			...unknownWrite(),
			withdrawn: true,
		};
		expect(deliveryCheck(withdrawn)).toBe("available");
	});

	// A retraction skips a copy it has no reference for, so once it settles only a check reaches it.
	it("offers a check once a retraction settled with a write still unknown", () => {
		expect(deliveryCheck(unknownWrite({ send: { action: "RETRACT" } }))).toBe("available");
	});

	it("offers a check while a pending retraction waits for proof of its own write", () => {
		const send = { action: "RETRACT", state: "PENDING", awaitingWriteProof: true } as const;
		expect(deliveryCheck(unknownWrite({ send }))).toBe("available");
		expect(deliveryCheck(unknownWrite({ send, copy: { readback: "ABSENT" } }))).toBeUndefined();
	});

	it("offers a check while a pending readback waits for proof of its own write", () => {
		const send = { action: "READBACK", state: "PENDING", awaitingWriteProof: true } as const;
		expect(deliveryCheck(unknownWrite({ send }))).toBe("available");
	});

	it("does not interrupt a queued retraction that is free to run", () => {
		expect(
			deliveryCheck(
				unknownWrite({ send: { action: "RETRACT", state: "PENDING", awaitingWriteProof: false } }),
			),
		).toBeUndefined();
	});

	it.each(["SENDING", "UNCERTAIN"] as const)(
		"reports no check while a retraction is %s",
		(state) => {
			expect(deliveryCheck(unknownWrite({ send: { action: "RETRACT", state } }))).toBeUndefined();
		},
	);

	it.each(["PENDING", "SENDING", "UNCERTAIN"] as const)(
		"reports a check in progress while the post is %s",
		(state) => {
			expect(deliveryCheck(unknownWrite({ send: { state } }))).toBe("checking");
		},
	);

	it.each<[string, Checked]>([
		["a conversation", unknownWrite({ destination: "CONVERSATION" })],
		["the developer's practice pages", unknownWrite({ destination: "PRACTICE_PAGE" })],
		["a write proved absent", unknownWrite({ copy: { state: "FAILED", readback: "ABSENT" } })],
		["an absent readback on the started write", unknownWrite({ copy: { readback: "ABSENT" } })],
		["a provider reference", unknownWrite({ copy: { externalRef: "2481933" } })],
		["a posted time", unknownWrite({ copy: { postedAt: new Date("2026-07-29T08:23:00Z") } })],
		["no started write", unknownWrite({ copy: { writeStartedAt: null } })],
		["a posted copy", unknownWrite({ copy: { state: "POSTED", externalRef: "2481933" } })],
	])("offers nothing with %s", (_case, feedback) => {
		expect(deliveryCheck(feedback)).toBeUndefined();
	});
});

/** Withdrawn feedback whose copy is still on the work after its removal ended. */
function removalEnded(copy: Partial<FeedbackCopy>): ReviewFeedbackDetail {
	return {
		...uncertainWriteFeedbackDetail,
		...unknownWrite({
			send: { action: "RETRACT" },
			copy: { state: "POSTED", externalRef: "2481933", readback: null, ...copy },
		}),
		withdrawn: true,
	};
}

describe("withdrawalCorrection", () => {
	it.each<[string, Partial<FeedbackCopy>]>([
		["the provider did not confirm the removal", { readback: "TRANSIENT" }],
		["another account wrote the copy", { stopReason: "WRITTEN_BY_ANOTHER_ACCOUNT" }],
		["an earlier restore lost its answer", { state: "RETRACTED", readback: "TRANSIENT" }],
	])("offers another try when %s", (_case, copy) => {
		expect(withdrawalCorrection(removalEnded(copy))).toBe("retryable");
		// The outbox deletes an ended send. The server then decides from the copies alone.
		expect(withdrawalCorrection({ ...removalEnded(copy), sends: [] })).toBe("retryable");
	});

	it("is complete when a retracted copy has no unconfirmed restore", () => {
		expect(
			withdrawalCorrection(
				removalEnded({ state: "RETRACTED", stopReason: "WRITTEN_BY_ANOTHER_ACCOUNT" }),
			),
		).toBe("complete");
	});

	it("offers no other try when the provider cannot remove the copy or it has no reference", () => {
		expect(withdrawalCorrection(removalEnded({ stopReason: null }))).toBe("needsAttention");
		expect(
			withdrawalCorrection(
				removalEnded({ stopReason: "WRITTEN_BY_ANOTHER_ACCOUNT", externalRef: null }),
			),
		).toBe("needsAttention");
	});
});

/** A removal of two line notes that another account than the current one wrote. */
const ANOTHER_ACCOUNT = {
	readback: null,
	stopReason: "WRITTEN_BY_ANOTHER_ACCOUNT",
	lastError: "Another account than the current one wrote the posted copy.",
} as const;

const ENDED = { attemptCount: 8, awaitingWriteProof: false } as const;

/** Feedback whose post or removal on the work is not finished cleanly, and what the sheet says of it. */
const ON_WORK_RECORDS: {
	name: string;
	feedback: ReviewFeedbackDetail;
	now: string;
	actions: ReturnType<typeof feedbackActions>;
	send: ReturnType<typeof sendWords>;
}[] = [
	{
		name: "a write that nobody confirmed",
		feedback: unknownWriteOnWork("DONE"),
		now: "A comment was being written to the work, but the provider has not confirmed whether it appeared. It does not count as delivered until that is known. Until then, later reviews post no new feedback for this developer on this work.",
		actions: { checkDelivery: true, retryRemoval: false },
		send: undefined,
	},
	{
		name: "a check of that write in progress",
		feedback: unknownWriteOnWork("PENDING"),
		now: "Hephaestus is confirming whether a comment it began writing appeared on the work. Until the provider confirms it, it does not count as delivered.",
		actions: undefined,
		send: {
			title: "Waiting to check",
			action: "Read the work for the unconfirmed comment",
			note: "This check posts nothing.",
			nextAttempt: true,
		},
	},
	{
		name: "a posted summary and notes that nobody confirmed",
		feedback: partlyUnknownOnWork({ action: "POST", state: "DONE", ...ENDED }),
		now: "Part of this feedback appeared on the work. The rest is not confirmed. Check delivery to find out whether the remaining copies appeared. Until then, later reviews post no new feedback for this developer on this work.",
		actions: { checkDelivery: true, retryRemoval: false },
		send: undefined,
	},
	{
		name: "a comment that no read found",
		feedback: notFoundOnWork(),
		now: "Hephaestus began to write a comment on the work, and then did not find it there. It does not count as delivered. A person may have removed it, so Hephaestus does not post it again.",
		actions: undefined,
		send: { title: "Stopped trying", action: "Post the copies", nextAttempt: false },
	},
	{
		name: "a posted summary and notes that no read found",
		feedback: notFoundOnWork(partlyUnknownOnWork({ action: "POST", state: "DONE", ...ENDED })),
		now: "Part of this feedback appeared on the work. The rest is not confirmed. Hephaestus does not post a comment again that it began to write and then did not find.",
		actions: undefined,
		send: { title: "Stopped trying", action: "Post the copies", nextAttempt: false },
	},
	{
		name: "a check of those notes in progress",
		feedback: partlyUnknownOnWork({ action: "POST", state: "PENDING", ...ENDED }),
		now: "Part of this feedback appeared on the work. The rest is not confirmed. Hephaestus is checking whether the remaining copies appeared on the work.",
		actions: undefined,
		send: {
			title: "Waiting to check",
			action: "Read the work for the unconfirmed comment",
			note: "This check posts nothing.",
			nextAttempt: true,
		},
	},
	{
		name: "a withdrawal while the write was unknown",
		feedback: unknownWriteOnWork("DONE", { withdrawn: true }),
		now: "It is withdrawn, but one copy may still be on the work, because a write was never confirmed. Check delivery to find out. A comment found there is then retracted. The observations behind it are unchanged.",
		actions: { checkDelivery: true, retryRemoval: false },
		send: undefined,
	},
	{
		// Being sent, it may be the first write or a readback; the record does not say which.
		name: "a withdrawal while the post is being sent",
		feedback: unknownWriteOnWork("SENDING", { withdrawn: true }),
		now: "It is withdrawn. Hephaestus is confirming whether a comment it began writing appeared on the work. A comment found there is then retracted. The observations behind it are unchanged.",
		actions: undefined,
		send: {
			title: "Writing or checking",
			action: "Write the comment, or read back the one already started",
			note: "The record does not say which.",
			nextAttempt: true,
		},
	},
	{
		name: "a withdrawal that waits for proof of the write",
		feedback: partlyUnknownOnWork({
			action: "RETRACT",
			state: "PENDING",
			attemptCount: 0,
			awaitingWriteProof: true,
		}),
		now: "It is withdrawn, but 3 copies may still be on the work, because a write was never confirmed. Check delivery to find out. A comment found there is then retracted. The observations behind it are unchanged.",
		actions: { checkDelivery: true, retryRemoval: false },
		send: {
			title: "Waiting for delivery check",
			action: "Retract the posted copies",
			nextAttempt: false,
		},
	},
	{
		name: "a removal that still runs beside unknown writes",
		feedback: partlyUnknownOnWork({ action: "RETRACT", state: "UNCERTAIN", ...ENDED }),
		now: "It is withdrawn. Hephaestus is still removing the copies it posted on the work. The observations behind it are unchanged.",
		actions: undefined,
		send: { title: "Not confirmed", action: "Retract the posted copies", nextAttempt: true },
	},
	{
		name: "a removal that ended beside unknown writes",
		feedback: partlyUnknownOnWork({ action: "RETRACT", state: "DONE", ...ENDED }),
		now: "It is withdrawn, but 2 copies may still be on the work, because a write was never confirmed. Check delivery to find out. A comment found there is then retracted. The observations behind it are unchanged.",
		actions: { checkDelivery: true, retryRemoval: false },
		send: {
			title: "Retraction incomplete",
			action: "Retract the posted copies",
			nextAttempt: false,
		},
	},
	{
		name: "an unacknowledged removal beside unknown writes",
		feedback: RETRACTABLE_AND_UNKNOWN,
		now: "It is withdrawn, but 3 copies may still be on the work, because a write was never confirmed. Check delivery to find out. A comment found there is then retracted. The observations behind it are unchanged.",
		actions: { checkDelivery: true, retryRemoval: true },
		send: {
			title: "Retraction incomplete",
			action: "Retract the posted copies",
			nextAttempt: false,
		},
	},
	{
		name: "a removal that still runs",
		feedback: withdrawnFromWork(UNACKNOWLEDGED_REMOVAL, {
			state: "UNCERTAIN",
			attemptCount: 3,
			lastError: "Provider visibility is unknown.",
		}),
		now: "It is withdrawn. Hephaestus is still removing the copies it posted on the work. The observations behind it are unchanged.",
		actions: undefined,
		send: { title: "Not confirmed", action: "Retract the posted copies", nextAttempt: true },
	},
	{
		name: "a removal that the provider cannot make",
		feedback: withdrawnFromWork(
			{
				state: "POSTED",
				readback: null,
				lastError: "This provider cannot correct the posted copy.",
			},
			{ state: "DONE", attemptCount: 2, lastError: null },
		),
		now: "It is withdrawn, but 2 copies may still be on the work, and Hephaestus cannot remove them. The observations behind it are unchanged.",
		actions: undefined,
		send: {
			title: "Retraction incomplete",
			action: "Retract the posted copies",
			nextAttempt: false,
		},
	},
	{
		name: "copies that another account may have restored",
		feedback: withdrawnFromWork(
			{ ...ANOTHER_ACCOUNT, state: "RETRACTED", readback: "TRANSIENT" },
			{ state: "DONE", attemptCount: 1, lastError: null },
		),
		now: "It is withdrawn, but 2 copies may still be on the work. Another account than the one Hephaestus uses now wrote them, so Hephaestus could not remove them. Someone who can delete other people’s comments there can remove them. Or connect the earlier account again and select Retry removal. The observations behind it are unchanged.",
		actions: { checkDelivery: false, retryRemoval: true },
		send: {
			title: "Retraction incomplete",
			action: "Retract the posted copies",
			nextAttempt: false,
		},
	},
	{
		name: "a removal that every copy has a receipt for",
		feedback: withdrawnFromWork(
			{ state: "RETRACTED", readback: null, lastError: null },
			{ state: "DONE", attemptCount: 2, lastError: null },
		),
		now: "It is withdrawn. Copies it posted on the work are retracted there, and their receipts stay in this history. The observations behind it are unchanged.",
		actions: undefined,
		send: { title: "Retracted", action: "Retract the posted copies", nextAttempt: false },
	},
];

describe("feedback on the work", () => {
	it.each(ON_WORK_RECORDS)("says what $name means and offers what can help", (record) => {
		const { feedback } = record;
		expect(feedbackNow(feedback)).toBe(record.now);
		expect(feedbackActions(feedback)).toStrictEqual(record.actions);
		expect(feedback.sends).toHaveLength(1);
		expect(feedback.sends.map((send) => sendWords(feedback, send))).toStrictEqual([record.send]);
	});

	it("does not call a copy that the check proved absent unconfirmed, and checks it no more", () => {
		const absent: ReviewFeedbackDetail = {
			...unknownWriteOnWork("DONE"),
			state: "FAILED",
			stopReason: null,
			copies: uncertainWriteFeedbackDetail.copies.map((copy) => ({
				...copy,
				state: "FAILED",
				readback: "ABSENT",
			})),
		};
		expect(feedbackNow(absent)).toBeUndefined();
		expect(feedbackActions(absent)).toBeUndefined();
	});

	it("offers neither a withdrawal nor a restore", () => {
		expect(feedbackActions(deliveredFeedbackDetail)).toBeUndefined();
		expect(feedbackActions(withdrawnFeedbackDetail)).toBeUndefined();
	});
});

describe("a comment on an observation marked as incorrect", () => {
	it("offers another removal while the comment can be on the work", () => {
		const marked = { ...deliveredFeedbackDetail, markedComment: "ON_WORK" } as const;
		expect(feedbackActions(marked)).toStrictEqual({ checkDelivery: false, retryRemoval: true });
		expect(feedbackNow(marked)).toBe(MARKED_COMMENT_NOW.ON_WORK);
	});

	it("offers none once Hephaestus took the comment back", () => {
		const marked = { ...deliveredFeedbackDetail, markedComment: "TAKEN_BACK" } as const;
		expect(feedbackActions(marked)).toBeUndefined();
		expect(feedbackNow(marked)).toBe(MARKED_COMMENT_NOW.TAKEN_BACK);
	});
});

describe("anotherAccountLine", () => {
	it.each<[string, Partial<FeedbackCopy>, string]>([
		[
			"posted",
			{ state: "POSTED", readback: null },
			"Another account than the one Hephaestus uses now wrote it, so Hephaestus could not remove it.",
		],
		[
			"retracted",
			{ state: "RETRACTED", readback: null },
			"Another account than the one Hephaestus uses now wrote it, so Hephaestus could not restore its words.",
		],
		[
			"retracted, while an earlier restore lost its answer",
			{ state: "RETRACTED", readback: "TRANSIENT" },
			"An earlier restore may have put its words back. Another account than the one Hephaestus uses now wrote it, so Hephaestus could not change it.",
		],
	])("says what the authorship stopped on a copy that is %s", (_case, fields, line) => {
		const copies = uncertainWriteFeedbackDetail.copies.map((copy) => ({ ...copy, ...fields }));
		expect(copies.map(anotherAccountLine)).toStrictEqual([line]);
	});
});

// The API types the destination as an open enum, so the compiler no longer holds this map to every value.
describe("the words of a withdrawal", () => {
	it("name every destination that the API lists", () => {
		expect(Object.keys(WITHDRAWN_NOW).sort()).toStrictEqual(
			[...FeedbackDestinationSchema.examples].sort(),
		);
	});
});
