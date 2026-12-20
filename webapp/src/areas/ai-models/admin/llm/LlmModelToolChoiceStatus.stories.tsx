import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { LlmModelToolChoiceStatus } from "./LlmModelToolChoiceStatus";
import { TOOL_CHOICE_DEFS } from "./tool-choice-defs";

/**
 * The tool choice of a model row in the instance and the workspace model tables. Only a model that
 * reviews cannot require to call its tool draws a badge.
 */
const meta = preview.meta({
	component: LlmModelToolChoiceStatus,
	parameters: { layout: "centered" },
	tags: ["autodocs"],
	args: { apiProtocol: "openai-completions" },
});

/** No test has finished: the server sends no value. */
export const NotTested = meta.story({
	play: async ({ canvas }) => {
		const badge = canvas.getByText(TOOL_CHOICE_DEFS.NOT_TESTED.label).closest("[data-slot=badge]");
		await expect(badge?.querySelector("svg")).not.toBeNull();
	},
});

export const ModelDecides = meta.story({
	args: { forcedToolChoice: false },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(TOOL_CHOICE_DEFS.MODEL_DECIDES.label)).toBeVisible();
	},
});

/** The normal case draws nothing. */
export const ReviewsRequireTheTool = meta.story({
	args: { forcedToolChoice: true },
	play: async ({ canvasElement }) => {
		await expect(canvasElement.textContent).toBe("");
	},
});

/** Reviews on the Messages API always let the model decide, so the test does not apply. */
export const MessagesApi = meta.story({
	args: { apiProtocol: "anthropic-messages" },
	play: async ({ canvasElement }) => {
		await expect(canvasElement.textContent).toBe("");
	},
});
