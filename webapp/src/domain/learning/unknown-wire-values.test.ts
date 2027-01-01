import { describe, expect, it } from "vitest";

import {
	itemKindLabel,
	itemKindNoun,
	workKindFilterLabel,
	workKindChoices,
} from "@/domain/items/item-kinds";

import { isKnownValue, UNKNOWN_STATUS_DEF } from "@/components/patterns/status/status-def";

import type { WorkOption } from "@/domain/items/work-options";
import { claimCurrentnessNote, currentnessCopy, UNKNOWN_CURRENTNESS } from "./claim-currentness";
import { evidenceSourceDef } from "@/domain/evidence/evidence-source-defs";
import { copyKindsPhrase } from "@/domain/feedback/feedback-copy-defs";
import { itemEventReasonSentence } from "./item-event-defs";
import {
	partialReviewScope,
	REVIEW_STATUS_DEFS,
	reviewStopReasonSentence,
	shownReviewStatusDef,
} from "@/domain/reviews/review-status-defs";

// Provider vocabularies can reach the client before labels do; unknown values must not become misleading copy.
describe("a value this build has no words for", () => {
	const unknownKind = "tracker.ticket";

	it("names a kind of work generically, in every form", () => {
		expect(workKindFilterLabel(unknownKind, [])).toBe("Other work");
		expect(itemKindLabel(unknownKind)).toBe("Other work");
		expect(itemKindLabel(unknownKind, 2)).toBe("Other work");
		expect(itemKindNoun(unknownKind, 1)).toBe("piece of work");
		expect(itemKindNoun(unknownKind, 3)).toBe("pieces of work");
	});

	it("names a read source generically", () => {
		expect(evidenceSourceDef("scm.future-source").label).toBe("Another source");
	});
});

describe("the words for a kind of work", () => {
	it("uses the document tool on the row even when two tools share a filter", () => {
		const document = {
			kind: "outline.document",
			key: "outline.document",
			statuses: [],
			provider: "OUTLINE",
			group: "Documents",
			name: { one: "document", many: "documents" },
			part: { one: "section", many: "sections" },
			events: [],
			roles: ["AUTHOR"],
			peopleRoles: [],
			onWork: [],
		} satisfies WorkOption;
		const chapter = {
			...document,
			provider: "QUILLROOM",
			name: { one: "chapter", many: "chapters" },
		} satisfies WorkOption;
		const options = [document, chapter];
		expect(workKindChoices(options)).toStrictEqual(["outline.document"]);
		expect(workKindFilterLabel(document.kind, [...options, chapter])).toBe(
			"Documents and chapters",
		);
		expect(itemKindLabel(document.kind, 1, [chapter])).toBe("Chapter");
		expect(itemKindLabel(document.kind, 1, [document])).toBe("Document");
		expect(itemKindLabel(document.kind, 1, options)).toBe(
			itemKindLabel(document.kind, 1, [chapter, document]),
		);
	});

	it("names the collective across tools and the native kind for one tool", () => {
		const change = {
			kind: "github.pull_request",
			group: "Code changes",
			key: "gitlab.merge_request",
			statuses: [],
			provider: "GITLAB",
			events: [],
			roles: [],
			peopleRoles: [],
			onWork: [],
			name: { one: "merge request", many: "merge requests" },
			part: { one: "line", many: "lines" },
		} satisfies WorkOption;
		const options = [
			change,
			{ ...change, provider: "GITHUB", name: { one: "pull request", many: "pull requests" } },
		];
		expect(itemKindNoun(change.kind, 1)).toBe("code change");
		expect(workKindFilterLabel(change.kind, options)).toBe("Merge requests and pull requests");
		expect(workKindFilterLabel(change.kind, [change])).toBe("Merge requests");
		expect(itemKindNoun(change.kind, 2, options)).toBe("code changes");
		expect(itemKindLabel(change.kind, 1, [change])).toBe("Merge request");
	});

	it("names work whose kind is missing as reviewed work", () => {
		expect(itemKindLabel(undefined)).toBe("Reviewed work");
		expect(itemKindNoun(undefined, 2)).toBe("pieces of reviewed work");
	});
});

it("explains why the waiting review ended when the work closed", () => {
	expect(itemEventReasonSentence("ITEM_CLOSED", "event")).toBe(
		"The work was closed, merged or archived before the review could start.",
	);
});

it("names an earlier event for a duplicate pin and an active review for a duplicate request", () => {
	expect(itemEventReasonSentence("CONCURRENT_DUPLICATE", "event")).toBe(
		"An earlier event of the same kind already recorded this version of the work.",
	);
	expect(itemEventReasonSentence("CONCURRENT_DUPLICATE")).toBe(
		"Another review of the same work was already starting.",
	);
});

// The API types these enums as open strings: a newer server can send a value that this build has no
// words for, and each surface says so instead of showing nothing or crashing.
describe("an open enum value that this build does not know", () => {
	const value = "SOMETHING_NEW";

	it("is not mistaken for a known one", () => {
		expect(isKnownValue(REVIEW_STATUS_DEFS, value)).toBe(false);
		expect(isKnownValue(REVIEW_STATUS_DEFS, "QUEUED")).toBe(true);
	});

	it("shows a review status as Unknown", () => {
		expect(shownReviewStatusDef(REVIEW_STATUS_DEFS, value, undefined)).toBe(UNKNOWN_STATUS_DEF);
		expect(UNKNOWN_STATUS_DEF.label).toBe("Unknown");
	});

	it("says that a stop reason, or the reason a review did not start, is not recognized", () => {
		expect(reviewStopReasonSentence(value)).toBe(
			"It stopped for a reason that this version of Hephaestus does not recognize.",
		);
		expect(itemEventReasonSentence(value)).toBe(
			"It did not start, for a reason that this version of Hephaestus does not recognize.",
		);
	});

	it("names no scope for a review kind", () => {
		expect(partialReviewScope(value)).toBeUndefined();
	});

	it("reads a check's currentness as unknown, never as current", () => {
		expect(currentnessCopy({ currentness: value })).toBe(UNKNOWN_CURRENTNESS);
		expect(UNKNOWN_CURRENTNESS.badge).toBe("Status unknown");
		expect(claimCurrentnessNote({ currentness: value })).toBe(
			"This version of Hephaestus cannot tell whether this Check is current.",
		);
	});

	it("counts a copy of an unknown kind as a copy of another kind", () => {
		expect(copyKindsPhrase([{ kind: value }, { kind: "SUMMARY" }])).toBe(
			"a copy of another kind and a summary",
		);
	});
});
