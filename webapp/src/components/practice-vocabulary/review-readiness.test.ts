import { describe, expect, it } from "vitest";

import type { ModelAssignment } from "@/api/types.gen";

import {
	availableReviewBinding,
	reviewModelRunnable,
	reviewModelServes,
	reviewReadinessDescription,
} from "./review-readiness";

const undeclared: ModelAssignment = {
	purpose: "PRACTICE_REVIEW",
	dataHandlingTier: "UNDECLARED",
	enabled: true,
	ready: false,
	servedTiers: [],
};
const inHouse: ModelAssignment = {
	purpose: "PRACTICE_REVIEW",
	dataHandlingTier: "IN_HOUSE",
	enabled: true,
	ready: true,
	servedTiers: ["IN_HOUSE", "CLOUD", "UNDECLARED"],
};
const cloud: ModelAssignment = {
	purpose: "PRACTICE_REVIEW",
	dataHandlingTier: "CLOUD",
	enabled: true,
	ready: true,
	servedTiers: [],
};

describe("workspace review model readiness", () => {
	it("recognizes a ready declared tier even when the undeclared slot is not ready", () => {
		const binding = availableReviewBinding([undeclared, inHouse]);
		expect(binding).toBe(inHouse);
		expect(reviewModelRunnable({ status: "ready", binding })).toBe(true);
	});

	it("names the strictest ready tier, the one within the most developers' choices", () => {
		expect(availableReviewBinding([cloud, inHouse])).toBe(inHouse);
	});

	it("does not mistake a ready conversation assignment for a practice-review model", () => {
		expect(
			availableReviewBinding([
				{
					purpose: "CONVERSATION",
					dataHandlingTier: "IN_HOUSE",
					enabled: true,
					ready: true,
					servedTiers: ["IN_HOUSE", "CLOUD"],
				},
			]),
		).toBeUndefined();
	});

	it("names the members whom a model outside the organization leaves out", () => {
		for (const dataHandlingTier of ["CLOUD", "UNDECLARED"] as const) {
			expect(
				reviewReadinessDescription({
					enabled: true,
					model: {
						status: "ready",
						binding: { ...cloud, dataHandlingTier, servedTiers: ["CLOUD", "UNDECLARED"] },
					},
				}),
			).toMatch(/every member except those who chose No AI or In-house\./u);
		}
	});

	it("says which declared tier is in force while reviews run", () => {
		expect(
			reviewReadinessDescription({ enabled: true, model: { status: "ready", binding: inHouse } }),
		).toBe(
			"Practice reviews are on and a review model declared as In-house is ready. It reviews the work of every member except those who chose No AI. Feedback mode decides separately where observations become feedback.",
		);
		expect(
			reviewReadinessDescription({
				enabled: true,
				model: { status: "ready", binding: { ...undeclared, ready: true } },
			}),
		).toMatch(/a review model with no declared data handling is ready/u);
		expect(reviewReadinessDescription({ enabled: true, model: { status: "ready" } })).toMatch(
			/no review model is ready/u,
		);
	});
});

describe("whether a review model serves members", () => {
	it("follows the served tiers of any review binding", () => {
		expect(reviewModelServes([undeclared, inHouse])).toBe(true);
		expect(reviewModelServes([undeclared, cloud])).toBe(false);
		expect(reviewModelServes([])).toBe(false);
	});

	it("counts no other purpose as a review model", () => {
		expect(reviewModelServes([{ ...inHouse, purpose: "CONVERSATION" }])).toBe(false);
	});
});
