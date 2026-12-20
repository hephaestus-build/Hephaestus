import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { LlmModelCapabilities } from "./LlmModelCapabilities";

const meta = preview.meta({
	component: LlmModelCapabilities,
	args: { test: { status: "idle" }, onProbe: fn() },
	parameters: { layout: "padded" },
});

export const Default = meta.story();
/** No test has finished, after a save, at start or from the button. */
export const Unknown = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent(
			"Not tested. No test has finished, so reviews let the model decide when to call the tool.",
		);
		await expect(canvas.getByRole("button", { name: "Test tool choice" })).toBeEnabled();
	},
});
export const Supported = meta.story({
	args: { supported: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent(
			"Reviews require the tool. A test showed that the model makes a required tool call",
		);
	},
});
export const Unsupported = meta.story({
	args: { supported: false },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent(
			"The model decides. The model rejects a required tool",
		);
	},
});
export const Testing = meta.story({
	args: { test: { status: "testing" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent("Testing tool choice…");
		await expect(canvas.getByRole("button", { name: "Testing…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});
export const TestFailed = meta.story({
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("The provider did not answer. The previous result is kept."),
		).toBeVisible();
	},
	args: {
		test: {
			status: "failed",
			message: "The provider did not answer. The previous result is kept.",
		},
	},
});
/** A test that does not finish names its class and keeps the saved result. */
export const SupportedAfterUnfinishedTest = meta.story({
	args: {
		supported: true,
		test: {
			status: "failed",
			message: "The provider did not accept the key. The previous result is kept.",
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent("Reviews require the tool.");
		await expect(canvas.getByRole("alert")).toHaveTextContent(
			"The provider did not accept the key. The previous result is kept.",
		);
	},
});
export const MobileReflow = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	args: { supported: true },
});
