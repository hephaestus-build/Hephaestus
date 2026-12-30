import { BotIcon, UserIcon } from "lucide-react";
import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { inNarrowContainer, inWideContainer } from "@/stories/container-width";
import { opened, recordedLink } from "@/stories/recorded-link";
import { expectNoPageOverflow } from "@/stories/reflow";

import { ShareBar, type SharePart } from "./ShareBar";

const coverage = (people: number, automation: number, none: number): SharePart[] => [
	{ key: "people", label: "reviewed by a person", value: people, fill: "bg-chart-3" },
	{ key: "automation", label: "by automation only", value: automation, fill: "bg-chart-4" },
	{ key: "none", label: "without a review", value: none, fill: "bg-muted-foreground" },
];

const SEVEN: SharePart[] = [
	{ key: "feature", label: "feature", value: 212, fill: "bg-chart-1" },
	{ key: "fix", label: "fix", value: 187, fill: "bg-chart-2" },
	{ key: "dependencies", label: "dependencies", value: 96, fill: "bg-chart-3" },
	{ key: "documentation", label: "documentation", value: 58, fill: "bg-chart-4" },
	{ key: "refactoring", label: "refactoring", value: 44, fill: "bg-chart-5" },
	{ key: "test", label: "test", value: 31, fill: "bg-muted-foreground" },
	{ key: "other", label: "other", value: 7, fill: "bg-chart-1" },
];

const segments = (canvasElement: HTMLElement) => [
	...canvasElement.querySelectorAll<HTMLElement>("[aria-hidden] > span"),
];
const widthOf = (element: HTMLElement | undefined) => element?.getBoundingClientRect().width ?? 0;

/**
 * How one whole divides into a few parts. The stories give the bar the shares that real places
 * have: an even split, one part that is the whole, and a part too small to draw to scale.
 */
const meta = preview.meta({
	component: ShareBar,
	parameters: { layout: "padded" },
	decorators: [
		(Story) => (
			<div className="max-w-md">
				<Story />
			</div>
		),
	],
	args: {
		label: "Merged pull requests by who reviewed them",
		parts: coverage(212, 96, 25),
	},
});

/** The widths are the values: 212 of 333 is 64 % of the bar. */
export const Default = meta.story({
	play: async ({ canvas, canvasElement }) => {
		const list = canvas.getByRole("list", { name: "Merged pull requests by who reviewed them" });
		await expect(list.children).toHaveLength(3);
		const [people, automation] = segments(canvasElement);
		const ratio = widthOf(people) / widthOf(automation);
		await expect(ratio).toBeGreaterThan(2.1);
		await expect(ratio).toBeLessThan(2.3);
	},
});

/** Each part leads to its items. The bar itself is a picture and takes no press. */
export const WithLinks = meta.story({
	args: { partLink: (part) => recordedLink(`part:${part.key}`) },
	play: async ({ canvas, userEvent }) => {
		opened.mockClear();
		await userEvent.click(canvas.getByRole("button", { name: "96 by automation only" }));
		await expect(opened).toHaveBeenCalledWith("part:automation");
		await userEvent.tab();
		await expect(canvas.getByRole("button", { name: "25 without a review" })).toHaveFocus();
	},
});

/** An empty part still gets the page's link, so "0 without a review" opens an empty list. */
export const LinkOfAnEmptyPart = meta.story({
	args: {
		parts: coverage(333, 0, 0),
		partLink: (part) => recordedLink(`part:${part.key}`),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("button")).toHaveLength(3);
	},
});

export const AsShare = meta.story({
	args: { asShare: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("64%")).toBeVisible();
		await expect(canvas.getByText("29%")).toBeVisible();
		await expect(canvas.getByText("8%")).toBeVisible();
	},
});

/** One part is the whole. The empty parts keep their names with a zero and draw no segment. */
export const OnePartIsTheWhole = meta.story({
	args: { parts: coverage(333, 0, 0) },
	play: async ({ canvasElement }) => {
		const all = segments(canvasElement);
		await expect(all).toHaveLength(1);
		await expect(widthOf(all[0])).toBe(widthOf(all[0]?.parentElement ?? undefined));
	},
});

export const AllZero = meta.story({
	args: { parts: coverage(0, 0, 0) },
	play: async ({ canvas, canvasElement }) => {
		await expect(segments(canvasElement)).toHaveLength(0);
		await expect(canvas.getAllByText("0")).toHaveLength(3);
	},
});

/** With nothing to divide, a share has no meaning, so `asShare` writes the counts. */
export const AllZeroAsShare = meta.story({
	args: { parts: coverage(0, 0, 0), asShare: true },
	play: async ({ canvas }) => {
		await expect(canvas.getAllByText("0")).toHaveLength(3);
	},
});

export const NoParts = meta.story({
	args: { parts: [] },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("list", { name: "Merged pull requests by who reviewed them" }).children,
		).toHaveLength(0);
	},
});

/**
 * 4 of 1,000 pull requests had no review. The segment keeps the least width a segment has, which
 * is more than its share, and the count beside the name is the true value.
 */
export const ATinyPart = meta.story({
	args: { parts: coverage(996, 0, 4) },
	play: async ({ canvasElement }) => {
		const [, tiny] = segments(canvasElement);
		await expect(widthOf(tiny)).toBeGreaterThanOrEqual(4);
	},
});

/** The same parts as shares: 0.4 % is not "0%", and 99.6 % is not the whole. */
export const ATinyPartAsShare = meta.story({
	args: { parts: coverage(996, 0, 4), asShare: true },
	play: async ({ canvas }) => {
		const list = canvas.getByRole("list", { name: "Merged pull requests by who reviewed them" });
		await expect(list.children[0]).toHaveTextContent("over 99% reviewed by a person");
		await expect(list.children[1]).toHaveTextContent("0% by automation only");
		await expect(list.children[2]).toHaveTextContent("under 1% without a review");
	},
});

/** A repository that automation runs: counts three orders of magnitude apart. */
export const ThreeOrdersOfMagnitude = meta.story({
	args: {
		parts: [
			{
				key: "automation",
				label: "by automation only",
				value: 48_120,
				fill: "bg-chart-4",
				icon: <BotIcon aria-hidden className="size-3.5 shrink-0 text-muted-foreground" />,
			},
			{
				key: "people",
				label: "reviewed by a person",
				value: 37,
				fill: "bg-chart-3",
				icon: <UserIcon aria-hidden className="size-3.5 shrink-0 text-muted-foreground" />,
			},
			{ key: "none", label: "without a review", value: 3, fill: "bg-muted-foreground" },
		],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("48,120")).toBeVisible();
	},
});

/** Two more parts than the part is for: the colours repeat and the key takes three lines. */
export const SevenParts = meta.story({
	args: { label: "Merged pull requests by kind of change", parts: SEVEN },
	play: async ({ canvasElement }) => {
		await expect(segments(canvasElement)).toHaveLength(7);
	},
});

export const LongNames = meta.story({
	args: {
		parts: [
			{
				key: "people",
				label: "reviewed by a maintainer of the repository before the merge",
				value: 212,
				fill: "bg-chart-3",
			},
			{
				key: "automation",
				label: "approved by release-candidate-2027.02.0-rc.31 automation only",
				value: 96,
				fill: "bg-chart-4",
			},
			{
				key: "none",
				label: "merged without a review by a person or by automation",
				value: 25,
				fill: "bg-muted-foreground",
			},
		],
	},
});

/** At 320 px the key wraps part by part, and a long name wraps inside its part. */
export const Narrow = meta.story({
	args: { ...LongNames.input.args, partLink: (part) => recordedLink(`part:${part.key}`) },
	decorators: [inNarrowContainer],
	play: async ({ canvas }) => {
		const list = canvas.getByRole("list", { name: "Merged pull requests by who reviewed them" });
		await expect(list.scrollWidth).toBeLessThanOrEqual(list.clientWidth);
		await expectNoPageOverflow();
	},
});

/** At 1,400 px the bar takes the whole width and the key stays at its start. */
export const Wide = meta.story({
	decorators: [inWideContainer],
});
