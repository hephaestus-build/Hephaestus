import { expect, fn, userEvent } from "storybook/test";
import preview from "#.storybook/preview";

import { InstanceNewWorkspaceBudgetCard } from "./InstanceNewWorkspaceBudgetCard";

const meta = preview.meta({
	component: InstanceNewWorkspaceBudgetCard,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		state: {
			status: "ready",
			budget: { choice: "NOT_CHOSEN" },
			clearing: false,
			onChoose: fn(),
			onClear: fn(),
		},
	},
	decorators: [
		(Story) => (
			<div className="max-w-xl">
				<Story />
			</div>
		),
	],
});

/** No default: there is nothing to clear, and the action sets one. */
export const NotSet = meta.story({
	play: async ({ canvas, args }) => {
		await expect(canvas.getByText("Not set")).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Clear default" })).not.toBeInTheDocument();
		await userEvent.click(canvas.getByRole("button", { name: "Set default" }));
		if (args.state.status === "ready") {
			await expect(args.state.onChoose).toHaveBeenCalledOnce();
		}
	},
});

export const Amount = meta.story({
	args: {
		state: {
			status: "ready",
			budget: { choice: "LIMIT", monthlyBudgetUsd: 40 },
			clearing: false,
			onChoose: fn(),
			onClear: fn(),
		},
	},
	play: async ({ canvas, args }) => {
		await expect(canvas.getByText("$40 each month")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Change default" })).toBeEnabled();
		await userEvent.click(canvas.getByRole("button", { name: "Clear default" }));
		if (args.state.status === "ready") {
			await expect(args.state.onClear).toHaveBeenCalledOnce();
		}
	},
});

export const NoLimit = meta.story({
	args: {
		state: {
			status: "ready",
			budget: { choice: "NO_LIMIT" },
			clearing: false,
			onChoose: fn(),
			onClear: fn(),
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No limit")).toBeVisible();
		await expect(
			canvas.getByText("A new workspace starts with no limit on shared models."),
		).toBeVisible();
	},
});

/** While the default clears, it cannot be changed at the same time. */
export const Clearing = meta.story({
	args: {
		state: {
			status: "ready",
			budget: { choice: "LIMIT", monthlyBudgetUsd: 12.5 },
			clearing: true,
			onChoose: fn(),
			onClear: fn(),
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("$12.50 each month")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Change default" })).toBeDisabled();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Budget for new workspaces" })).toBeVisible();
		await expect(canvas.queryByRole("button")).not.toBeInTheDocument();
	},
});

export const LoadError = meta.story({
	args: {
		state: {
			status: "error",
			error: new Error("Network error"),
			pending: false,
			onRetry: fn(),
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("We could not load the budget for new workspaces"),
		).toBeVisible();
	},
});

export const Dark = meta.story({
	args: Amount.input.args,
	globals: { theme: "dark" },
});
