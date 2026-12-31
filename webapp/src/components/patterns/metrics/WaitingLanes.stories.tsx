import { millisecondsInDay, millisecondsInHour, millisecondsInMinute } from "date-fns/constants";
import {
	CheckIcon,
	GitPullRequestDraftIcon,
	GitPullRequestIcon,
	MessageSquareWarningIcon,
} from "lucide-react";
import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { inNarrowContainer, inWideContainer } from "@/stories/container-width";
import { opened, recordedLink } from "@/stories/recorded-link";
import { expectNoPageOverflow } from "@/stories/reflow";
import { STORY_NOW } from "@/stories/story-clock";

import { WaitingLanes, type WaitingLane } from "./WaitingLanes";

const MINUTE = millisecondsInMinute;
const HOUR = millisecondsInHour;
const DAY = millisecondsInDay;
const ICON = "size-4 shrink-0 text-muted-foreground";

const lane = (
	key: string,
	label: string,
	Icon: typeof GitPullRequestIcon,
	count: number,
	oldestAge?: number,
): WaitingLane => ({
	key,
	label,
	icon: <Icon aria-hidden className={ICON} />,
	count,
	oldest: oldestAge === undefined ? undefined : new Date(STORY_NOW - oldestAge),
});

const LANES: WaitingLane[] = [
	lane("review", "Review requested", GitPullRequestIcon, 17, 47 * DAY),
	lane("changes", "Changes requested", MessageSquareWarningIcon, 9, 80 * DAY),
	lane("approved", "Approved", CheckIcon, 4, 3 * DAY),
	lane("draft", "Draft", GitPullRequestDraftIcon, 31, 200 * DAY),
];

/** Where the mark of each lane stands on its axis, as the share of the axis; none where a lane has no mark. */
const marks = (canvasElement: HTMLElement) =>
	[...canvasElement.querySelectorAll<HTMLElement>("li > [aria-hidden].border-b")].map((strip) =>
		strip.querySelector<HTMLElement>("[title]")?.style.getPropertyValue("--at"),
	);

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
	},
});

/**
 * The name of a lane opens its items. Each lane has its count, the age of its oldest item and one
 * mark at that age. The mark is no control: the name of the lane is the way to the items.
 */
export const Default = meta.story({
	play: async ({ canvas, canvasElement, userEvent }) => {
		opened.mockClear();
		await userEvent.click(canvas.getByRole("button", { name: "Review requested" }));
		await expect(opened).toHaveBeenLastCalledWith("lane:review");

		const [review, changes, approved, draft] = canvas.getAllByRole("listitem");
		await expect(review).toHaveTextContent(/Review requested\s*17\s*Oldest 7\swk/u);
		await expect(changes).toHaveTextContent(/Changes requested\s*9\s*Oldest 3\smo/u);
		await expect(approved).toHaveTextContent(/Approved\s*4\s*Oldest 3\sd/u);
		await expect(draft).toHaveTextContent(/Draft\s*31\s*Oldest 7\smo/u);

		// One mark for each lane, and the only controls are the four names.
		await expect(marks(canvasElement).filter((at) => at !== undefined)).toHaveLength(4);
		await expect(canvas.getAllByRole("button")).toHaveLength(4);
		await expect(canvas.getByTitle("Oldest: 7 weeks")).toBeVisible();
	},
});

/** Without links the names are text. */
export const WithoutLinks = meta.story({
	args: { laneLink: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.queryAllByRole("button")).toHaveLength(0);
		await expect(canvas.getByText("Review requested")).toBeVisible();
	},
});

/** The 800 open pull requests of a public project: the count is written in full, and the mark is still one. */
export const ManyInALane = meta.story({
	args: {
		lanes: [
			lane("review", "Review requested", GitPullRequestIcon, 800, 1100 * DAY),
			lane("changes", "Changes requested", MessageSquareWarningIcon, 1204, 300 * DAY),
			lane("approved", "Approved", CheckIcon, 1, 2 * HOUR),
		],
	},
	play: async ({ canvas, canvasElement }) => {
		await expect(canvas.getByText("800")).toBeVisible();
		await expect(canvas.getByText("1,204")).toBeVisible();
		await expect(canvas.getAllByRole("listitem")[0]).toHaveTextContent(/Oldest 3\syr/u);
		await expect(marks(canvasElement).filter((at) => at !== undefined)).toHaveLength(3);
	},
});

/** Over a table that must stay in view, a lane is one line: its name, its count and its mark. */
export const Compact = meta.story({
	args: { compact: true },
	play: async ({ canvas, canvasElement }) => {
		await expect(canvas.getByRole("button", { name: "Review requested" })).toBeVisible();
		await expect(canvas.queryByText(/^Oldest/u)).toBeNull();
		await expect(marks(canvasElement).filter((at) => at !== undefined)).toHaveLength(4);
	},
});

/**
 * A lane whose oldest item is not known has its count and no mark: nothing stands at the start of
 * the axis for it.
 */
export const WithoutAnOldest = meta.story({
	args: {
		lanes: [
			lane("review", "Review requested", GitPullRequestIcon, 6, 5 * DAY),
			lane("changes", "Changes requested", MessageSquareWarningIcon, 3),
		],
	},
	play: async ({ canvas, canvasElement }) => {
		const [review, changes] = canvas.getAllByRole("listitem");
		await expect(review).toHaveTextContent(/Oldest 5\sd/u);
		await expect(changes).toHaveTextContent(/Changes requested\s*3$/u);
		await expect(marks(canvasElement)[1]).toBeUndefined();
	},
});

/** An empty lane keeps its row, has no mark and opens nothing. */
export const OneAndNone = meta.story({
	args: {
		lanes: [
			lane("review", "Review requested", GitPullRequestIcon, 1, 5 * HOUR),
			lane("changes", "Changes requested", MessageSquareWarningIcon, 0),
			lane("approved", "Approved", CheckIcon, 0),
		],
	},
	play: async ({ canvas, canvasElement }) => {
		await expect(canvas.getAllByRole("listitem")[0]).toHaveTextContent(/Oldest 5\sh/u);
		await expect(canvas.getAllByRole("button").map((button) => button.textContent)).toEqual([
			"Review requested",
		]);
		await expect(marks(canvasElement)).toEqual([expect.any(String), undefined, undefined]);
		await expect(canvas.getByText("Open for")).toBeVisible();
	},
});

export const AllEmpty = meta.story({
	args: {
		lanes: [
			lane("review", "Review requested", GitPullRequestIcon, 0),
			lane("changes", "Changes requested", MessageSquareWarningIcon, 0),
			lane("approved", "Approved", CheckIcon, 0),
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
 * The axis starts at ten minutes, so a younger item stands at its start. Past a year it ends at
 * the oldest item.
 */
export const MinutesAndYears = meta.story({
	args: {
		lanes: [
			lane("review", "Review requested", GitPullRequestIcon, 4, 2 * MINUTE),
			lane("draft", "Draft", GitPullRequestDraftIcon, 3, 1100 * DAY),
		],
	},
	play: async ({ canvas, canvasElement }) => {
		await expect(canvas.getAllByRole("listitem")[0]).toHaveTextContent(/Oldest 2\smin/u);
		await expect(canvas.getAllByRole("listitem")[1]).toHaveTextContent(/Oldest 3\syr/u);
		await expect(marks(canvasElement)).toEqual(["0%", "100%"]);
	},
});

const LONG_LANES: WaitingLane[] = [
	lane(
		"blocked",
		"Merge blocked: all threads of the review must be resolved before the merge",
		GitPullRequestIcon,
		17,
		47 * DAY,
	),
	lane("changes", "Changes requested", MessageSquareWarningIcon, 1204, 300 * DAY),
];

/** The count of a lane stays beside its name, also where the name needs two lines. */
export const LongNames = meta.story({
	args: { lanes: LONG_LANES },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("17")).toBeVisible();
		await expect(canvas.getByText("1,204")).toBeVisible();
	},
});

/** Below 672 px of its container, the strip of a lane stands under its name. */
export const Narrow = meta.story({
	decorators: [inNarrowContainer],
	play: async ({ canvas }) => {
		const name = canvas.getByRole("button", { name: "Review requested" });
		const mark = canvas.getByTitle("Oldest: 7 weeks");
		await expect(mark.getBoundingClientRect().top).toBeGreaterThan(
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
