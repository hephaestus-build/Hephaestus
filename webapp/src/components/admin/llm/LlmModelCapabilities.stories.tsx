import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { LlmModelCapabilities } from "./LlmModelCapabilities";

const meta = preview.meta({
	component: LlmModelCapabilities,
	args: { test: { status: "idle" }, onProbe: fn() },
	parameters: { layout: "padded" },
});

export const Default = meta.story();
export const Unknown = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent("Not tested.");
		await expect(canvas.getByRole("button", { name: "Test tool choice" })).toBeEnabled();
	},
});
export const Supported = meta.story({
	args: { supported: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent(
			"Supported. Reviews can require the model to submit its result through a tool.",
		);
	},
});
export const Unsupported = meta.story({
	args: { supported: false },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent(
			"Not supported. Reviews let the model decide when to call tools.",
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
export const SupportedAfterInconclusiveTest = meta.story({
	args: {
		supported: true,
		test: { status: "failed", message: "The test was inconclusive. The previous result is kept." },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent("Supported.");
		await expect(
			canvas.getByText("The test was inconclusive. The previous result is kept."),
		).toBeVisible();
	},
});
export const MobileReflow = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	args: { supported: true },
});
