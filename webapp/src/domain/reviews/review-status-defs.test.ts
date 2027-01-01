import { describe, expect, it } from "vitest";

import { ITEM_EVENT_REASON_SENTENCES } from "@/domain/learning/item-event-defs";
import {
	OWN_REVIEW_STATUS_DEFS,
	REVIEW_STATUS_DEFS,
	feedbackPending,
	shownReviewStatusDef,
	reviewPracticeStatusDef,
	reviewReasonSentence,
} from "./review-status-defs";

it("refreshes a finished review until both feedback decisions settle", () => {
	expect(feedbackPending(undefined)).toBe(false);
	expect(feedbackPending({ work: "PENDING" })).toBe(true);
	expect(feedbackPending({ work: "FEEDBACK", personal: "PENDING" })).toBe(true);
	expect(feedbackPending({ work: "FEEDBACK", personal: "NOT_WRITTEN" })).toBe(false);
});

describe("reasons that only old rows hold", () => {
	it("says why an old event cannot start a review", () => {
		expect(ITEM_EVENT_REASON_SENTENCES.LEGACY_REVIEW_UNBOUND).toBe(
			"An earlier version recorded this review without naming which review it was, so it cannot start.",
		);
	});
});

describe("reasons for withholding a review", () => {
	it("describes a practice whose evidence settings cannot be used for this work", () => {
		expect(reviewReasonSentence("source_contract_unsupported")).toBe(
			"Hephaestus cannot use this practice’s evidence settings for this work. Ask a workspace admin to check them.",
		);
	});
	it("describes a practice whose Review on or About settings do not fit this kind of work", () => {
		expect(reviewReasonSentence("item_capability_unsupported")).toBe(
			"Hephaestus cannot use this practice’s Review on or About settings for this kind of work. Ask a workspace admin to check them.",
		);
	});
	it.each([
		["ENGINE_CHANGED", "Hephaestus was updated before the review finished."],
		["READINESS_REFUSED", "Something the review needs was not ready."],
		[
			"WORKFLOW_FAILED",
			"The practice’s workflow has a fault. It did not start, stopped on an error or gave no check.",
		],
		["EARLIER_RESULT", "An earlier review of this work has the check."],
		["BOT_AUTHOR", "Hephaestus does not review work by bots."],
		["BOT_REVIEWER", "Hephaestus does not review work by bots."],
		[
			"ROLE_UNAVAILABLE",
			"Not reviewed: nobody whom Hephaestus may review here holds the role that this practice is about.",
		],
		[
			"CHECK_WITHHELD",
			"The candidate check failed one of Hephaestus’s checks, so it was not recorded.",
		],
		["OUTSIDE_REVIEW_SCOPE", "This work or this person is outside the workspace’s review scope."],
		[
			"CHECKS_PENDING",
			"Not reviewed yet: this practice needs the checks of this commit, and they had not finished.",
		],
		[
			"NO_CHECKS_REPORTED",
			"Not reviewed: this practice needs the checks of this commit, and none were reported.",
		],
		["BOT_AUTHOR", "Hephaestus does not review work by bots."],
		["MODEL_UNAVAILABLE", "This practice could not run because no review model was available."],
		[
			"MODEL_PURPOSE_UNKNOWN",
			"Not reviewed: the workflow of this practice needs a kind of model that this version of Hephaestus does not know. Ask a workspace admin to choose another workflow in Practice setup. It says nothing about the work.",
		],
		["WORKSPACE_INACTIVE", "The workspace was not active when the candidate check arrived."],
		[
			"COPY_AUTHORITY_UNAVAILABLE",
			"Hephaestus could not confirm the record of whose data this review copied, so the candidate check was not recorded.",
		],
		[
			"quote_unverified",
			"The candidate check failed one of Hephaestus’s checks, so it was not recorded.",
		],
		[
			"duplicate_problem_key",
			"The candidate check failed one of Hephaestus’s checks, so it was not recorded.",
		],
		[
			"PRACTICES_DISABLED",
			"Not reviewed: reviews were turned off before the review reached this practice. It says nothing about the work.",
		],
	])("describes the withholding reason %s", (code, sentence) => {
		expect(reviewReasonSentence(code)).toBe(sentence);
	});
});

describe("the tone of a withheld practice", () => {
	it.each([
		"PRACTICES_DISABLED",
		"PRACTICE_STOPPED",
		"ROLE_UNAVAILABLE",
		"BUDGET",
		"MODEL_UNAVAILABLE",
		"NO_SANDBOX_ROOM",
		null,
	])("is neutral for %s, which nobody has to repair", (reason) => {
		const def = reviewPracticeStatusDef("WITHHELD", reason);
		expect(def.label).toBe("Withheld");
		expect(def.badgeVariant).toBe("outline");
	});
	it.each([
		"source_contract_unsupported",
		"item_capability_unsupported",
		"CHECKS_AWAITING_APPROVAL",
		"MODEL_PURPOSE_UNKNOWN",
	])("is amber for %s, whose sentence names who has to act", (reason) => {
		const def = reviewPracticeStatusDef("WITHHELD", reason);
		expect(def.label).toBe("Withheld, needs action");
		expect(def.badgeVariant).toBe("warning");
	});
	it("keeps the status of a practice that is not withheld, whatever its reason", () => {
		expect(reviewPracticeStatusDef("FAILED", "CHECKS_AWAITING_APPROVAL").label).toBe("Failed");
	});
});

describe("what a completed review says about feedback", () => {
	it("keeps the checks and names a writing failure for the reader who sees it", () => {
		const work = shownReviewStatusDef(REVIEW_STATUS_DEFS, "COMPLETE", null, {
			work: "NOT_WRITTEN",
		});
		const personal = shownReviewStatusDef(OWN_REVIEW_STATUS_DEFS, "COMPLETE", null, {
			work: "FEEDBACK",
			personal: "NOT_WRITTEN",
		});
		expect(work.label).toBe("Complete, feedback not written");
		expect(work.description).toContain("The checks still stand.");
		expect(personal).toStrictEqual(work);
	});

	it("keeps the stored status for a later repair or another reason for silence", () => {
		for (const work of ["FEEDBACK", "NO_FEEDBACK", "NEWER_REVIEW", "PENDING"] as const) {
			expect(shownReviewStatusDef(REVIEW_STATUS_DEFS, "COMPLETE", null, { work })).toBe(
				REVIEW_STATUS_DEFS.COMPLETE,
			);
		}
		expect(shownReviewStatusDef(REVIEW_STATUS_DEFS, "PARTIAL", null, { work: "NOT_WRITTEN" })).toBe(
			REVIEW_STATUS_DEFS.PARTIAL,
		);
	});
});
