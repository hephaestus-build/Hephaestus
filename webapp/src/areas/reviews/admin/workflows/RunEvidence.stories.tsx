import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { RunEvidence } from "./RunEvidence";

const meta = preview.meta({
	component: RunEvidence,
	args: {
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
export const WithoutReads = meta.story({ args: { coverage: [] } });
