import { millisecondsInDay } from "date-fns/constants";
import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { inNarrowContainer, inWideContainer } from "@/stories/container-width";
import { opened, recordedLink } from "@/stories/recorded-link";
import { expectNoPageOverflow } from "@/stories/reflow";
import { sequence } from "@/stories/sequence";

import { ActivityCalendar, type CalendarDay, type CalendarMark } from "./ActivityCalendar";

const DAY = millisecondsInDay;
// Fixed days: the calendar reads no clock, and a fixed year keeps each week under its own name.
const utc = (month: number, day: number) => Date.UTC(2026, month - 1, day);
const on = (month: number, day: number, count: number): CalendarDay => ({
	day: new Date(utc(month, day)),
	count,
});
const span = (from: number, to: number) => ({ from: new Date(from), to: new Date(to) });

/** Days with the rhythm of a university: quiet weekends, a quiet August, and some days of nothing. */
function daysBetween(from: number, to: number, level: number, seed: number): CalendarDay[] {
	const next = sequence(seed);
	return Array.from({ length: Math.round((to - from) / DAY) }, (_, index) => {
		const start = from + index * DAY;
		const weekday = new Date(start).getUTCDay();
		const weekend = weekday === 0 || weekday === 6 ? 0.1 : 1;
		const term = new Date(start).getUTCMonth() === 7 ? 0.1 : 1;
		return {
			day: new Date(start),
			count: Math.round(next() * next() * level * 3 * weekend * term),
		};
	}).filter(({ count }) => count > 0);
}

const YEAR = span(utc(1, 1), utc(13, 1));
// The week of 2 March is written out, so the busiest week has a total that a story can name.
const IMPORT_WEEK = [on(3, 2, 12), on(3, 3, 9), on(3, 4, 1204), on(3, 5, 14), on(3, 6, 7)];
const YEAR_OF_DAYS = [
	...daysBetween(utc(1, 1), utc(13, 1), 12, 2026).filter(
		({ day }) => day.getTime() < utc(3, 2) || day.getTime() >= utc(3, 9),
	),
	...IMPORT_WEEK,
];
const RELEASES: CalendarMark[] = [
	{ key: "v0.94.0", day: new Date(utc(1, 20)), label: "v0.94.0" },
	{ key: "v0.95.0", day: new Date(utc(3, 3)), label: "v0.95.0" },
	{ key: "v0.95.1", day: new Date(utc(3, 5)), label: "v0.95.1" },
	{ key: "v1.0.0", day: new Date(utc(6, 16)), label: "v1.0.0" },
	{ key: "v1.1.0", day: new Date(utc(10, 13)), label: "v1.1.0" },
];

const HALF_YEAR = span(utc(6, 29), utc(12, 28));
const THREE_WEEKS = span(utc(12, 7), utc(12, 28));
const THREE_WEEKS_OF_DAYS = [
	on(12, 7, 4),
	on(12, 8, 11),
	on(12, 10, 2),
	on(12, 11, 7),
	on(12, 14, 9),
	on(12, 15, 31),
	on(12, 17, 5),
	on(12, 21, 3),
	on(12, 23, 1),
];

const weekLink = (weekStart: Date) => recordedLink(`week:${weekStart.toISOString().slice(0, 10)}`);
const cellsOf = (canvasElement: HTMLElement) => [
	...canvasElement.querySelectorAll<HTMLElement>(".grid-rows-7.grid-flow-col > [title]"),
];

/**
 * A span of up to a year as weeks across and weekdays down. The stories give it spans from three
 * weeks to a year and the counts of real places: a day of a bot import beside days of two or three.
 */
const meta = preview.meta({
	component: ActivityCalendar,
	parameters: { layout: "padded" },
	decorators: [
		(Story) => (
			<div className="max-w-5xl">
				<Story />
			</div>
		),
	],
	args: {
		days: YEAR_OF_DAYS,
		span: YEAR,
		noun: { one: "contribution", many: "contributions" },
		marks: RELEASES,
		weekLink,
	},
});

/**
 * A year. A cell opens its week for a pointer and stays out of the Tab order. The day of 1,204
 * contributions is the darkest step and leaves the other days their steps.
 */
export const Default = meta.story({
	play: async ({ canvas, canvasElement, userEvent }) => {
		await expect(canvas.getByRole("figure")).toHaveTextContent(
			/busiest week 2\s–\s8 March 2026 with 1,246 contributions/u,
		);
		const cells = cellsOf(canvasElement);
		await expect(cells).toHaveLength(365);
		await expect(cells.filter((cell) => cell.tabIndex === 0)).toHaveLength(0);

		opened.mockClear();
		const busiest = canvas.getByTitle("4 Mar: 1,204 contributions");
		await expect(busiest).toHaveAttribute("tabindex", "-1");
		await userEvent.click(busiest);
		await expect(opened).toHaveBeenLastCalledWith("week:2026-03-02");
		// A quiet day of the same week leads to the same week.
		await userEvent.click(canvas.getByTitle("7 Mar: 0 contributions"));
		await expect(opened).toHaveBeenCalledTimes(2);
		await expect(opened).toHaveBeenLastCalledWith("week:2026-03-02");
	},
});

/** The same weeks as a table: the way to a week for a keyboard and a screen reader. */
export const WeeksAsTable = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByText("Show weeks as table"));
		const table = canvas.getByRole("table", { name: "Contributions by week" });
		const row = canvas.getByRole("row", { name: /2\s–\s8 March 2026/u });
		await expect(row).toHaveTextContent(/1,246\s*v0\.95\.0, v0\.95\.1$/u);
		// Latest week first.
		await expect(table.querySelector("tbody tr")).toHaveTextContent(/28 December 2026/u);

		opened.mockClear();
		const week = canvas.getByRole("button", { name: /^2\s–\s8 March 2026$/u });
		week.focus();
		await userEvent.keyboard("{Enter}");
		await expect(opened).toHaveBeenLastCalledWith("week:2026-03-02");
	},
});

/** Without a link a cell names its day and its count, and the table lists the weeks as text. */
export const WithoutLinks = meta.story({
	args: { weekLink: undefined },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByTitle("4 Mar: 1,204 contributions").tagName).toBe("SPAN");
		await userEvent.click(canvas.getByText("Show weeks as table"));
		await expect(
			canvas.getByRole("table", { name: "Contributions by week" }).querySelectorAll("a, button"),
		).toHaveLength(0);
	},
});

export const TwentySixWeeks = meta.story({
	args: {
		span: HALF_YEAR,
		days: daysBetween(utc(6, 29), utc(12, 28), 12, 26),
		marks: RELEASES.slice(3),
	},
	play: async ({ canvas, canvasElement }) => {
		await expect(cellsOf(canvasElement)).toHaveLength(182);
		await expect(canvas.getByRole("figure")).toHaveTextContent(/of 182 days/u);
	},
});

/** With three weeks, a month has a name only when the span starts in its first seven days, as here. */
export const ThreeWeeks = meta.story({
	args: { span: THREE_WEEKS, days: THREE_WEEKS_OF_DAYS, marks: undefined },
	play: async ({ canvas, canvasElement }) => {
		await expect(cellsOf(canvasElement)).toHaveLength(21);
		await expect(canvas.getByRole("figure")).toHaveTextContent(
			/Active on 9 of 21 days · busiest week 14\s–\s20 December 2026 with 45 contributions · UTC days/u,
		);
	},
});

/**
 * A span from a Wednesday afternoon to a Wednesday. The two days before it are not drawn and not
 * counted, also when the page hands them over.
 */
export const StartsInTheMiddleOfAWeek = meta.story({
	args: {
		span: span(utc(12, 9) + 14 * 60 * 60 * 1000, utc(12, 23)),
		days: [on(12, 7, 50), on(12, 8, 50), ...THREE_WEEKS_OF_DAYS.slice(2), on(12, 24, 80)],
		marks: undefined,
	},
	play: async ({ canvas, canvasElement, userEvent }) => {
		const titles = cellsOf(canvasElement).map((cell) => cell.title);
		await expect(titles).toHaveLength(14);
		await expect(titles[0]).toBe("9 Dec: 0 contributions");
		await expect(titles.at(-1)).toBe("22 Dec: 0 contributions");
		await expect(canvas.getByRole("figure")).toHaveTextContent(
			/Active on 6 of 14 days · busiest week 14\s–\s20 December 2026 with 45 contributions/u,
		);
		await userEvent.click(canvas.getByText("Show weeks as table"));
		// 10 and 11 December: 2 and 7. The 50 of Monday and of Tuesday are before the span.
		await expect(canvas.getByRole("row", { name: /7\s–\s13 December 2026/u })).toHaveTextContent(
			/2026\s*9$/u,
		);
	},
});

/** Milestones of a seminar on the first and on the last week, one of them in a week with no work. */
export const MarksOnTheFirstAndTheLastWeek = meta.story({
	args: {
		span: HALF_YEAR,
		days: daysBetween(utc(7, 6), utc(12, 21), 6, 7),
		marks: [
			{ key: "kickoff", day: new Date(utc(6, 30)), label: "Kickoff" },
			{ key: "review", day: new Date(utc(10, 13)), label: "Intermediate review" },
			{ key: "report", day: new Date(utc(12, 26)), label: "Report" },
			{ key: "demo", day: new Date(utc(12, 27)), label: "Demo day" },
		],
		markNoun: { one: "milestone", many: "milestones" },
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByTitle("Kickoff")).toBeVisible();
		await expect(canvas.getByTitle("2 milestones: Report, Demo day")).toBeVisible();
		await userEvent.click(canvas.getByText("Show weeks as table"));
		await expect(canvas.getByRole("columnheader", { name: "Milestones" })).toBeVisible();
		// A week with a mark and no work is a row, and it opens nothing.
		const last = canvas.getByRole("row", { name: /21\s–\s27 December 2026/u });
		await expect(last).toHaveTextContent(/0\s*Report, Demo day$/u);
		await expect(last.querySelector("button")).toBeNull();
	},
});

export const NoActivity = meta.story({
	args: { days: [], marks: undefined },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("figure")).toHaveTextContent(
			"Active on 0 of 365 days · UTC days",
		);
		await userEvent.click(canvas.getByText("Show weeks as table"));
		await expect(canvas.getByRole("table").querySelectorAll("tbody tr")).toHaveLength(0);
	},
});

/** One day in a year. With no other day to compare with, it takes the palest step. */
export const OneDay = meta.story({
	args: { days: [on(6, 16, 3)], marks: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("figure")).toHaveTextContent(/Active on 1 of 365 days/u);
		await expect(canvas.getByTitle("16 Jun: 3 contributions")).toHaveClass("bg-chart-3/25");
	},
});

/** Every day the same: the steps are quartiles, so a year of one contribution a day is all pale. */
export const EveryDayTheSame = meta.story({
	args: {
		days: Array.from({ length: 365 }, (_, index) => ({
			day: new Date(utc(1, 1) + index * DAY),
			count: 1,
		})),
		marks: undefined,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByTitle("16 Jun: 1 contribution")).toHaveClass("bg-chart-3/25");
	},
});

/**
 * A course that ran in March, with a day of a bot import a thousand times the other days. The
 * import day takes the same step as the other busy days: the picture says "among the busiest", not
 * how much.
 */
export const OneBusyMonth = meta.story({
	args: {
		days: [...daysBetween(utc(3, 1), utc(4, 1), 9, 3), on(3, 18, 12_040), on(6, 16, 1)],
		marks: undefined,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByTitle("18 Mar: 12,040 contributions")).toHaveClass("bg-chart-3");
	},
});

/** Below 672 px of its container, the picture draws the latest 26 weeks and says so. */
export const Narrow = meta.story({
	decorators: [inNarrowContainer],
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText(/The latest 26 weeks/u)).toBeVisible();
		await expect(canvas.getByTitle("4 Mar: 1,204 contributions")).not.toBeVisible();
		await expect(canvas.getByTitle(/^16 Dec: /u)).toBeVisible();
		// The table keeps the weeks that the picture leaves out.
		await userEvent.click(canvas.getByText("Show weeks as table"));
		await expect(canvas.getByRole("row", { name: /2\s–\s8 March 2026/u })).toHaveTextContent(
			/1,246/u,
		);
		await expectNoPageOverflow();
	},
});

/**
 * At 640 px the picture still draws 26 weeks. The limit of a cell counts all 53 weeks, so a cell
 * here is wider than the 16 px that the wide layout allows.
 */
export const JustBelowTheWideLayout = meta.story({
	decorators: [
		(Story) => (
			<div className="w-160">
				<Story />
			</div>
		),
	],
	play: async ({ canvas }) => {
		// The defect this story records.
		await expect(canvas.getByTitle(/^16 Dec: /u).getBoundingClientRect().width).toBeGreaterThan(20);
	},
});

/** Three weeks at 320 px. */
export const NarrowThreeWeeks = meta.story({
	args: { span: THREE_WEEKS, days: THREE_WEEKS_OF_DAYS, marks: undefined },
	decorators: [inNarrowContainer],
});

/** A cell stops growing at 16 px and a gap, so a year does not turn into air at 1,400 px. */
export const Wide = meta.story({
	decorators: [inWideContainer],
	play: async ({ canvas }) => {
		const cell = canvas.getByTitle("4 Mar: 1,204 contributions");
		await expect(cell.getBoundingClientRect().width).toBeLessThan(17);
	},
});

/** Long names of marks stand in the table only. At 320 px the table must not widen the page. */
export const NarrowTableWithLongMarks = meta.story({
	args: {
		marks: [
			{ key: "rc31", day: new Date(utc(12, 1)), label: "release-candidate-2027.02.0-rc.31" },
			{ key: "rc32", day: new Date(utc(12, 3)), label: "release-candidate-2027.02.0-rc.32" },
			{ key: "rc33", day: new Date(utc(12, 4)), label: "release-candidate-2027.02.0-rc.33" },
		],
	},
	decorators: [inNarrowContainer],
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByText("Show weeks as table"));
		await expect(canvas.getByRole("row", { name: /30 November/u })).toHaveTextContent(
			/rc\.31, release-candidate-2027\.02\.0-rc\.32/u,
		);
		await expectNoPageOverflow();
	},
});
