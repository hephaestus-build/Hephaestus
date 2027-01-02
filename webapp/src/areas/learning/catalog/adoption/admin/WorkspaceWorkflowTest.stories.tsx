import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { WorkOptionsContext } from "@/domain/items/work-options";
import { kinds } from "@/stories/integrations/examples";
import { WorkspaceWorkflowTest } from "./WorkspaceWorkflowTest";

const meta = preview.meta({
	component: WorkspaceWorkflowTest,
	tags: ["autodocs"],
	args: { itemKind: "pull_request", onStart: fn(), pending: false },
});
const trial = { status: "COMPLETE", practiceVersionNumber: 4, outcomeRemoved: false };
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
export const MergeRequest = meta.story({
	decorators: [
		(Story) => (
			<WorkOptionsContext value={kinds.filter((option) => option.provider === "GITLAB")}>
				<Story />
			</WorkOptionsContext>
		),
	],
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Merge request")).toBeVisible();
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
	args: { result: { status: "ready", trial: { ...trial, withheldReason: "CHECK_WITHHELD" } } },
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
		await expect(canvas.getByText(/^The practice’s workflow has a fault\./u)).toBeVisible();
	},
});
export const Stopped = meta.story({
	args: {
		result: { status: "ready", trial: { ...trial, status: "FAILED", stopReason: "TIMED_OUT" } },
	},
});
export const Finished = meta.story({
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
