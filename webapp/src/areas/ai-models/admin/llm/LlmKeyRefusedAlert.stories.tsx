import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { daysBefore } from "@/stories/story-clock";

import { LlmKeyRefusedAlert } from "./LlmKeyRefusedAlert";

/** The AI models pages of the instance and of a workspace show it for each connection that needs it. */
const meta = preview.meta({
	component: LlmKeyRefusedAlert,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		connection: {
			displayName: "OpenAI production",
			hasApiKey: true,
			keyRefusedAt: daysBefore(3),
		},
	},
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("The provider refuses the API key of “OpenAI production”"),
		).toBeVisible();
		await expect(canvas.getByText(/enter a new API key/u)).toHaveTextContent(
			"First refused 3 days ago",
		);
	},
});

/** The connection has no key, and the provider does not answer without one. */
export const NoKeyStored = meta.story({
	args: {
		connection: {
			displayName: "On-prem vLLM",
			hasApiKey: false,
			keyRefusedAt: daysBefore(1),
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("The provider of “On-prem vLLM” asks for an API key"),
		).toBeVisible();
		await expect(canvas.getByText(/enter an API key/u)).toBeVisible();
	},
});

export const LongName = meta.story({
	args: {
		connection: {
			displayName: "Faculty of Computer Science shared gateway for the winter semester",
			hasApiKey: true,
			keyRefusedAt: daysBefore(3),
		},
	},
	globals: { viewport: { value: "reflow" } },
});

/** The provider accepts the key. */
export const KeyAccepted = meta.story({
	args: { connection: { displayName: "OpenAI production", hasApiKey: true } },
	play: async ({ canvasElement }) => {
		await expect(canvasElement.textContent).toBe("");
	},
});
