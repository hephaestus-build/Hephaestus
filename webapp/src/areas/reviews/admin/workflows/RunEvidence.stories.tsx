import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { RunEvidence } from "./RunEvidence";

const meta = preview.meta({
	component: RunEvidence,
	args: {
		name: "Test the failure path",
		coverage: [
			{
				read: [
					{ source: "ExerciseServiceReEvaluationTest.java", from: 35, to: 46, revision: "c6af322" },
				],
				receipts: [
					{
						id: "search",
						query: { op: "search", pattern: "ReEvaluated", scope: "tests" },
						status: "complete",
						matches: 2,
					},
				],
			},
		],
	},
});
export const Search = meta.story({
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText(/Search for “ReEvaluated”/u)).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Reads and searches" }));
		await expect(canvas.getByRole("button", { name: "Reads and searches" })).toHaveAttribute(
			"aria-expanded",
			"false",
		);
	},
});
export const Removed = meta.story({ args: { coverage: undefined } });
export const WithoutReads = meta.story({
	args: { coverage: [], reason: "The time limit was reached." },
});
export const Answer = meta.story({
	args: {
		result: {
			summary: "The test covers a failure during re-evaluation.",
			problems: [],
			evidenceHidden: false,
			evidence: {
				inapplicability: null,
				search: null,
				openQuestions: [],
				citations: [
					{
						sourceKind: "scm.pull-request.diff",
						sourcePath: "diff",
						piece: null,
						path: "ExerciseServiceReEvaluationTest.java",
						quote: "void theRemainingResultsAreReEvaluatedWhenOneFails() {",
						side: "NEW",
						commit: null,
						verification: null,
						startLine: null,
						endLine: null,
					},
				],
			},
		},
	},
});
