import { describe, expect, it } from "vitest";
import type { ResultEvidence } from "@/api/types.gen";
import { toEvidenceCheck } from "./evidence";

const NO_EVIDENCE: ResultEvidence = {
	citations: [],
	openQuestions: [],
	search: null,
	inapplicability: null,
};

describe("toEvidenceCheck", () => {
	it("says where a search looked, what it read and how far the absence reaches", () => {
		expect(
			toEvidenceCheck({
				...NO_EVIDENCE,
				search: {
					lookedFor: "a test exercising the new branch",
					consulted: ["scm.pull-request.diff", "scm.repository.tree"],
					boundary: "every test file the diff touches and the repository's own test tree",
				},
			}),
		).toStrictEqual([
			{ term: "Looked for", detail: "a test exercising the new branch" },
			{ term: "Read", detail: "The code changes and Files and history in the repository" },
			{
				term: "How far it reached",
				detail: "every test file the diff touches and the repository's own test tree",
			},
		]);
	});

	it("says when the practice applies and the fact that left it nothing to judge", () => {
		expect(
			toEvidenceCheck({
				...NO_EVIDENCE,
				inapplicability: {
					prerequisite: "a change that calls out of the process",
					consulted: ["scm.pull-request.diff"],
					ruledOutBy: "nothing in the diff calls out of the process",
				},
			}),
		).toStrictEqual([
			{ term: "Applies when", detail: "a change that calls out of the process" },
			{ term: "Read", detail: "The code changes" },
			{
				term: "Nothing to judge because",
				detail: "nothing in the diff calls out of the process",
			},
		]);
	});

	it("shows the match account of an inapplicability warrant", () => {
		expect(
			toEvidenceCheck({
				...NO_EVIDENCE,
				inapplicability: {
					prerequisite: "an active AuthService",
					consulted: ["scm.repository.tree"],
					ruledOutBy: "No active AuthService exists in the checkout.",
					hits: "Both matches are commented-out registrations.",
				},
			}),
		).toContainEqual({
			term: "What it found",
			detail: "Both matches are commented-out registrations.",
		});
	});

	it("leaves open questions to their own section, so they never read as a check", () => {
		expect(
			toEvidenceCheck({
				...NO_EVIDENCE,
				openQuestions: [
					{
						openQuestion: "whether the rename was asked for",
						wouldSettleIt: "the review thread the description points at",
						citation: null,
					},
				],
			}),
		).toStrictEqual([]);
	});

	it("shows what a search found when the result says so", () => {
		const search = {
			lookedFor: "a changelog entry",
			boundary: "the files this change touches",
			consulted: [],
			hits: "Each match is an older release's entry.",
		};
		expect(toEvidenceCheck({ ...NO_EVIDENCE, search }).at(-1)).toStrictEqual({
			term: "What it found",
			detail: "Each match is an older release's entry.",
		});
	});

	it("names an unknown source kind generically and drops the pair when nothing was consulted", () => {
		const search = {
			lookedFor: "a changelog entry",
			boundary: "the files this change touches",
		};
		expect(
			toEvidenceCheck({
				...NO_EVIDENCE,
				search: { ...search, consulted: ["future.source"] },
			})[1],
		).toStrictEqual({ term: "Read", detail: "Another source" });
		expect(
			toEvidenceCheck({
				...NO_EVIDENCE,
				search: { ...search, consulted: [] },
			}).map(({ term }) => term),
		).toStrictEqual(["Looked for", "How far it reached"]);
	});

	it("has nothing to say about a result with no warrant at all", () => {
		expect(toEvidenceCheck(null)).toStrictEqual([]);
		expect(toEvidenceCheck(NO_EVIDENCE)).toStrictEqual([]);
	});
});
