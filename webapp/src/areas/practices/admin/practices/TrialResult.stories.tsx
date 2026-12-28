import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { TrialResult } from "./TrialResult";

const meta = preview.meta({ component: TrialResult, parameters: { layout: "padded" } });
export const NoTest = meta.story({});
export const Loading = meta.story({ args: { result: { status: "loading" } } });
export const ErrorReading = meta.story({
	args: { result: { status: "error", pending: false, error: { status: 503 }, onRetry: fn() } },
});
export const Running = meta.story({
	args: { result: { status: "ready", trial: { outcomeRemoved: false, status: "RUNNING" } } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Running")).toBeVisible();
		await expect(canvas.queryByText(/Trial complete/u)).toBeNull();
	},
});
export const Cancelled = meta.story({
	args: { result: { status: "ready", trial: { outcomeRemoved: false, status: "CANCELLED" } } },
});
export const Failed = meta.story({
	args: { result: { status: "ready", trial: { outcomeRemoved: false, status: "FAILED" } } },
});
export const Removed = meta.story({
	args: { result: { status: "ready", trial: { outcomeRemoved: true, status: "COMPLETE" } } },
});
