import { describe, expect, it } from "vitest";

import type { FeedbackCopy, FeedbackSend, ReviewFeedbackDetail } from "@/api/types.gen";
import { uncertainWriteFeedbackDetail } from "@/areas/reviews/admin/practice-reviews/fixtures";

import { deliveryCheck, withdrawalCorrection } from "./feedback-send-defs";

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
