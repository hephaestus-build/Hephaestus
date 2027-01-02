import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { TrialResult } from "./TrialResult";

const outcome = {
	outcome: "NOT_MET",
	summary: "Private test answer",
	explanation: "The guide omits the timeout.",
	citations: [],
	problems: [
		{
			summary: "Missing timeout",
			explanation: "The timeout has no unit.",
			severity: "MINOR",
			citations: [],
		},
	],
} as const;

const meta = preview.meta({
	component: TrialResult,
	parameters: { layout: "padded" },
	args: {
		practiceName: "Name the unit of a number",
		trial: { outcomeRemoved: false, outcome: { ...outcome, citations: [], problems: [] } },
	},
});

export const Result = meta.story({
	args: {
		trial: {
			outcomeRemoved: false,
			outcome: {
				...outcome,
				citations: [],
				problems: outcome.problems.map((problem) => ({ ...problem, citations: [] })),
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Name the unit of a number")).toBeVisible();
		await expect(canvas.getByText("Not met · 1 problem")).toBeVisible();
		await expect(canvas.getByText("Private test answer")).toBeVisible();
	},
});

/** The answer was removed. The page shows nothing in its place. */
export const Removed = meta.story({
	args: { trial: { outcomeRemoved: true } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("Name the unit of a number")).toBeNull();
	},
});

/** The check is withheld, so its answer stays away even when the read holds one. */
export const Withheld = meta.story({
	args: {
		trial: {
			outcomeRemoved: false,
			withheldReason: "CHECK_WITHHELD",
			outcome: { ...outcome, citations: [], problems: [] },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("Private test answer")).toBeNull();
	},
});
