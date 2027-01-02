import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { PracticeTestResult } from "./PracticeTestResult";

const meta = preview.meta({
	component: PracticeTestResult,
	args: {
		outcome: {
			outcome: "MET",
			summary: "The change names the settings.",
			explanation: "The guide lists each new setting.",
			problems: [],
			citations: [],
		},
	},
});
export const NoProblems = meta.story({});
export const DetailsWithheld = meta.story({
	args: {
		outcome: {
			outcome: "NOT_MET",
			summary: "",
			explanation: "",
			problems: [],
			citations: [],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Not met")).toBeVisible();
		await expect(canvas.getByText("Details are not available right now.")).toBeVisible();
	},
});
export const SourceRemoved = meta.story({
	args: {
		outcome: {
			outcome: "NOT_MET",
			summary: "",
			detailWithheldReason: "SOURCE_REMOVED",
			explanation: "",
			problems: [],
			citations: [],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Not met")).toBeVisible();
		await expect(
			canvas.getByText("The work was removed, so the details are hidden."),
		).toBeVisible();
	},
});
export const AccessRequired = meta.story({
	args: {
		outcome: {
			outcome: "NOT_MET",
			summary: "",
			detailWithheldReason: "ACCESS_REQUIRED",
			explanation: "",
			problems: [],
			citations: [],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Not met")).toBeVisible();
		await expect(canvas.getByText("You need access to the work to see the details.")).toBeVisible();
	},
});
export const OneProblem = meta.story({
	args: {
		outcome: {
			outcome: "NOT_MET",
			summary: "The guide misses a setting.",
			explanation: "The timeout has no entry.",
			problems: [
				{
					summary: "The timeout is missing.",
					explanation: "Operators need to know the unit.",
					nextStep: "Add the timeout in seconds.",
					severity: "MINOR",
					citations: [
						{
							source: "Guide",
							path: "settings.md",
							startLine: 11,
							endLine: 11,
							quote: "Set the timeout.",
						},
					],
				},
			],
			citations: [],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Not met · 1 problem")).toBeVisible();
		await expect(canvas.getByRole("figure", { name: "settings.md:11" })).toHaveTextContent(
			"Set the timeout.",
		);
		await expect(canvas.getByText("Add the timeout in seconds.")).toBeVisible();
	},
});
