import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow } from "@/stories/reflow";

import { LlmConnectionApi } from "./LlmConnectionApi";

const meta = preview.meta({
	component: LlmConnectionApi,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		connection: { apiProtocol: "openai-responses", purposes: ["PRACTICE_REVIEW", "CONVERSATION"] },
	},
	render: (args) => (
		<p className="text-sm text-muted-foreground">
			<LlmConnectionApi {...args} />
		</p>
	),
});

export const ChatApi = meta.story({
	play: async ({ canvas, canvasElement }) => {
		await expect(canvas.getByText("Responses API")).toBeVisible();
		await expect(canvas.getByText(", for Practice reviews and Ask Hephaestus")).toHaveClass(
			"sr-only",
		);
		await expect(canvasElement.querySelectorAll("[aria-hidden] svg")).toHaveLength(2);
	},
});

export const LongNameReflow = meta.story({
	args: {
		connection: {
			apiProtocol: "anthropic-messages",
			purposes: ["PRACTICE_REVIEW", "CONVERSATION"],
		},
	},
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Messages API (Anthropic)")).toBeVisible();
		await expectNoPageOverflow();
	},
});
