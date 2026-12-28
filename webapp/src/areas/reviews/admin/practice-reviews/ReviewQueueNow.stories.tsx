import type { StoryContext } from "@storybook/react-vite";
import { expect, fn, screen, within } from "storybook/test";
import preview from "#.storybook/preview";

import { Card, CardContent } from "@/components/ui/card";
import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow, expectWithinViewport } from "@/stories/reflow";
import { minutesBefore } from "@/stories/story-clock";
import { levelsOpenedBy } from "@/test/detail-stack";

import { busyReviewQueue, idleReviewQueue, reviewQueueHead } from "./fixtures";
import { ReviewQueueNow, ServerReviewQueueNow } from "./ReviewQueueNow";

/**
 * The queue as it stands now, whatever the range: the first part of the Queue card, above the
 * review time. Only a long wait and a hold for budget are marked.
 */
/** The card's figures as "label: number", in their order; each reads number first. */
function figuresOf(canvas: StoryContext["canvas"]) {
	const list = canvas.getByLabelText("Queue now");
	return [...list.querySelectorAll("li")].map((figure) => {
		const value = figure.querySelector("[data-figure-value]")?.textContent ?? "";
		return `${figure.textContent.slice(value.length).trim()}: ${value}`;
	});
}

/** The reviews listed in line, apart from the figures above them. */
function rowsOf(canvas: StoryContext["canvas"]) {
	const table = within(canvas.getByRole("table", { name: "First in the queue" }));
	return table.getAllByRole("row").slice(1);
}

/** One figure's number, by its key. */
function figureValue(canvas: StoryContext["canvas"], key: string) {
	return canvas
		.getByLabelText("Queue now")
		.querySelector(`[data-figure="${key}"] [data-figure-value]`);
}

const meta = preview.meta({
	parameters: { layout: "fullscreen" },
	component: ReviewQueueNow,
	decorators: [
		(Story) => (
			<Card size="sm" className="max-w-xl">
				<CardContent className="@container">
					<Story />
				</CardContent>
			</Card>
		),
		withStandardPage,
	],
	args: {
		workspaceSlug: "demo",
		state: { status: "ready", queue: busyReviewQueue },
	},
	argTypes: { state: { control: false } },
});

/** Nothing waits or runs: quiet zeroes, no oldest wait, one calm line. No row and no link. */
export const Idle = meta.story({
	args: { state: { status: "ready", queue: idleReviewQueue } },
	play: async ({ canvas }) => {
		const now = canvas.getByRole("region", { name: "The queue" });
		await expect(now).toHaveTextContent("Nothing waits or runs.");
		await expect(figuresOf(canvas)).toEqual(["waiting: 0", "running: 0", "on hold for budget: 0"]);
		await expect(canvas.queryByRole("list", { name: "First in the queue" })).toBeNull();
		await expect(canvas.queryByRole("link", { name: /^See all/u })).toBeNull();
		await expect(now.querySelector(".lucide-triangle-alert")).toBeNull();
	},
});

/**
 * Two running and five waiting, the oldest for four minutes: busy, not stuck, so nothing is
 * marked. The first three in line each open their review, and the rest are one link away.
 */
export const Busy = meta.story({
	args: { state: { status: "ready", queue: { ...busyReviewQueue, waiting: 5, heldForBudget: 0 } } },
	play: async ({ canvas }) => {
		const now = canvas.getByRole("region", { name: "The queue" });
		await expect(figuresOf(canvas)).toEqual([
			"waiting: 5",
			"running: 2",
			"on hold for budget: 0",
			"oldest wait: 4 min",
		]);
		// Waiting and running open the Reviews table at their queue state, whatever the range.
		const opens = (name: string) =>
			new URL(canvas.getByRole<HTMLAnchorElement>("link", { name }).href).searchParams;
		await expect(opens("5 waiting").get("queueState")).toBe("WAITING");
		await expect(opens("2 running").get("queueState")).toBe("RUNNING");
		await expect(opens("2 running").getAll("status")).toStrictEqual([]);
		await expect(opens("2 running").get("from")).toBeNull();
		// Number and word are one link, as the outcome counts are; the number is black, the word muted.
		const running = canvas.getByRole("link", { name: "2 running" });
		await expect(running.textContent).toBe("2 running");
		const number = figureValue(canvas, "running") ?? now;
		await expect(getComputedStyle(number).color).toBe(getComputedStyle(now).color);
		await expect(getComputedStyle(number).fontWeight).toBe("600");
		await expect(getComputedStyle(running).color).not.toBe(getComputedStyle(number).color);
		// Nothing on hold: a quiet zero opens nothing.
		await expect(canvas.queryByRole("link", { name: /on hold/u })).toBeNull();
		// The oldest wait opens the review that waits, number and word as one link too.
		const oldest = canvas.getByRole("link", { name: "4 min oldest wait: open that review" });
		await expect(oldest.textContent).toBe("4 min oldest wait");
		await expect(levelsOpenedBy(oldest)).toEqual(["review:0c0c0c0c-0000-4000-8000-000000000003"]);
		const rows = rowsOf(canvas);
		await expect(rows).toHaveLength(3);
		// A small table: work, state and how long, each column lined up down the rows. No developer.
		await expect(
			within(canvas.getByRole("table", { name: "First in the queue" }))
				.getAllByRole("columnheader")
				.map((head) => head.textContent),
		).toEqual(["Work", "State", "Since / Waited"]);
		await expect(rows[0]).toHaveTextContent(/#1423.*Running3 min/u);
		await expect(rows[2]).toHaveTextContent(/#1431.*Waiting4 min/u);
		const lefts = (column: number) =>
			new Set(
				rows.map((row) => Math.round(row.children[column]?.getBoundingClientRect().left ?? 0)),
			);
		await expect(lefts(2).size).toBe(1);
		// A queued review opens its sheet over the page.
		await expect(levelsOpenedBy(canvas.getByRole("link", { name: /#1423/u }))).toEqual([
			"review:0c0c0c0c-0000-4000-8000-000000000001",
		]);
		// The link names no count: it opens reviews by status, which need not add up to the figures.
		const all = canvas.getByRole("link", { name: "See all" });
		const search = new URL(all.getAttribute("href") ?? "", "http://x").searchParams;
		await expect(search.getAll("status")).toStrictEqual(["RUNNING", "QUEUED"]);
		await expect(now.querySelector(".lucide-triangle-alert")).toBeNull();
	},
});

/**
 * Each counted figure opens the Reviews table at its own queue state and names its count, so the
 * list it opens holds as many reviews as it says (`-overview-queue-route.test.tsx` follows the links).
 * The oldest wait counts no rows and is not one of them.
 */
export const FiguresOpenTheirQueueState = meta.story({
	args: { state: { status: "ready", queue: { ...busyReviewQueue, waiting: 4, heldForBudget: 1 } } },
	play: async ({ canvas }) => {
		const figures = canvas.getByLabelText("Queue now");
		const counted = ["waiting", "running", "held"].map((key) =>
			within(
				figures.querySelector<HTMLElement>(`[data-figure="${key}"]`) ?? figures,
			).getByRole<HTMLAnchorElement>("link"),
		);
		await expect(
			counted.map((link) => `${link.textContent} -> ${new URL(link.href).searchParams.toString()}`),
		).toStrictEqual([
			"4 waiting -> queueState=WAITING",
			"2 running -> queueState=RUNNING",
			"Needs a look: 1 on hold for budget -> queueState=HELD",
		]);
	},
});

/**
 * The oldest has waited three quarters of an hour, past the overview's mark at half an hour: the
 * wait is the one thing marked, in words and an icon, without colour, since slow is not broken.
 */
export const LongWait = meta.story({
	args: {
		state: {
			status: "ready",
			queue: {
				...busyReviewQueue,
				running: 1,
				waiting: 2,
				heldForBudget: 0,
				oldestWaitingSince: minutesBefore(45),
				head: [
					reviewQueueHead.runningLong,
					{ ...reviewQueueHead.waitingLong, since: minutesBefore(45) },
					reviewQueueHead.waitingShort,
				],
			},
		},
	},
	play: async ({ canvas }) => {
		const wait = figureValue(canvas, "oldest");
		await expect(wait).toHaveTextContent("Needs a look: 45 min");
		await expect(wait?.querySelector(".lucide-triangle-alert")).not.toBeNull();
		await expect(wait?.querySelector(".text-warning, .text-destructive")).toBeNull();
		// The link's name keeps the mark its own name would hide.
		await expect(
			canvas.getByRole("link", { name: "45 min oldest wait, needs a look: open that review" }),
		).toHaveTextContent("Needs a look: 45 min oldest wait");
		await expect(canvas.queryByRole("link", { name: /^See all/u })).toBeNull();
	},
});

/**
 * A quarter of an hour is an ordinary wait on a course day, about the median: below the half hour,
 * nothing is marked.
 */
export const WaitBelowMark = meta.story({
	args: {
		state: {
			status: "ready",
			queue: {
				...busyReviewQueue,
				waiting: 2,
				heldForBudget: 0,
				oldestWaitingSince: minutesBefore(15),
			},
		},
	},
	play: async ({ canvas }) => {
		const now = canvas.getByRole("region", { name: "The queue" });
		await expect(figuresOf(canvas)).toContain("oldest wait: 15 min");
		// That review is not among the first in line, so the wait opens nothing.
		await expect(canvas.queryByRole("link", { name: /^Oldest wait/u })).toBeNull();
		await expect(now.querySelector(".lucide-triangle-alert")).toBeNull();
	},
});

/** The budget is used up or not chosen yet: the hold is marked, and its row waits last, after the work that can run. */
export const OnHold = meta.story({
	args: {
		state: {
			status: "ready",
			queue: {
				...idleReviewQueue,
				heldForBudget: 1,
				finishedLastHour: 0,
				finishedLastDay: 3,
				finishedPerHourLastDay: 0.125,
				head: [
					{
						...reviewQueueHead.waitingLong,
						heldForBudget: true,
						since: minutesBefore(42),
					},
				],
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(figureValue(canvas, "held")).toHaveTextContent("Needs a look: 1");
		// Nothing runs until an admin acts: broken, so red.
		await expect(figureValue(canvas, "held")?.querySelector(".text-destructive")).not.toBeNull();
		// The hold opens the reviews it holds; its name keeps the mark's words.
		const held = canvas.getByRole<HTMLAnchorElement>("link", {
			name: "Needs a look: 1 on hold for budget",
		});
		await expect(new URL(held.href).searchParams.get("queueState")).toBe("HELD");
		await expect(rowsOf(canvas)).toHaveLength(1);
		// A row names its work, never a person (ADR 0164).
		await expect(rowsOf(canvas)[0]).toHaveTextContent(/#1431.*On hold42 min/u);
	},
});

/** A review between attempts waits like the others, but its row says that it moved on, and how far. */
export const Continuing = meta.story({
	args: {
		state: {
			status: "ready",
			queue: {
				...idleReviewQueue,
				waiting: 1,
				head: [
					{
						...reviewQueueHead.waitingLong,
						progress: {
							practicesEnded: 76,
							practicesTotal: 200,
							continuing: true,
							stage: "CONTINUING",
						},
					},
				],
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(rowsOf(canvas)[0]).toHaveTextContent(/Continuing· 76 of 200/u);
		await expect(canvas.getByTitle("Continuing: 76 of 200 practices finished")).toBeVisible();
	},
});

/** Many in line: still three rows, and "See all" opens the rest. */
export const ManyItems = meta.story({
	args: {
		state: {
			status: "ready",
			queue: {
				...busyReviewQueue,
				running: 4,
				waiting: 37,
				oldestWaitingSince: minutesBefore(9),
				heldForBudget: 2,
				finishedLastHour: 48,
				finishedLastDay: 610,
				finishedPerHourLastDay: 610 / 24,
			},
		},
	},
	play: async ({ canvas, userEvent }) => {
		await expect(rowsOf(canvas)).toHaveLength(3);
		canvas.getByRole("link", { name: "See all" });
		// The (i) names no figure that no list opens: neither the pace nor the number of workers.
		await userEvent.click(canvas.getByRole("button", { name: "About the queue" }));
		const about = await screen.findByRole("dialog", { name: "About the queue" });
		await expect(about).toHaveTextContent("counts reviews that run now. The count opens them.");
		await expect(about).not.toHaveTextContent(/Pace|an hour|4 workers/u);
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		canvas.getByText("Loading the queue…");
	},
});

export const LoadError = meta.story({
	args: { state: { status: "error", pending: false, error: { status: 500 }, onRetry: fn() } },
	play: async ({ canvas }) => {
		canvas.getByText("We could not load the queue");
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeEnabled();
	},
});

/** At 320 px the rows truncate the work label and keep the time in view. */
export const Narrow = meta.story({
	args: { state: { status: "ready", queue: busyReviewQueue } },
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		const table = within(canvas.getByRole("table", { name: "First in the queue" }));
		const time = table.getByRole("cell", { name: "3 min" });
		await expect(time.closest("tr")).toHaveTextContent(/Running3 min$/u);
		await expectWithinViewport(time);
		await expectNoPageOverflow();
	},
});

/** The status icons and the hold's warning keep their contrast on the dark surface. */
export const Dark = meta.story({
	args: {
		state: {
			status: "ready",
			queue: { ...busyReviewQueue, heldForBudget: 1, oldestWaitingSince: minutesBefore(14) },
		},
	},
	globals: { theme: "dark" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "See all" })).toBeVisible();
	},
});

export const ServerQueue = meta.story({
	render: () => (
		<ServerReviewQueueNow
			state={{
				status: "ready",
				asOf: new Date("2026-10-20T09:30:00Z"),
				queue: {
					waiting: 12,
					running: null,
					heldForBudget: 0,
					oldestWaitingSince: new Date("2026-10-20T08:30:00Z"),
				},
			}}
		/>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Fewer than 5")).toBeVisible();
		await expect(canvas.getByText("oldest wait")).toBeVisible();
		await expect(canvas.queryByRole("link")).toBeNull();
		await expect(canvas.queryByRole("table")).toBeNull();
	},
});
