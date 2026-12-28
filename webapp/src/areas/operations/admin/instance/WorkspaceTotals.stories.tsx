import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { WorkspaceTotals } from "./WorkspaceTotals";

const meta = preview.meta({
	component: WorkspaceTotals,
	parameters: { layout: "padded" },
	args: {
		state: {
			status: "ready",
			workspaceCount: 2,
			activeWorkspaces: 1,
			visibleMemberships: 19,
			membershipsWithheld: false,
		},
	},
});
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link")).toHaveAttribute("href", "/admin/workspaces");
		await expect(canvas.getByText("1 active")).toBeVisible();
		await expect(canvas.getByText("19")).toBeVisible();
	},
});
export const WithheldCounts = meta.story({
	args: {
		state: {
			status: "ready",
			workspaceCount: 2,
			activeWorkspaces: 2,
			visibleMemberships: 12,
			membershipsWithheld: true,
		},
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("At least 12")).toBeVisible();
	},
});
/** A visible zero and a withheld count do not add up to a known total. */
export const NoVisibleMembers = meta.story({
	args: {
		state: {
			status: "ready",
			workspaceCount: 2,
			activeWorkspaces: 1,
			visibleMemberships: 0,
			membershipsWithheld: true,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Withheld")).toBeVisible();
	},
});
export const Empty = meta.story({
	args: {
		state: {
			status: "ready",
			workspaceCount: 0,
			activeWorkspaces: 0,
			visibleMemberships: 0,
			membershipsWithheld: false,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getAllByText("0")).toHaveLength(2);
	},
});
export const Loading = meta.story({ args: { state: { status: "loading" } } });
const retry = fn();
export const Unavailable = meta.story({
	args: { state: { status: "error", error: { status: 503 }, pending: false, onRetry: retry } },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.queryByText("0")).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: /retry/iu }));
		await expect(retry).toHaveBeenCalledOnce();
	},
});
