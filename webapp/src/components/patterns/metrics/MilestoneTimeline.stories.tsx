import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { inNarrowContainer, inWideContainer } from "@/stories/container-width";
import { opened, recordedLink } from "@/stories/recorded-link";
import { expectNoPageOverflow } from "@/stories/reflow";
import { daysBefore, hoursBefore, minutesAfter } from "@/stories/story-clock";

import { MilestoneTimeline, type Milestone } from "./MilestoneTimeline";

const YEAR = { from: daysBefore(365), to: minutesAfter(1) };

const THREE: Milestone[] = [
	{ key: "v0.94.0", label: "v0.94.0", at: daysBefore(290), detail: "212 changes by 9 people" },
	{ key: "v0.95.0", label: "v0.95.0", at: daysBefore(140), detail: "133 changes by 7 people" },
	{ key: "v1.0.0", label: "v1.0.0", at: daysBefore(3), detail: "207 changes by 11 people" },
];

/** Ten releases, every 35 days, each after five release candidates. */
const SIXTY: Milestone[] = Array.from({ length: 10 }, (_, release) => {
	const day = 340 - release * 35;
	const version = `v0.${90 + release}.0`;
	return [
		...[13, 9, 6, 4, 2].map((before, candidate) => ({
			key: `${version}-rc.${candidate + 1}`,
			label: `${version}-rc.${candidate + 1}`,
			at: daysBefore(day + before),
			minor: true,
		})),
		{ key: version, label: version, at: daysBefore(day), detail: `${40 + release * 17} changes` },
	];
}).flat();

const LONG: Milestone[] = [
	{
		key: "term",
		label: "Winter term 2026/27, final submission of all teams",
		at: daysBefore(200),
		detail: "1,204 changes by 96 people in 24 repositories of the course",
	},
	{
		key: "rc30",
		label: "release-candidate-2027.02.0-rc.30",
		at: daysBefore(30),
		detail: "58 changes",
	},
	{
		key: "rc31",
		label: "release-candidate-2027.02.0-rc.31",
		at: daysBefore(2),
		detail: "31 changes",
	},
];

const marksOf = (canvasElement: HTMLElement) => [
	...canvasElement.querySelectorAll<HTMLElement>("[aria-hidden] button"),
];

/**
 * Milestones on a line of time, the gaps to scale. The stories give it the rhythms of real
 * projects: three releases in a year, a release every five weeks with its candidates, and the
 * packages of a repository that all ship on one day.
 */
const meta = preview.meta({
	component: MilestoneTimeline,
	parameters: { layout: "padded" },
	decorators: [
		(Story) => (
			<div className="max-w-3xl">
				<Story />
			</div>
		),
	],
	args: {
		milestones: THREE,
		span: YEAR,
		milestoneLink: (milestone) => recordedLink(`milestone:${milestone.key}`),
	},
});

/**
 * The latest milestones stand under the line by name, newest first, each a link. A dot on the
 * line opens the same milestone for a pointer and stays out of the Tab order.
 */
export const Default = meta.story({
	play: async ({ canvas, canvasElement, userEvent }) => {
		const rows = canvas.getAllByRole("listitem");
		await expect(rows).toHaveLength(3);
		await expect(rows[0]).toHaveTextContent("v1.0.03 days ago · 207 changes by 11 people");

		opened.mockClear();
		await userEvent.click(canvas.getByRole("button", { name: "v0.95.0" }));
		await expect(opened).toHaveBeenLastCalledWith("milestone:v0.95.0");

		const marks = marksOf(canvasElement);
		await expect(marks).toHaveLength(3);
		await expect(marks.filter((mark) => mark.tabIndex !== -1)).toHaveLength(0);
		opened.mockClear();
		await userEvent.click(canvas.getByTitle(/^v0\.95\.0, /u));
		await expect(opened).toHaveBeenLastCalledWith("milestone:v0.95.0");
	},
});

export const WithoutLinks = meta.story({
	args: { milestoneLink: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.queryAllByRole("button")).toHaveLength(0);
		await expect(canvas.getByTitle(/^v0\.95\.0, /u).tagName).toBe("SPAN");
	},
});

/**
 * Sixty in a year, fifty of them release candidates. A candidate is a tick. A name goes on the
 * line only where the name after it leaves room, and the list says how many it does not name.
 */
export const SixtyWithFiftyCandidates = meta.story({
	args: { milestones: SIXTY },
	play: async ({ canvas, canvasElement }) => {
		await expect(marksOf(canvasElement)).toHaveLength(60);
		const rows = canvas.getAllByRole("listitem");
		await expect(rows.map((row) => row.textContent.slice(0, 7))).toEqual([
			"v0.99.0",
			"v0.98.0",
			"v0.97.0",
			"v0.96.0",
			"and 56 ",
		]);
		await expect(rows[4]).toHaveTextContent("and 56 more releases on the line");
	},
});

export const ListedTwo = meta.story({
	args: { milestones: SIXTY, listed: 2 },
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("listitem")).toHaveLength(3);
		await expect(canvas.getByText("and 58 more releases on the line")).toBeVisible();
	},
});

/** Only steps so far: before the first release, the list names the candidates. */
export const OnlyCandidates = meta.story({
	args: { milestones: SIXTY.slice(54, 59) },
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("listitem")).toHaveLength(5);
		await expect(canvas.getByText("and 1 more release on the line")).toBeVisible();
	},
});

/** Five packages of one repository ship within the same two hours. On the line they are one dot. */
export const FiveOnOneDay = meta.story({
	args: {
		milestones: [
			{ key: "server", label: "server v2.1.0", at: hoursBefore(50), detail: "96 changes" },
			{ key: "webapp", label: "webapp v2.1.0", at: hoursBefore(50), detail: "74 changes" },
			{ key: "ios", label: "ios v2.1.0", at: hoursBefore(49), detail: "12 changes" },
			{ key: "android", label: "android v2.1.0", at: hoursBefore(49), detail: "9 changes" },
			{ key: "extension", label: "extension v2.1.0", at: hoursBefore(48), detail: "3 changes" },
			{ key: "v2.0.0", label: "v2.0.0", at: daysBefore(120), detail: "240 changes" },
		],
	},
	play: async ({ canvas, canvasElement }) => {
		const lefts = marksOf(canvasElement)
			.filter((mark) => mark.title.includes("v2.1.0"))
			.map((mark) => Math.round(mark.getBoundingClientRect().left));
		// The defect this story records: five milestones, one place on the line.
		await expect(lefts).toHaveLength(5);
		await expect(new Set(lefts).size).toBe(1);
		await expect(canvas.getByText("and 2 more releases on the line")).toBeVisible();
	},
});

/** A milestone before the span is not on the line and not in the list. */
export const NoneInThisTime = meta.story({
	args: {
		milestones: [{ key: "v0.1.0", label: "v0.1.0", at: daysBefore(400) }],
	},
	play: async ({ canvas, canvasElement }) => {
		await expect(canvas.getByText("No releases in this time")).toBeVisible();
		await expect(marksOf(canvasElement)).toHaveLength(0);
	},
});

export const NoMilestones = meta.story({
	args: { milestones: [], noun: { one: "milestone", many: "milestones" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No milestones in this time")).toBeVisible();
	},
});

/** One milestone, an hour ago: its name stands at the end of the line. */
export const OneJustNow = meta.story({
	args: {
		milestones: [{ key: "v1.0.0", label: "v1.0.0", at: hoursBefore(1), detail: "207 changes" }],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("listitem")).toHaveTextContent(
			"v1.0.0about 1 hour ago · 207 changes",
		);
	},
});

/** Three years: the line names every sixth month and no year. */
export const ThreeYears = meta.story({
	args: {
		span: { from: daysBefore(1095), to: minutesAfter(1) },
		milestones: [
			{ key: "v0.1.0", label: "v0.1.0", at: daysBefore(1000) },
			{ key: "v0.50.0", label: "v0.50.0", at: daysBefore(600) },
			...THREE,
		],
	},
});

/** Three weeks: no month starts on the line, or one does, so the line has one name of a month at most. */
export const ThreeWeeks = meta.story({
	args: {
		span: { from: daysBefore(21), to: minutesAfter(1) },
		milestones: [
			{ key: "kickoff", label: "Kickoff", at: daysBefore(20) },
			{ key: "review", label: "Intermediate review", at: daysBefore(8) },
		],
		noun: { one: "milestone", many: "milestones" },
	},
});

export const LongNames = meta.story({ args: { milestones: LONG } });

/** At 320 px the list is one column. */
export const Narrow = meta.story({
	args: { milestones: SIXTY },
	decorators: [inNarrowContainer],
	play: async ({ canvas }) => {
		const [first, second] = canvas.getAllByRole("listitem");
		await expect(second?.getBoundingClientRect().left).toBe(first?.getBoundingClientRect().left);
		await expectNoPageOverflow();
	},
});

export const NarrowWithLongNames = meta.story({
	args: { milestones: LONG },
	decorators: [inNarrowContainer],
});

/** With room for two columns, the list stands in two. */
export const Wide = meta.story({
	args: { milestones: SIXTY },
	decorators: [inWideContainer],
	play: async ({ canvas }) => {
		const [first, second] = canvas.getAllByRole("listitem");
		await expect(second?.getBoundingClientRect().left).toBeGreaterThan(
			first?.getBoundingClientRect().right ?? 0,
		);
	},
});
