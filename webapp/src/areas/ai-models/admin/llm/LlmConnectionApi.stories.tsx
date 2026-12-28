import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow } from "@/stories/reflow";

import { LlmConnectionApi } from "./LlmConnectionApi";

const meta = preview.meta({
	component: LlmConnectionApi,
	parameters: { layout: "padded" },
	args: {
		connection: { apiProtocol: "openai-responses" },
	},
	render: (args) => (
		<p className="text-sm text-muted-foreground">
			<LlmConnectionApi {...args} />
		</p>
	),
});

export const ChatApi = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Responses API")).toBeVisible();
	},
});

export const LongNameReflow = meta.story({
	args: {
		connection: {
			apiProtocol: "anthropic-messages",
		},
	},
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Messages API (Anthropic)")).toBeVisible();
		await expectNoPageOverflow();
	},
});
