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
		await expect(canvas.getByText("Review threads: 1 of 12")).toBeVisible();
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
			reason: "NOT_ENOUGH_EVIDENCE",
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Could not determine")).toBeVisible();
		await expect(canvas.getByText("There was not enough evidence to answer.")).toBeVisible();
	},
});

export const EvaluationsDisagree = meta.story({
	args: { result: { status: "INCONCLUSIVE", reason: "EVALUATORS_DISAGREE" } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("The evaluations gave different answers, so there is no answer."),
		).toBeVisible();
	},
});

export const NotSureEnough = meta.story({
	args: { result: { status: "INCONCLUSIVE", reason: "BELOW_THRESHOLD" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("The answer was not sure enough to stand.")).toBeVisible();
	},
});

export const ModelDeclined = meta.story({
	args: { result: { status: "INCONCLUSIVE", reason: "REFUSED" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("The model declined to answer.")).toBeVisible();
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
