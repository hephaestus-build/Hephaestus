import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";
import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";
import { STORY_MONTH } from "./fixtures";
import { resources } from "./resource-fixtures";
import { UsageExplorer } from "./UsageExplorer";

const meta = preview.meta({
	component: UsageExplorer,
	decorators: [withStandardPage],
	args: { month: STORY_MONTH, ...resources },
});
export const ByPurpose = meta.story({
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("row", { name: /^Calibration/u })).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Show 28 reviews for Reviews" }));
		await expect(canvas.getAllByRole("link")[0]).toHaveAttribute(
			"href",
			expect.stringContaining("reviewId="),
		);
		await expect(canvas.getAllByRole("link")).toHaveLength(5);
		await userEvent.click(canvas.getByRole("button", { name: "Show more reviews" }));
		await expect(canvas.getAllByRole("link")).toHaveLength(10);
		await userEvent.click(canvas.getByRole("button", { name: "Clear filter" }));
		await expect(canvas.getAllByRole("link")).toHaveLength(5);
		await expect(canvas.getByText("Most expensive reviews")).toBeVisible();
	},
});
export const ReasoningByModel = meta.story({
	play: async ({ canvas, userEvent, canvasElement }) => {
		const page = within(canvasElement.ownerDocument.body);
		await userEvent.click(canvas.getByRole("combobox", { name: "Measure" }));
		await userEvent.click(await page.findByRole("option", { name: "Reasoning within output" }));
		await userEvent.click(canvas.getByRole("combobox", { name: "Group by" }));
		await userEvent.click(await page.findByRole("option", { name: "By model" }));
		await expect(
			canvas.getByRole("table", { name: "Reasoning within output by model" }),
		).toBeVisible();
	},
});
export const Empty = meta.story({
	args: {
		state: {
			status: "ready",
			usage: { ...resources.state.usage, models: [], totals: [] },
			days: [],
		},
	},
});
export const Loading = meta.story({ args: { state: { status: "loading" } } });
export const Unavailable = meta.story({
	args: { state: { status: "error", error: { status: 503 }, onRetry: fn(), pending: false } },
});
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		const table = canvas.getByRole("table");
		await expect(table.scrollWidth).toBeLessThanOrEqual(table.clientWidth);
		await expectNoPageOverflow();
	},
});
