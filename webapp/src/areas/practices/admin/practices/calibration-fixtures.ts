import type { SavedCase } from "@/api/types.gen";
import { ITEM_KIND } from "@/lib/item-kinds";
import { exampleReference } from "@/stories/integrations/test-data";
import { daysAfter, minutesBefore } from "@/stories/story-clock";
import type { Comparison, TestPlan, VersionTest } from "./calibration";

export const savedCase: SavedCase = {
	caseRef: "case-1",
	expected: null,
	itemId: "52",
	reference: exampleReference({
		id: "52",
		kind: ITEM_KIND.pullRequest,
		provider: "GITHUB",
		nativeLabel: "#52",
		path: "example/web-shop",
		title: "Keep the cart when you change the language",
	}),
	itemVersion: "d543a2f",
	note: "The test instructions should name a browser.",
	noteEditedAt: minutesBefore(30),
	capturedAt: minutesBefore(35),
	expiresAt: daysAfter(4),
	limitations: ["LINKED_WORK_NOT_PROVEN_COMPLETE"],
};
export const savedMergeRequest: SavedCase = {
	...savedCase,
	caseRef: "case-2",
	itemId: "87",
	reference: exampleReference({
		id: "87",
		kind: ITEM_KIND.pullRequest,
		provider: "GITLAB",
		nativeLabel: "!14",
		host: "git.example.org",
		path: "store/checkout",
		title: "Restore the delivery address after sign-in",
	}),
	itemVersion: "c805d13",
	note: "Check both guest and member checkout.",
	limitations: [],
};
export const restrictedCase: SavedCase = {
	...savedCase,
	reference: { availability: "UNAVAILABLE" },
};
export const plan: TestPlan = {
	saved: savedCase,
	versions: [
		{
			title: "Version 2 · Standard",
			name: "Describe the test",
			scope: "Pull request description",
			model: "Review model",
		},
		{
			title: "Version 3 · Standard",
			name: "Describe the test",
			scope: "Description and comments",
			model: "Review model",
		},
	],
	estimatedCost: 0.65,
	limitations: savedCase.limitations,
};
export function finished(version: number, met: boolean): VersionTest {
	return {
		title: `Version ${version} · Standard`,
		name: "Describe the test",
		state: "finished",
		reviewId: `review-${version}`,
		model: "Review model",
		cost: 0.13,
		elapsedSeconds: 12,
		outcome: {
			outcome: met ? "MET" : "NOT_MET",
			summary: met ? "The author describes the test." : "The instructions leave out the browser.",
			explanation: met
				? "The description includes steps to reproduce the issue."
				: "The steps depend on the browser.",
			problems: [],
			citations: [
				{
					source: "Pull request",
					path: "description.md",
					startLine: 4,
					endLine: 5,
					quote: "Open the settings and press Tab.",
				},
			],
		},
	};
}
export const report: Comparison = {
	saved: savedCase,
	tests: [finished(2, true), finished(3, false)],
};
