import { expect, fn, screen } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow } from "@/stories/reflow";

import { MentoringRuns } from "./MentoringRuns";

import { rows, usage, noUsage } from "./mentoring-fixtures";

const ready = {
	status: "ready" as const,
	rows,
	total: rows.length,
	hasMore: false,
	isLoadingMore: false,
	onLoadMore: fn(),
};

const meta = preview.meta({
	component: MentoringRuns,
	parameters: { layout: "padded" },
	args: { usage, workspaceSlug: "orbit", filters: { range: "30d" }, state: ready, onChange: fn() },
});
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Conversations 6" })).toBeVisible();
		await expect(canvas.getAllByText("Mina Park")).toHaveLength(3);
		await expect(canvas.getByRole("table", { name: "Mentoring runs" })).toHaveTextContent(
			"Timed out",
		);
		await expect(canvas.getAllByText("55 s")).toHaveLength(4);
		await expectNoPageOverflow();
	},
});
export const Empty = meta.story({
	args: { usage: noUsage, state: { ...ready, rows: [], total: 0 } },
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "State" }));
		await userEvent.click(await screen.findByRole("option", { name: "Running" }));
		await expect(args.onChange).toHaveBeenCalledWith({ range: "30d", status: "RUNNING" });
	},
});
export const Narrow = meta.story({ ...Default.input, globals: { viewport: { value: "reflow" } } });
export const Failed = meta.story({
	args: { state: { status: "error", error: { status: 500 }, pending: false, onRetry: fn() } },
});
export const Loading = meta.story({ args: { state: { status: "loading" } } });
