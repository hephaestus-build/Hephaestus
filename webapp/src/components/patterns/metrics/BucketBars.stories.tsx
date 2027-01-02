import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { drawnCharts } from "@/stories/charts";
import { expectNoPageOverflow } from "@/stories/reflow";

import { BucketBars } from "./BucketBars";

const days = (counts: (number | null)[]) =>
	counts.map((count, index) => ({ start: Date.UTC(2025, 5, index + 1), count }));

const meta = preview.meta({
	component: BucketBars,
	parameters: { layout: "padded" },
	decorators: [
		(Story) => (
			<div className="max-w-72">
				<Story />
			</div>
		),
	],
	args: {
		bucket: "DAY",
		rows: days([3, 5, 0, 9, 6, 8, 2]),
		span: { from: new Date(Date.UTC(2025, 5, 1)), to: new Date(Date.UTC(2025, 5, 8)) },
		name: "Reviews",
		fill: "var(--color-chart-1)",
	},
});

/** The last tick names the last day counted, not the next midnight. The axis has the two days and no other word. */
export const DailyCounts = meta.story({
	play: async ({ canvas, canvasElement }) => {
		await expect(canvas.getByText("7 Jun")).toBeVisible();
		await expect(canvas.queryByText(/UTC/u)).toBeNull();
		await drawnCharts(canvasElement);
		await expect(canvas.getByText("9")).toBeVisible();
		await expectNoPageOverflow();
	},
});

/** Compare the empty track on day three with the gap on day five. */
export const WithheldCount = meta.story({
	args: { rows: days([3, 5, 0, 9, null, 8, 2]) },
	play: async ({ canvas, canvasElement }) => {
		await expect(canvas.getByText("Gaps: Count withheld")).toBeVisible();
		await drawnCharts(canvasElement);
	},
});
