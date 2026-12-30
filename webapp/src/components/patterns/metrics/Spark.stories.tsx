import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { sequence } from "@/stories/sequence";

import { Spark } from "./Spark";

const TWELVE_WEEKS = [4, 7, 3, 9, 14, 6, 0, 2, 8, 11, 5, 3];

/** A year of weeks in the shape of a term: two busy stretches, a quiet summer, single empty weeks. */
function yearOfWeeks(): number[] {
	const next = sequence(52);
	return Array.from({ length: 52 }, (_, week) => {
		const term = week > 26 && week < 34 ? 0.1 : 1;
		return Math.round(next() * next() * 60 * term);
	});
}

const marks = (canvasElement: HTMLElement) => [...canvasElement.querySelectorAll("rect")];

/**
 * A series in the height of a line of text. Each story is one shape of data that a row of a table
 * can hold, at the size the row draws it.
 */
const meta = preview.meta({
	component: Spark,
	parameters: { layout: "centered" },
	args: {
		values: TWELVE_WEEKS,
		label: "12 weeks, busiest 14, this week 3",
	},
});

/** Bars from zero. A week with nothing keeps a mark on the baseline, so it is not read as missing. */
export const Default = meta.story({
	play: async ({ canvas, canvasElement }) => {
		await expect(
			canvas.getByRole("img", { name: "12 weeks, busiest 14, this week 3" }),
		).toBeVisible();
		const heights = marks(canvasElement).map((mark) => mark.getAttribute("height"));
		// The busiest week takes the whole height, and the week with nothing is one pixel of baseline.
		await expect(heights[4]).toBe("20");
		await expect(heights[6]).toBe("1");
	},
});

export const Line = meta.story({ args: { shape: "line" } });

/** The week that still runs is an outline: its count is not yet a count of a whole week. */
export const LastOpen = meta.story({
	args: { lastOpen: true },
	play: async ({ canvasElement }) => {
		const all = marks(canvasElement);
		await expect(all.at(-1)).toHaveAttribute("fill", "none");
		await expect(all.at(-2)).toHaveAttribute("fill", "currentColor");
	},
});

/** A line has no open end: `lastOpen` changes nothing in this shape. */
export const LineLastOpen = meta.story({ args: { shape: "line", lastOpen: true } });

/** Weeks that were not counted draw nothing. Compare with the baseline mark of the empty week. */
export const NotCounted = meta.story({
	args: { values: [4, 7, null, null, 14, 6, 0, 2, 8, 11, 5, 3], label: "12 weeks, 2 not counted" },
	play: async ({ canvasElement }) => {
		await expect(marks(canvasElement)).toHaveLength(10);
	},
});

/** The same weeks as a line: it stops before the weeks that were not counted and starts again after them. */
export const NotCountedLine = meta.story({
	args: {
		shape: "line",
		values: [4, 7, null, null, 14, 6, 0, 2, 8, 11, 5, 3],
		label: "12 weeks, 2 not counted",
	},
	play: async ({ canvasElement }) => {
		const lines = [...canvasElement.querySelectorAll("polyline")];
		await expect(lines).toHaveLength(2);
		// Two weeks before the gap and eight after it. No point stands on a week without a count.
		await expect(lines.map((line) => line.getAttribute("points")?.split(" ").length)).toEqual([
			2, 8,
		]);
	},
});

export const AllZero = meta.story({
	args: { values: Array.from({ length: 12 }, () => 0), label: "No contributions in 12 weeks" },
	play: async ({ canvasElement }) => {
		const heights = marks(canvasElement).map((mark) => mark.getAttribute("height"));
		await expect(heights).toEqual(Array.from({ length: 12 }, () => "1"));
	},
});

export const AllZeroLine = meta.story({
	args: {
		shape: "line",
		values: Array.from({ length: 12 }, () => 0),
		label: "No contributions in 12 weeks",
	},
});

export const NoBuckets = meta.story({
	args: { values: [], label: "No weeks counted" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("img", { name: "No weeks counted" })).toHaveAttribute(
			"width",
			"4",
		);
	},
});

export const OneValue = meta.story({ args: { values: [7], label: "1 week, 7 contributions" } });

/** One week has no line to draw, so it is a point. */
export const OneValueLine = meta.story({
	args: { shape: "line", values: [7], label: "1 week, 7 contributions" },
	play: async ({ canvasElement }) => {
		await expect(canvasElement.querySelectorAll("circle")).toHaveLength(1);
		await expect(canvasElement.querySelectorAll("polyline")).toHaveLength(0);
	},
});

/**
 * A bot merged 4,800 changes in one week. Every other week keeps the least height a mark has, so
 * the weeks with 2 and with 9 look the same.
 */
export const OneWeekAThousandTimesTheOthers = meta.story({
	args: {
		values: [4, 7, 3, 9, 4800, 6, 0, 2, 8, 11, 5, 3],
		label: "12 weeks, busiest 4,800, this week 3",
	},
	play: async ({ canvasElement }) => {
		const heights = marks(canvasElement).map((mark) => mark.getAttribute("height"));
		await expect(heights[4]).toBe("20");
		await expect(heights[3]).toBe("1.5");
		await expect(heights[7]).toBe("1.5");
	},
});

/** A year of weeks is 310 px wide. The part has a fixed width per bucket and never shrinks. */
export const FiftyTwoWeeks = meta.story({
	args: { values: yearOfWeeks(), label: "52 weeks, quiet in summer", lastOpen: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("img", { name: "52 weeks, quiet in summer" })).toHaveAttribute(
			"width",
			"310",
		);
	},
});

export const FiftyTwoWeeksLine = meta.story({
	args: { shape: "line", values: yearOfWeeks(), label: "52 weeks, quiet in summer" },
});

/** In a cell of 240 px, a year of weeks leaves the cell: the caller must give it fewer buckets. */
export const FiftyTwoWeeksInANarrowCell = meta.story({
	args: { values: yearOfWeeks(), label: "52 weeks, quiet in summer" },
	decorators: [
		(Story) => (
			<div className="w-60 border border-border p-2">
				<Story />
			</div>
		),
	],
	play: async ({ canvas }) => {
		const picture = canvas.getByRole("img", { name: "52 weeks, quiet in summer" });
		const cell = picture.parentElement;
		// The defect this story records: the picture is wider than the cell that holds it.
		await expect(picture.getBoundingClientRect().width).toBeGreaterThan(
			cell?.getBoundingClientRect().width ?? 0,
		);
	},
});
