import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { CheckAnswer } from "./CheckAnswer";
import { answered, CATEGORY, DECISION, MEASURED, MEASUREMENT, RUBRIC } from "./fixtures";

const meta = preview.meta({
	component: CheckAnswer,
	parameters: { layout: "padded" },
	args: { result: answered("decision", DECISION.options[0]) },
});

export const DecisionMet = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Met")).toBeVisible();
	},
});

export const DecisionNotMet = meta.story({
	args: { result: answered("decision", DECISION.options[1]) },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Not met")).toBeVisible();
	},
});

export const RubricLevel = meta.story({
	args: { result: answered("rubric", RUBRIC.options[1]) },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Partly clear")).toBeVisible();
	},
});

export const Category = meta.story({
	args: { result: answered("category", CATEGORY.options[1]) },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Manual check")).toBeVisible();
	},
});

export const Measurement = meta.story({
	args: { result: MEASURED, method: MEASUREMENT.method },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("1 of 12 review threads")).toBeVisible();
		await expect(canvas.getByText(MEASUREMENT.method)).toBeVisible();
	},
});

export const DoesNotApply = meta.story({
	args: { result: { status: "NOT_APPLICABLE" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Does not apply")).toBeVisible();
	},
});

export const CouldNotDetermine = meta.story({
	args: {
		result: {
			status: "INCONCLUSIVE",
			missing: "The review threads of this pull request could not be read.",
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Could not determine")).toBeVisible();
		await expect(
			canvas.getByText("The review threads of this pull request could not be read."),
		).toBeVisible();
	},
});

export const LongCategory = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: {
		result: answered("category", {
			key: "long",
			label:
				"Tested by hand on the staging deployment with a copy of the production data, and with one automated test for the cache key",
		}),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/Tested by hand on the staging deployment/u)).toBeVisible();
	},
});
