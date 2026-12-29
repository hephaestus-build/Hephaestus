import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { formatCostUsd } from "@/lib/money";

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
	play: async ({ canvas }) => {
		await expect(canvas.getByText("7 Jun")).toBeVisible();
		await expectNoPageOverflow();
	},
});

/** Compare the empty track on day three with the gap on day five. */
export const WithheldCount = meta.story({
	args: { rows: days([3, 5, 0, 9, null, 8, 2]) },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Gaps: Count withheld")).toBeVisible();
	},
});

export const CompareDays = meta.story({
	args: {
		previous: [2, 4, 0, 3, 7, 9, 10],
		selected: Date.UTC(2025, 5, 1),
		onSelect: fn(),
		rows: days([1250, 7, 0, 3, 5, null, 2]),
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas, canvasElement, args, userEvent }) => {
		await userEvent.tab();
		const slider = canvas.getByRole("slider", { name: "Date for reviews" });
		await expect(slider).toHaveFocus();
		await userEvent.keyboard("{ArrowRight}");
		await expect(args.onSelect).toHaveBeenCalledWith(Date.UTC(2025, 5, 2));
		const marks = canvasElement.querySelectorAll('[data-slot="previous-count"]');
		if (window.innerWidth < 640) {
			await expect([...marks].filter((mark) => mark.checkVisibility())).toHaveLength(1);
		}
		const peak = canvas.getByText("1250");
		await expect(peak.getBoundingClientRect().height).toBeLessThanOrEqual(
			Number.parseFloat(getComputedStyle(peak).lineHeight),
		);
		await expectNoPageOverflow();
	},
});

export const ThreeDigitPeak = meta.story({
	args: { rows: days([1, 200, 8, 24, 0, 9, 54, 2, 5, 58, 1, 2, 50, 0, 4, 8, 1, 2, 3, 10]) },
	play: async ({ canvas, canvasElement }) => {
		const peak = canvas.getByText("200", { exact: true });
		const track = canvasElement.querySelectorAll('[data-slot="bucket-track"]')[1];
		if (!track) {
			throw new Error("Missing peak bar");
		}
		const bar = track.getBoundingClientRect();
		const label = peak.getBoundingClientRect();
		await expect(Math.abs(label.left + label.width / 2 - bar.left - bar.width / 2)).toBeLessThan(1);
		await expect(peak.getBoundingClientRect().height).toBeLessThanOrEqual(
			Number.parseFloat(getComputedStyle(peak).lineHeight),
		);
	},
});

/** Inspection ends on blur. Fractional values use the same units on the chart and its readout. */
export const MeasuredSpend = meta.story({
	args: {
		inspectable: true,
		name: "AI spend",
		formatValue: formatCostUsd,
		rows: days([0.24, 0.12, 0.48]),
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.tab();
		await userEvent.keyboard("{Home}");
		await expect(canvas.getByText("$0.24")).toBeVisible();
		await userEvent.tab();
		await expect(canvas.queryByText("$0.24")).toBeNull();
	},
});

/** Each date is a real link. Arrow keys move within the chart, Tab leaves it. */
export const LinkedDays = meta.story({
	args: {
		inspectable: true,
		linkFor: (start) => <a href={`#day-${start}`} />,
		rows: days([3, 5, 0]).map((row) => ({
			...row,
			summary: "Reviews by state",
			detail: <span>Reviews by state</span>,
		})),
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.tab();
		await expect(canvas.queryByText("UTC days")).toBeNull();
		const links = canvas.getAllByRole("link");
		await expect(links[0]).toHaveFocus();
		await userEvent.keyboard("{ArrowRight}");
		await expect(links[1]).toHaveFocus();
		await expect(canvas.getByText("Reviews by state")).toBeVisible();
	},
});

/** The hatched area shows how many of the total need attention, even without colour. */
export const Outcomes = meta.story({
	args: {
		rows: [
			{
				start: Date.UTC(2025, 5, 1),
				count: 4,
				segments: [
					{ key: "complete", count: 1, tone: "success" },
					{ key: "partial", count: 2, tone: "warning" },
					{ key: "failed", count: 1, tone: "destructive" },
				],
				summary: "1 completed, 2 partial, 1 failed",
				detail: "1 completed, 2 partial, 1 failed",
			},
		],
	},
	play: async ({ canvasElement }) => {
		await expect(canvasElement.querySelector('[data-outcome="complete"]')).toHaveClass(
			"text-success",
		);
		await expect(canvasElement.querySelector('[data-outcome="failed"]')).toHaveStyle({
			"--share": "25%",
		});
		await expect(canvasElement.querySelector('[data-outcome="partial"]')).toHaveStyle({
			"--share": "50%",
		});
	},
});

/** The same peak is worth half the height on a scale shared with a busier series. */
export const SharedScale = meta.story({
	args: { inspectable: true, scaleMax: 8, rows: days([1, 4, 0, 2, 1, 1, 2]) },
	play: async ({ canvas, canvasElement }) => {
		await expect(canvas.getByText("Sun")).toBeVisible();
		const track = canvasElement.querySelectorAll('[data-slot="bucket-track"]')[1];
		if (!track?.firstElementChild) {
			throw new Error("Missing bar");
		}
		await expect(track.firstElementChild.getBoundingClientRect().height).toBeCloseTo(
			track.getBoundingClientRect().height / 2,
		);
	},
});

/** A single day has one centered label and no slider. */
export const SingleDay = meta.story({
	args: {
		rows: days([3]),
		inspectable: true,
		span: { from: new Date(Date.UTC(2025, 5, 1)), to: new Date(Date.UTC(2025, 5, 2)) },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("1 Jun")).toBeVisible();
		await expect(canvas.queryByRole("slider")).toBeNull();
	},
});

export const SpendByPurpose = meta.story({
	args: {
		large: true,
		inspectable: true,
		name: "AI spend",
		formatValue: formatCostUsd,
		rows: days([3, 5, 0, 9, 6, 8, 2]).map((row) => ({
			...row,
			segments: [
				{ key: "Reviews", count: (row.count ?? 0) * 0.75, fill: "var(--color-foreground)" },
				{ key: "Mentoring", count: (row.count ?? 0) * 0.25, fill: "var(--color-muted-foreground)" },
			],
		})),
	},
	play: async ({ canvas, userEvent }) => {
		const slider = canvas.getByRole("slider", { name: "Date for ai spend" });
		await userEvent.tab();
		await expect(slider).toHaveFocus();
		await userEvent.keyboard("{ArrowLeft}");
		await expect(slider).toHaveAttribute("aria-valuetext", expect.stringContaining("$8.00"));
	},
});
