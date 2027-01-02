import { describe, expect, it, vi } from "vitest";

import { definitionOf } from "@/mocks/fixtures/practice";
import { mockDefinitionOptions, mockPullRequestItemType, practiceValueOf } from "./fixtures";
import {
	blankDraft,
	keptUnused,
	definitionOfDraft,
	draftErrors,
	draftOf,
	freshKindDraft,
	kindDraftOf,
	NO_GROUP,
	type PracticeDefinitionDraft,
} from "./practice-definition-draft";

const reveals = { revealTechnical: vi.fn(), revealGuide: vi.fn() };

function draft(overrides: Partial<PracticeDefinitionDraft> = {}): PracticeDefinitionDraft {
	return { ...draftOf(practiceValueOf()), ...overrides };
}

function saved(value: PracticeDefinitionDraft) {
	return definitionOfDraft(value, mockPullRequestItemType);
}

describe("definitionOfDraft", () => {
	it("gives back an untouched practice exactly as it was loaded", () => {
		expect(saved(draft())).toStrictEqual(practiceValueOf());
	});

	it("keeps every character that the review reads during an unrelated edit", () => {
		const loaded = practiceValueOf({
			name: "Keep the change reviewable\n",
			appliesWhen: { anyOf: [{ merged: true }], otherwise: "The change has not merged.\n" },
			reviewedBy: {
				by: "HEPHAESTUS",
				humanReason: null,
				limits: [{ code: "RUNTIME_NOT_OBSERVED", description: "Runtime not observed.\n" }],
			},
			criteria: "Each change states its purpose.\n",
			guidance: {
				...practiceValueOf().definition.guidance,
				whyItMatters: "It helps the next reader.\n",
			},
		});
		expect(
			saved({ ...draftOf(loaded), commentAtPlace: !loaded.definition.commentAtPlace }).definition,
		).toStrictEqual({ ...loaded.definition, commentAtPlace: !loaded.definition.commentAtPlace });
	});

	it("keeps the reads and limits when people review the practice", () => {
		const value = saved(
			draft({
				extensions: [".ts"],
				reviewedBy: {
					by: "PEOPLE",
					humanReason: { code: "MEETING_NOT_CAPTURED", description: "Decided in a meeting.\n" },
					limits: [
						{ rowId: "a", code: "RUNTIME_NOT_OBSERVED", description: "Runtime not observed." },
					],
				},
			}),
		).definition;

		expect(value.reads.sources).not.toStrictEqual([]);
		expect(value.reads.extensions).toStrictEqual([".ts"]);
		expect(value.reviewedBy).toStrictEqual({
			by: "PEOPLE",
			humanReason: { code: "MEETING_NOT_CAPTURED", description: "Decided in a meeting.\n" },
			limits: [{ code: "RUNTIME_NOT_OBSERVED", description: "Runtime not observed." }],
		});
	});

	it("drops a saved human reason when the practice goes back to Hephaestus", () => {
		const people = practiceValueOf({
			reviewedBy: {
				by: "PEOPLE",
				humanReason: { code: "MEETING_NOT_CAPTURED", description: "Decided in a meeting." },
				limits: [],
			},
		});
		const value = draftOf(people);
		expect(
			saved({ ...value, reviewedBy: { ...value.reviewedBy, by: "HEPHAESTUS" } }).definition
				.reviewedBy,
		).toStrictEqual({ by: "HEPHAESTUS", humanReason: null, limits: [] });
	});

	it("saves Going well and the other guidance trimmed, and blank guidance as null", () => {
		const { guidance } = saved(
			draft({ goingWell: "  You keep changes small.  ", whyItMatters: " " }),
		).definition;
		expect(guidance.goingWell).toBe("You keep changes small.");
		expect(guidance.whyItMatters).toBeNull();
	});

	it("keeps the reads and moves the practice out of its group", () => {
		const value = saved(draft({ groupSlug: NO_GROUP }));
		expect(value.groupSlug).toBeNull();
		expect(value.definition.reads).toStrictEqual({ sources: draft().settings.reads });
	});

	it("keeps the file extensions when another field or the read sources change, and saves none when cleared", () => {
		const { reads } = practiceValueOf().definition;
		const loaded = draftOf(practiceValueOf({ reads: { ...reads, extensions: [".java", ".ts"] } }));
		const sources = reads.sources.slice(0, 1);

		expect(saved({ ...loaded, name: "Explain every change" }).definition.reads).toStrictEqual({
			...reads,
			extensions: [".java", ".ts"],
		});
		expect(
			saved({ ...loaded, settings: { ...loaded.settings, reads: sources } }).definition.reads,
		).toStrictEqual({ sources, extensions: [".java", ".ts"] });
		expect(saved({ ...loaded, extensions: undefined }).definition.reads).toStrictEqual(reads);
	});

	it("starts another kind of work without file extensions and gives them back with the kind", () => {
		const loaded = draft({ extensions: [".ts"] });
		const kept = kindDraftOf(loaded);
		const other = { ...loaded, ...freshKindDraft(mockPullRequestItemType) };

		expect(saved(other).definition.reads).not.toHaveProperty("extensions");
		expect(saved({ ...other, ...kept }).definition.reads.extensions).toStrictEqual([".ts"]);
	});
});

describe("keptUnused", () => {
	it("names nothing while Hephaestus reviews the practice", () => {
		expect(keptUnused(draft({}))).toStrictEqual([]);
	});

	it("names what the practice keeps, unused, while Nobody reviews it", () => {
		const value = draft();
		expect(
			keptUnused({ ...value, reviewedBy: { ...value.reviewedBy, by: "NOBODY" } }),
		).toStrictEqual(["the read sources"]);
	});
});

const errorsOf = (value: PracticeDefinitionDraft, mode: "create" | "edit" = "edit") =>
	draftErrors(value, mode, mockDefinitionOptions, reveals).summary.map((entry) => entry.message);

describe("draftErrors", () => {
	it("accepts a loaded practice", () => {
		expect(errorsOf(draft())).toStrictEqual([]);
	});

	it("requires a reason when people review the practice", () => {
		const value = draft();
		expect(
			errorsOf({
				...value,
				reviewedBy: { ...value.reviewedBy, by: "PEOPLE" },
			}),
		).toStrictEqual(["Say why people review this practice, in at most 500 characters."]);
	});

	it("requires a source Hephaestus must read", () => {
		expect(errorsOf(draft({ settings: { ...draft().settings, reads: [] } }))).toStrictEqual([
			"Set at least one source to Required. A review cannot run without one.",
		]);
	});

	it("refuses a role the item type does not have, and accepts the work itself", () => {
		expect(errorsOf(draft({ about: "REQUESTER" }))).toStrictEqual([
			"Choose a role this kind of work has, or The work.",
		]);
		expect(errorsOf(draft({ about: null }))).toStrictEqual([]);
	});

	it("lists every refused field of a blank practice in the order the form shows them", () => {
		expect(errorsOf(blankDraft(mockPullRequestItemType), "create")).toStrictEqual([
			"Enter a name of 3 to 128 characters.",
			"Enter what to look for.",
			"Set at least one source to Required. A review cannot run without one.",
			"Enter an identifier of 1–64 lowercase letters, numbers and single hyphens.",
		]);
	});

	it("keeps MERGER where the item type offers it", () => {
		expect(errorsOf(draft({ about: "MERGER" }))).toStrictEqual([]);
		expect(definitionOf({ about: "MERGER" }).about).toBe("MERGER");
	});
});

describe("practice route identifiers", () => {
	it.each(["reviews", "definition-options"])("refuses reserved %s before submit", (slug) => {
		const errors = draftErrors(draft({ slug }), "create", mockDefinitionOptions, reveals);
		expect(errors.summary).toContainEqual(
			expect.objectContaining({
				message: "This identifier is not available. Choose a different one.",
			}),
		);
	});
	it.each(["p", "ab", "reviews-summary", "a".repeat(64)])(
		"keeps accepted identifier %s",
		(slug) => {
			const errors = draftErrors(draft({ slug }), "create", mockDefinitionOptions, reveals);
			expect(errors.byField["practice-slug"]).toBeUndefined();
		},
	);
	it.each(["A", "p--q", "a".repeat(65), "p\n"])("refuses malformed identifier %s", (slug) => {
		const errors = draftErrors(draft({ slug }), "create", mockDefinitionOptions, reveals);
		expect(errors.summary).toContainEqual(
			expect.objectContaining({
				message: "Enter an identifier of 1–64 lowercase letters, numbers and single hyphens.",
			}),
		);
	});
});
