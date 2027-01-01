import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { AnswerOptions } from "./CheckAnswer";
import { CATEGORY, DECISION, RUBRIC } from "./fixtures";

const meta = preview.meta({
	component: AnswerOptions,
	parameters: { layout: "padded" },
	args: { options: RUBRIC.options, ordered: true, chosen: "partly-clear" },
});

export const RubricLevels = meta.story({
	play: async ({ canvas }) => {
		const levels = canvas.getAllByRole("listitem");
		await expect(levels).toHaveLength(3);
		await expect(levels[1]).toHaveTextContent("The answer for this work: Partly clear");
		await expect(levels[0]).not.toHaveTextContent("The answer for this work");
	},
});

export const Decision = meta.story({
	args: { options: DECISION.options, ordered: false, chosen: "met" },
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("listitem")[0]).toHaveTextContent(
			"The answer for this work: Met",
		);
	},
});

export const CategoriesWithoutAnAnswer = meta.story({
	args: { options: CATEGORY.options, ordered: false, chosen: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("list")).not.toHaveTextContent("The answer for this work");
	},
});
