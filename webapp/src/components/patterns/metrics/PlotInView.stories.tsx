import { expect, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { lazyComponent } from "@/lib/lazy-component";
import { nextFrame, pending } from "@/test/async";

import { PlotInView } from "./PlotInView";
import { countPlot } from "./plots";

/** A chart whose code never arrives, so its place stays empty. */
const neverLoads = lazyComponent<object>(async () => pending<() => null>());

/** A chart whose code is gone, as after a deploy removed the chunk an open tab asks for. */
const gone = lazyComponent<object>(async () => {
	throw new TypeError("Failed to fetch dynamically imported module: /assets/bar-chart.js");
});

const reviews = {
	rows: [3, 5, 0, 9, 6].map((count, index) => ({ start: Date.UTC(2025, 5, index + 1), count })),
	name: "Reviews",
	fill: "var(--color-chart-1)",
	withheldLabel: "Count withheld",
	bucketLabel: () => "Day",
};

const meta = preview.meta({
	component: PlotInView,
	parameters: { layout: "padded" },
	args: { plot: neverLoads, plotProps: {}, className: "h-16" },
	decorators: [
		(Story) => (
			<div className="max-w-72">
				<Story />
				<p className="text-sm">9 reviews at most in a day</p>
			</div>
		),
	],
});

/** The line under a chart, which must not move when the chart draws. */
const below = (canvas: { getByText: (text: string) => HTMLElement }) =>
	canvas.getByText("9 reviews at most in a day").offsetTop;

/** The chart fills the place that it had before its code arrived. */
export const Default = meta.story({
	render: () => <PlotInView plot={countPlot} plotProps={reviews} className="h-16" />,
	play: async ({ canvas, canvasElement }) => {
		const top = below(canvas);
		await waitFor(async () =>
			expect(canvasElement.querySelector("svg.recharts-surface")).toBeVisible(),
		);
		await expect(canvasElement.querySelector("[data-slot=chart]")?.clientHeight).toBe(64);
		await expect(below(canvas)).toBe(top);
	},
});

/** The place stays empty for a second, then shows a placeholder of the same height. */
export const Loading = meta.story({
	play: async ({ canvas, canvasElement }) => {
		const top = below(canvas);
		await expect(canvasElement.querySelector("[data-slot=skeleton]")).toBeNull();
		await waitFor(
			async () =>
				expect(canvasElement.querySelector("[data-slot=skeleton]")?.clientHeight).toBe(64),
			{ timeout: 3000 },
		);
		await expect(below(canvas)).toBe(top);
	},
});

/** The code cannot load: the place says so, and the words beside the chart stay. */
export const Unavailable = meta.story({
	args: { plot: gone },
	play: async ({ canvas }) => {
		const top = below(canvas);
		await expect(await canvas.findByText("We could not load the chart")).toBeVisible();
		await expect(below(canvas)).toBe(top);
	},
});

/** Below the fold nothing loads. The chart draws when the reader scrolls to it. */
export const OutOfView = meta.story({
	render: () => (
		<div className="pt-500">
			<PlotInView plot={countPlot} plotProps={reviews} className="h-16" />
		</div>
	),
	play: async ({ canvas, canvasElement }) => {
		const top = below(canvas);
		// Two frames, so that the observer has reported the place as out of view.
		await nextFrame();
		await nextFrame();
		await expect(canvasElement.querySelector("[data-slot=chart]")).toBeNull();
		canvas.getByText("9 reviews at most in a day").scrollIntoView();
		await waitFor(async () =>
			expect(canvasElement.querySelector("svg.recharts-surface")).toBeVisible(),
		);
		await expect(below(canvas)).toBe(top);
	},
});
