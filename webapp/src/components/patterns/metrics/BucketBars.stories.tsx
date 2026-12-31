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

/** The last tick names the last day counted, not the next midnight. */
export const DailyCounts = meta.story({
	play: async ({ canvas, canvasElement }) => {
		await expect(canvas.getByText("7 Jun")).toBeVisible();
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

/** In a row of tiles the note stands over the chart, so the chart ends where its neighbours end. */
export const WithheldCountNoteOver = meta.story({
	args: { rows: days([3, 5, 0, 9, null, 8, 2]), gapsNote: "over" },
	play: async ({ canvas, canvasElement }) => {
		const [chart] = await drawnCharts(canvasElement);
		const note = canvas.getByText("Gaps: Count withheld");
		await expect(note.getBoundingClientRect().bottom).toBeLessThanOrEqual(
			chart?.getBoundingClientRect().top ?? 0,
		);
	},
});
