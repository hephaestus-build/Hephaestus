import { describe, expect, it } from "vitest";

import { ITEM_EVENT_REASON_SENTENCES } from "./item-event-defs";
import {
	OWN_REVIEW_STATUS_DEFS,
	REVIEW_STATUS_DEFS,
	feedbackPending,
	shownReviewStatusDef,
	REVIEW_STOP_REASON_SENTENCES,
	reviewReasonSentence,
} from "./review-status-defs";

it("refreshes a finished review until both feedback decisions settle", () => {
	expect(feedbackPending(undefined)).toBe(false);
	expect(feedbackPending({ work: "PENDING" })).toBe(true);
	expect(feedbackPending({ work: "FEEDBACK", personal: "PENDING" })).toBe(true);
	expect(feedbackPending({ work: "FEEDBACK", personal: "NOT_WRITTEN" })).toBe(false);
});

describe("reasons that only old rows hold", () => {
	it("says what was not recorded about a stopped review, and nothing about the work", () => {
		expect(REVIEW_STOP_REASON_SENTENCES.LEGACY_FAILURE).toBe(
			"It was cancelled before Hephaestus recorded why.",
		);
		expect(REVIEW_STOP_REASON_SENTENCES.LEGACY_SCOPE_UNKNOWN).toBe(
			"It ran before Hephaestus recorded what it covered.",
		);
	});
	it("says why an old event cannot start a review", () => {
		expect(ITEM_EVENT_REASON_SENTENCES.LEGACY_REVIEW_UNBOUND).toBe(
			"An earlier version recorded this review without naming which review it was, so it cannot start.",
		);
	});
});

describe("legacy withholding reasons", () => {
	it("describes retained ambiguity without selecting a result", () => {
		expect(reviewReasonSentence("LEGACY_AMBIGUOUS_RESULTS")).toBe(
			"This review keeps several historical results for the same practice and work without choosing one as its answer.",
		);
	});
	it("describes an unbound historical reuse through the same registry", () => {
		expect(reviewReasonSentence("LEGACY_REUSE_UNBOUND")).toBe(
			"This review referred to an earlier result that could not be identified exactly.",
		);
	});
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
			"The workflow used to check this practice has a fault. It did not start, stopped on an error or gave no result.",
		],
		["BOT_AUTHOR", "Hephaestus does not review work by bots."],
		["BOT_REVIEWER", "Hephaestus does not review work by bots."],
		["ROLE_UNAVAILABLE", "No eligible person holds the role this practice checks."],
		["WORK_NOT_PERMITTED", "Hephaestus may not use this work. The setup is correct."],
		[
			"RESULT_WITHHELD",
			"The candidate result failed one of Hephaestus’s checks, so it was not recorded.",
		],
		[
			"ROLE_AMBIGUOUS",
			"More than one eligible person holds the role that this practice is about, and Hephaestus does not guess which one.",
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
			"Not reviewed: this practice needs a kind of model that this version of Hephaestus does not know. It says nothing about the work.",
		],
		["WORKSPACE_INACTIVE", "The workspace was not active when the candidate result arrived."],
		[
			"COPY_AUTHORITY_UNAVAILABLE",
			"Hephaestus could not confirm the record of whose data this review copied, so the candidate result was not recorded.",
		],
		[
			"quote_unverified",
			"The candidate result failed one of Hephaestus’s checks, so it was not recorded.",
		],
		[
			"duplicate_problem_key",
			"The candidate result failed one of Hephaestus’s checks, so it was not recorded.",
		],
	])("describes the withholding reason %s", (code, sentence) => {
		expect(reviewReasonSentence(code)).toBe(sentence);
	});
});

describe("what a completed review says about feedback", () => {
	it("keeps the results and names a writing failure for the reader who sees it", () => {
		const work = shownReviewStatusDef(REVIEW_STATUS_DEFS, "COMPLETE", null, {
			work: "NOT_WRITTEN",
		});
		const personal = shownReviewStatusDef(OWN_REVIEW_STATUS_DEFS, "COMPLETE", null, {
			work: "FEEDBACK",
			personal: "NOT_WRITTEN",
		});
		expect(work.label).toBe("Complete, feedback not written");
		expect(work.description).toContain("The results still stand.");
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
