import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { expectNoPageOverflow } from "@/stories/reflow";

import { LlmModelCapabilities } from "./LlmModelCapabilities";

const meta = preview.meta({
	component: LlmModelCapabilities,
	args: { test: { status: "idle" }, onProbe: fn() },
	parameters: { layout: "padded" },
});

/** Test the model before deciding whether reviews can require a tool call. */
export const Default = meta.story({
	name: "Not tested",
	play: async ({ canvas, args, userEvent }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent(
			"Not tested. Until a test finishes, the model decides when to call the tool.",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Test tool choice" }));
		await expect(args.onProbe).toHaveBeenCalledOnce();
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
		await expect(canvas.getByRole("alert")).toHaveTextContent("The provider didn’t respond.");
		await expect(canvas.getByRole("button", { name: "Test tool choice" })).toBeEnabled();
	},
	args: {
		test: {
			status: "failed",
			message: "The provider didn’t respond. The previous test result is still available.",
		},
	},
});
/** A test that does not finish names its class and keeps the saved result. */
export const SupportedAfterUnfinishedTest = meta.story({
	args: {
		supported: true,
		test: {
			status: "failed",
			message: "The provider didn’t accept the key. The previous test result is still available.",
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent("Reviews require the tool.");
		await expect(canvas.getByRole("alert")).toHaveTextContent(
			"The provider didn’t accept the key. The previous test result is still available.",
		);
	},
});
export const MobileReflow = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: expectNoPageOverflow,
	args: { supported: true },
});
