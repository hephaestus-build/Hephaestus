import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { WorkspaceWorkflowTest } from "./WorkspaceWorkflowTest";

const meta = preview.meta({
	component: WorkspaceWorkflowTest,
	tags: ["autodocs"],
	args: { onStart: fn(), pending: false },
});
const trial = {
	itemId: "52",
	itemVersion: "d543a2f",
	status: "COMPLETE",
	practiceVersionNumber: 4,
	outcomeRemoved: false,
};
export const Empty = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		const start = canvas.getByRole("button", { name: "Start test" });
		await expect(start).toBeDisabled();
		const itemUrl = "https://github.com/example/project/pull/42";
		await userEvent.type(canvas.getByRole("textbox", { name: "Work URL" }), itemUrl);
		await userEvent.click(start);
		await expect(args.onStart).toHaveBeenCalledWith(itemUrl);
	},
});
export const Starting = meta.story({ args: { pending: true } });
export const Loading = meta.story({ args: { result: { status: "loading" } } });
export const ErrorReading = meta.story({
	args: { result: { status: "error", error: { status: 503 }, onRetry: fn(), pending: false } },
});
export const Refused = meta.story({ args: { refusal: "You cannot read this work." } });
export const Running = meta.story({
	args: { result: { status: "ready", trial: { ...trial, status: "RUNNING" } } },
});
export const Removed = meta.story({
	args: { result: { status: "ready", trial: { ...trial, outcomeRemoved: true } } },
});
export const Withheld = meta.story({
	args: { result: { status: "ready", trial: { ...trial, withheldReason: "RESULT_WITHHELD" } } },
});
export const WorkflowFailed = meta.story({
	args: {
		result: {
			status: "ready",
			trial: {
				...trial,
				status: "FAILED",
				stopReason: "EXECUTION_FAILED",
				withheldReason: "WORKFLOW_FAILED",
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(/^The workflow used to check this practice has a fault\./u),
		).toBeVisible();
	},
});
export const Stopped = meta.story({
	args: {
		result: { status: "ready", trial: { ...trial, status: "FAILED", stopReason: "TIMED_OUT" } },
	},
});
export const Finished = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("button", { name: "Start test" })).toBeNull();
		await expect(canvas.getByText("The change has a reason.")).toBeVisible();
	},
	args: {
		result: {
			status: "ready",
			trial: {
				...trial,
				outcome: {
					outcome: "MET",
					summary: "The change has a reason.",
					explanation: "The first sentence explains why the change was needed.",
					citations: [],
					problems: [],
				},
			},
		},
	},
});

export const SelectedReview = meta.story({
	args: { work: { itemId: "52", label: "Review of the keyboard shortcuts" } },
	play: async ({ canvas, userEvent, args }) => {
		await expect(canvas.queryByRole("textbox")).not.toBeInTheDocument();
		await userEvent.click(canvas.getByRole("button", { name: "Start test" }));
		await expect(args.onStart).toHaveBeenCalledWith({ itemId: "52" });
	},
});
