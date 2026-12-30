import { millisecondsInDay, millisecondsInHour, millisecondsInMinute } from "date-fns/constants";
import {
	CheckIcon,
	CircleXIcon,
	GitPullRequestDraftIcon,
	GitPullRequestIcon,
	MessageSquareWarningIcon,
} from "lucide-react";
import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { InlineLink } from "@/components/ui/inline-link";
import { inNarrowContainer, inWideContainer } from "@/stories/container-width";
import { opened, recordedLink } from "@/stories/recorded-link";
import { expectNoPageOverflow } from "@/stories/reflow";
import { sequence } from "@/stories/sequence";
import { STORY_NOW } from "@/stories/story-clock";

import { WaitingLanes, type WaitingItem, type WaitingLane } from "./WaitingLanes";

const MINUTE = millisecondsInMinute;
const HOUR = millisecondsInHour;
const DAY = millisecondsInDay;
const ICON = "size-4 shrink-0 text-muted-foreground";

const TITLES = [
	"Keep the earliest approval after a force push",
	"Read merge request approvals from the reviewer list",
	"Explain a withheld result in the review trace",
	"Bump the base image to the current patch release",
	"Retry the webhook delivery after a gateway timeout",
	"Show the practice of a finding beside its evidence",
	"Lock the retention job per workspace",
	"Update dependency vite to v9",
	"Do not count a bot as a reviewer",
	"Translate the settings of a workspace",
	"Group the activity of a subgroup under its parent",
	"Remove the old sync of milestones",
];

const item = (key: string, number: number, title: string, age: number): WaitingItem => ({
	key,
	label: `#${number} ${title}`,
	since: new Date(STORY_NOW - age),
});

/** Ages spread as real waiting is: many of today, fewer of last week, a few that everyone forgot. */
function items(prefix: string, count: number, youngest: number, oldest: number, seed: number) {
	const next = sequence(seed);
	return Array.from({ length: count }, (_, index) =>
		item(
			`${prefix}-${index}`,
			2400 - index * 7,
			TITLES[index % TITLES.length] ?? "",
			Math.exp(Math.log(youngest) + next() * (Math.log(oldest) - Math.log(youngest))),
		),
	);
}

const lane = (
	key: string,
	label: string,
	Icon: typeof GitPullRequestIcon,
	laneItems: WaitingItem[],
): WaitingLane => ({
	key,
	label,
	icon: <Icon aria-hidden className={ICON} />,
	items: laneItems,
});

const OLDEST_REVIEW = item("pr-231", 231, "Save offline routes", 47 * DAY);

const LANES: WaitingLane[] = [
	lane("review", "Review requested", GitPullRequestIcon, [
		OLDEST_REVIEW,
		...items("review", 16, 20 * MINUTE, 20 * DAY, 3),
	]),
	lane(
		"changes",
		"Changes requested",
		MessageSquareWarningIcon,
		items("changes", 9, DAY, 80 * DAY, 5),
	),
	lane("approved", "Approved", CheckIcon, items("approved", 4, 30 * MINUTE, 3 * DAY, 7)),
	lane("draft", "Draft", GitPullRequestDraftIcon, items("draft", 31, HOUR, 200 * DAY, 11)),
];

const strips = (canvasElement: HTMLElement) =>
	[...canvasElement.querySelectorAll<HTMLElement>("li > [aria-hidden]")].map((strip) => ({
		dots: strip.querySelectorAll("button").length,
		columns: strip.querySelectorAll(".rounded-t-xs").length,
	}));

/**
 * What is open, by its state in the tool, on an axis of how long. The stories give the lanes the
 * amounts of real projects: a handful, one, none, and the 800 open pull requests of a public one.
 */
const meta = preview.meta({
	component: WaitingLanes,
	parameters: { layout: "padded" },
	decorators: [
		(Story) => (
			<div className="max-w-3xl">
				<Story />
			</div>
		),
	],
	args: {
		label: "Open pull requests by status",
		axisLabel: "Open for",
		lanes: LANES,
		laneLink: (waiting) => recordedLink(`lane:${waiting.key}`),
		itemLink: (waiting) => recordedLink(`item:${waiting.key}`),
	},
});

/**
 * The name of a lane opens its items, and the oldest item stands beside it as a link. A dot opens
 * its item for a pointer and stays out of the Tab order.
 */
export const Default = meta.story({
	play: async ({ canvas, canvasElement, userEvent }) => {
		opened.mockClear();
		await userEvent.click(canvas.getByRole("button", { name: "Review requested" }));
		await expect(opened).toHaveBeenLastCalledWith("lane:review");
		await userEvent.click(canvas.getByRole("button", { name: "#231 Save offline routes" }));
		await expect(opened).toHaveBeenLastCalledWith("item:pr-231");

		opened.mockClear();
		const dot = canvas.getByTitle(/^#231 Save offline routes, /u);
		await expect(dot).toHaveAttribute("tabindex", "-1");
		await userEvent.click(dot);
		await expect(opened).toHaveBeenLastCalledWith("item:pr-231");

		// One dot for each of the 61 items, and none of them a Tab stop.
		const dots = [...canvasElement.querySelectorAll<HTMLElement>("[aria-hidden] button")];
		await expect(dots).toHaveLength(61);
		await expect(dots.filter((mark) => mark.tabIndex !== -1)).toHaveLength(0);
	},
});

/**
 * A tool with a component for its items draws the oldest item itself. That component brings its
 * own link: the part adds none around it.
 */
export const OldestDrawnByTheTool = meta.story({
	args: {
		renderItem: (waiting) => (
			<InlineLink
				tone="muted"
				lines={1}
				onClick={() => {
					opened(`tool:${waiting.key}`);
				}}
			>
				<span className="text-foreground">{waiting.label.split(" ")[0]}</span>{" "}
				{waiting.label.split(" ").slice(1).join(" ")}
			</InlineLink>
		),
	},
	play: async ({ canvas, userEvent }) => {
		opened.mockClear();
		await userEvent.click(canvas.getByRole("button", { name: "#231 Save offline routes" }));
		await expect(opened).toHaveBeenCalledTimes(1);
		await expect(opened).toHaveBeenLastCalledWith("tool:pr-231");
	},
});

/** Without links the names are text, and a dot still names its item to a pointer. */
export const WithoutLinks = meta.story({
	args: { laneLink: undefined, itemLink: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.queryAllByRole("button")).toHaveLength(0);
		await expect(canvas.getByTitle(/^#231 Save offline routes, /u).tagName).toBe("SPAN");
	},
});

/**
 * Above 60 items a lane draws how many items have each age. The lane of 60 still has its dots.
 * A column opens nothing: the name of the lane is the way to its items.
 */
export const DenseLanes = meta.story({
	args: {
		lanes: [
			lane("review", "Review requested", GitPullRequestIcon, [
				item("pr-12", 12, "Support self-hosted runners behind a proxy", 1100 * DAY),
				...items("review", 799, 5 * MINUTE, 900 * DAY, 13),
			]),
			lane("checks", "Checks failing", CircleXIcon, items("checks", 61, HOUR, 60 * DAY, 17)),
			lane(
				"changes",
				"Changes requested",
				MessageSquareWarningIcon,
				items("changes", 60, HOUR, 60 * DAY, 19),
			),
			lane("approved", "Approved", CheckIcon, items("approved", 1, 2 * HOUR, 3 * HOUR, 23)),
		],
	},
	play: async ({ canvas, canvasElement, userEvent }) => {
		const [review, checks, changes, approved] = strips(canvasElement);
		await expect(review?.dots).toBe(0);
		await expect(review?.columns).toBeGreaterThan(20);
		await expect(checks?.dots).toBe(0);
		await expect(changes?.dots).toBe(60);
		await expect(approved?.dots).toBe(1);
		await expect(canvas.getByText("800")).toBeVisible();
		await expect(canvas.getAllByRole("listitem")[0]).toHaveTextContent(/Oldest 3\syr/u);

		opened.mockClear();
		await userEvent.click(canvas.getByRole("button", { name: "Checks failing" }));
		await expect(opened).toHaveBeenLastCalledWith("lane:checks");
	},
});

/** Over a table that must stay in view, a lane is one line: its name, its count and its marks. */
export const Compact = meta.story({
	args: { compact: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Review requested" })).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "#231 Save offline routes" })).toBeNull();
		await expect(canvas.queryByText(/^Oldest/u)).toBeNull();
	},
});

/**
 * A read gives the oldest rows of a long lane. The lane says how many it holds, and that the
 * picture shows only the oldest of them.
 */
export const OldestOfMore = meta.story({
	args: {
		lanes: [
			{
				...lane(
					"review",
					"Review requested",
					GitPullRequestIcon,
					items("review", 50, 20 * DAY, 400 * DAY, 29),
				),
				count: 214,
			},
			lane("approved", "Approved", CheckIcon, items("approved", 4, 30 * MINUTE, 3 * DAY, 7)),
		],
	},
	play: async ({ canvas }) => {
		const [review, approved] = canvas.getAllByRole("listitem");
		await expect(review).toHaveTextContent(/Review requested\s*214/u);
		await expect(review).toHaveTextContent("Showing the 50 oldest");
		await expect(approved).not.toHaveTextContent(/Showing the \d+ oldest/u);
	},
});

/** A lane with one item has no typical age to mark. An empty lane keeps its row and opens nothing. */
export const OneItemAndNone = meta.story({
	args: {
		lanes: [
			lane("review", "Review requested", GitPullRequestIcon, [
				item("pr-9", 9, "Add the seminar report", 5 * HOUR),
			]),
			lane("changes", "Changes requested", MessageSquareWarningIcon, []),
			lane("approved", "Approved", CheckIcon, []),
		],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("listitem")[0]).toHaveTextContent(/Oldest 5\sh/u);
		await expect(canvas.getAllByRole("button").map((button) => button.textContent)).toEqual([
			"Review requested",
			"#9 Add the seminar report",
		]);
		await expect(canvas.getByText("Open for")).toBeVisible();
	},
});

export const AllEmpty = meta.story({
	args: {
		lanes: [
			lane("review", "Review requested", GitPullRequestIcon, []),
			lane("changes", "Changes requested", MessageSquareWarningIcon, []),
			lane("approved", "Approved", CheckIcon, []),
		],
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryAllByRole("button")).toHaveLength(0);
		// A quiet place still gets an axis of a week.
		await expect(canvas.getByText(/^1\swk$/u)).toBeVisible();
		await expect(canvas.queryByText(/^1\smo$/u)).toBeNull();
	},
});

/**
 * The axis starts at ten minutes, so younger items stand at its start. Past a year it ends at
 * the oldest item.
 */
export const MinutesAndYears = meta.story({
	args: {
		lanes: [
			lane("review", "Review requested", GitPullRequestIcon, [
				item("pr-1", 2411, "Fix the typo in the header", 40 * 1000),
				item("pr-2", 2410, "Update dependency vite to v9", 2 * MINUTE),
				item("pr-3", 2409, "Lock the retention job per workspace", 9 * MINUTE),
				item("pr-4", 2380, "Translate the settings of a workspace", 3 * DAY),
			]),
			lane("draft", "Draft", GitPullRequestDraftIcon, [
				item("pr-12", 12, "Support self-hosted runners behind a proxy", 1100 * DAY),
				item("pr-40", 40, "Document the retention of review traces", 800 * DAY),
				item("pr-2300", 2300, "The sync of a large group times out", 12 * DAY),
			]),
		],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("listitem")[1]).toHaveTextContent(/Oldest 3\syr/u);
		await expect(
			canvas
				.getByTitle(/^#2411 Fix the typo in the header, under 1 minute$/u)
				.style.getPropertyValue("--at"),
		).toBe("0%");
		await expect(
			canvas
				.getByTitle(/^#12 Support self-hosted runners behind a proxy, 3 years$/u)
				.style.getPropertyValue("--at"),
		).toBe("100%");
	},
});

/**
 * A dependency bot opened 40 pull requests in the same minute, three days ago. Dots of one age
 * stand in threes and then move along the axis, so the last of them stands at a later age than it has.
 */
export const FortyOfTheSameMinute = meta.story({
	args: {
		lanes: [
			lane("review", "Review requested", GitPullRequestIcon, [
				...Array.from({ length: 40 }, (_, index) =>
					item(`bot-${index}`, 2300 + index, "Update dependency vite to v9", 3 * DAY),
				),
				item("pr-231", 231, "Save offline routes", 47 * DAY),
				item("pr-2401", 2401, "Do not count a bot as a reviewer", 2 * HOUR),
			]),
		],
	},
	play: async ({ canvas }) => {
		const first = canvas.getByTitle(/^#2300 Update dependency vite to v9, 3 days$/u);
		const last = canvas.getByTitle(/^#2339 Update dependency vite to v9, 3 days$/u);
		// The defect this story records: one age, drawn at two places of the axis.
		await expect(last.getBoundingClientRect().left).toBeGreaterThan(
			first.getBoundingClientRect().left + 60,
		);
	},
});

const LONG_LANES: WaitingLane[] = [
	lane("blocked", "Merge blocked: all threads must be resolved", GitPullRequestIcon, [
		item(
			"pr-231",
			231,
			"Save offline routes for release-candidate-2027.02.0-rc.31 and keep them after a restart",
			47 * DAY,
		),
		...items("review", 16, 20 * MINUTE, 20 * DAY, 3),
	]),
	lane(
		"changes",
		"Changes requested",
		MessageSquareWarningIcon,
		items("changes", 1204, HOUR, 300 * DAY, 5),
	),
];

/** A long name of an item is cut to one line. The count of a lane must stay beside its name. */
export const LongNames = meta.story({
	args: { lanes: LONG_LANES },
	play: async ({ canvas }) => {
		const oldest = canvas.getByRole("button", {
			name: "#231 Save offline routes for release-candidate-2027.02.0-rc.31 and keep them after a restart",
		});
		await expect(oldest.scrollWidth).toBeGreaterThan(oldest.clientWidth);
		await expect(canvas.getByText("1,204")).toBeVisible();
	},
});

/** Below 672 px of its container, the strip of a lane stands under its name. */
export const Narrow = meta.story({
	decorators: [inNarrowContainer],
	play: async ({ canvas }) => {
		const name = canvas.getByRole("button", { name: "Review requested" });
		const dot = canvas.getByTitle(/^#231 Save offline routes, /u);
		await expect(dot.getBoundingClientRect().top).toBeGreaterThan(
			name.getBoundingClientRect().bottom,
		);
		// The name of the last mark ends with the axis. Its line of 1 px is the only thing past the edge.
		const list = canvas.getByRole("list", { name: "Open pull requests by status" });
		await expect(list.scrollWidth).toBeLessThanOrEqual(list.clientWidth + 1);
		await expectNoPageOverflow();
	},
});

export const NarrowWithLongNames = meta.story({
	args: { lanes: LONG_LANES },
	decorators: [inNarrowContainer],
	play: async ({ canvas }) => {
		const list = canvas.getByRole("list", { name: "Open pull requests by status" });
		await expect(list.scrollWidth).toBeLessThanOrEqual(list.clientWidth + 1);
	},
});

export const Wide = meta.story({ decorators: [inWideContainer] });
