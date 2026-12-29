import type { StoryContext } from "@storybook/react-vite";
import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import type { ReviewSummary } from "@/api/types.gen";
import { ReviewDayTable } from "@/areas/reviews/practice-trace/ReviewDayTable";
import { expectNoPageOverflow } from "@/stories/reflow";
import { levelsOpenedBy } from "@/test/detail-stack";

import { UTC_DAY_TITLE, WITHHELD_CONTENT } from "@/areas/reviews/vocabulary/review-content-state";
import { formatCalendarDate, formatUtcShortDay } from "@/lib/dates";

import { reviews, utcDayOf, withheldReview } from "./fixtures";
import { REQUEST_BLOCKED } from "./RequestReviewAction";
import {
	REVIEW_SUMMARY_COLUMNS,
	ReviewSummaryRow,
	type ReviewSummaryRowProps,
} from "./ReviewSummaryRow";

function review(id: string): ReviewSummary {
	const found = reviews.find((candidate) => candidate.id === id);
	if (!found) {
		throw new Error(`No review ${id} in the fixture`);
	}
	return found;
}

const completed = review("11111111-1111-1111-1111-111111111111");
const conversation = review("33333333-3333-3333-3333-333333333333");
const running = review("aaaaaaaa-8888-8888-8888-888888888888");
const failed = review("bbbbbbbb-8888-8888-8888-888888888888");
const scan = review("dddddddd-9999-9999-9999-999999999999");
const requested: ReviewSummary = {
	...completed,
	id: "11111111-2222-2222-2222-222222222222",
	origin: "REQUEST",
	startedBy: null,
};
const requestReview = fn();

const meta = preview.meta({
	component: ReviewSummaryRow,
	parameters: { layout: "padded", chromatic: { viewports: [320, 1440] } },
	args: { review: completed, workspaceSlug: "orbit" },
	decorators: [
		(Story, { args, parameters }: StoryContext<ReviewSummaryRowProps>) => (
			<div
				className={typeof parameters.frameClassName === "string" ? parameters.frameClassName : ""}
			>
				<ReviewDayTable
					aria-label="Practice reviews, newest first"
					timeLabel="Created"
					columns={REVIEW_SUMMARY_COLUMNS}
					reviews={[args.review]}
					dateOf={(entry) => entry.createdAt}
					reviewKey={(entry) => entry.id}
					renderRow={() => <Story />}
					empty={null}
				/>
			</div>
		),
	],
});

export const OutsideWorkspace = meta.story({
	args: { traceInDrawer: true },
	play: async ({ canvas }) => {
		await expect(levelsOpenedBy(canvas.getByRole("link", { name: /^Trace review/u }))).toEqual([
			`trace:review:${completed.id}`,
		]);
	},
});
export const Personal = meta.story({
	args: { review: { ...completed, audience: "PERSONAL" } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("link", { name: /^Trace review/u })).toBeNull();
		await expect(canvas.queryByRole("list", { name: "Results by outcome" })).toBeNull();
	},
});
export const Complete = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Complete").parentElement).toHaveAttribute("title", "Complete");
		await expect(canvas.queryByRole("button", { name: "Complete" })).not.toBeInTheDocument();
		await expect(canvas.queryByRole("link", { name: /^#1423/u })).not.toBeInTheDocument();
		canvas.getByText("Event");
		await expect(canvas.getByText(/^Duration /u)).toBeVisible();
		await expect(canvas.queryByText("Failed")).toBeNull();
		await expect(canvas.getByRole("link", { name: /^(?!Trace ).*#1423,/u })).toHaveAttribute(
			"href",
			`/w/orbit/reviews/${completed.id}`,
		);
		await expect(canvas.getByRole("link", { name: /^Trace review of #1423,/u })).toHaveAttribute(
			"href",
			`/w/orbit/reviews/${completed.id}?view=trace`,
		);
		canvas.getByRole("columnheader", { name: "Results" });
		canvas.getByRole("columnheader", { name: "Feedback" });
		const results = canvas.getByRole("list", { name: "Results by outcome" });
		const feedback = canvas.getByRole("list", { name: "Feedback by delivery" });
		await expect(within(results).getAllByRole("link")[0]).toHaveAttribute(
			"href",
			expect.stringContaining(`reviewId=${completed.id}`),
		);
		await expect(within(feedback).getAllByRole("link")[0]).toHaveAttribute(
			"href",
			expect.stringContaining("/feedback?"),
		);
	},
});

/** A board review names the kind of work only, and shows none of its observations. */
export const BoardReview = meta.story({
	args: { review: withheldReview(completed, "HIDDEN") },
	play: async ({ canvas }) => {
		canvas.getByText(WITHHELD_CONTENT.HIDDEN);
		await expect(canvas.queryByText(/^#1423/u)).toBeNull();
		// Its time is its UTC day (ADR 0125 decision 14): the date, with no clock time.
		const day = utcDayOf(completed.createdAt);
		canvas.getByRole("link", {
			name: new RegExp(`^Captured board, ${formatCalendarDate(day)}$`, "u"),
		});
		await expect(canvas.getByTitle(UTC_DAY_TITLE)).toHaveTextContent(formatUtcShortDay(day));
	},
});

/** A review of a submitted version that ended names no cause and shows no evidence. */
export const EvidenceNoLongerAvailable = meta.story({
	args: { review: withheldReview(completed, "UNAVAILABLE") },
	play: async ({ canvas }) => {
		canvas.getByText(WITHHELD_CONTENT.UNAVAILABLE);
		await expect(canvas.queryByText(WITHHELD_CONTENT.HIDDEN)).toBeNull();
		await expect(canvas.queryByText(/^#1423/u)).toBeNull();
	},
});

/** A requested review names its origin, never who asked: a staff list names nobody (ADR 0125). */
export const Requested = meta.story({
	args: { review: requested },
	play: async ({ canvas }) => {
		canvas.getByText("Requested");
		await expect(canvas.queryByText("Grace Hopper")).toBeNull();
		await expect(canvas.queryByRole("img", { name: /Grace/u })).toBeNull();
	},
});

/** A scheduled review names its origin, not a person. */
export const Scheduled = meta.story({
	args: { review: { ...completed, origin: "SCHEDULE" } },
	play: async ({ canvas }) => {
		canvas.getByText("Scheduled");
		await expect(canvas.queryByText("Grace Hopper")).toBeNull();
	},
});

export const RequestAnotherReview = meta.story({
	args: { request: { work: "pull request #1423", onRequest: requestReview } },
	play: async ({ canvas, userEvent }) => {
		requestReview.mockClear();
		await userEvent.click(
			canvas.getByRole("button", { name: "Request review of pull request #1423" }),
		);
		await expect(requestReview).toHaveBeenCalledOnce();
	},
});

export const RequestBlockedWhileRunning = meta.story({
	args: {
		review: running,
		request: { work: "pull request #1436", blocked: REQUEST_BLOCKED.active },
	},
	play: async ({ canvas, userEvent }) => {
		const button = canvas.getByRole("button", { name: "Request review of pull request #1436" });
		await expect(button).toHaveAttribute("aria-disabled", "true");
		await userEvent.hover(button);
		await waitFor(async () => expect(screen.getByText(REQUEST_BLOCKED.active)).toBeVisible());
	},
});

/** Between two attempts on a slow provider: the row says it moved on, and how far. */
export const Continuing = meta.story({
	args: {
		review: {
			...running,
			status: "QUEUED",
			progress: {
				practicesEnded: 76,
				practicesTotal: 200,
				continuing: true,
				stage: "CONTINUING",
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("76 of 200 practices finished")).toBeVisible();
		canvas.getByRole("button", { name: "Continuing" });
	},
});

export const AConversation = meta.story({
	args: { review: conversation },
	play: async ({ canvas }) => {
		canvas.getByRole("link", { name: /^(?!Trace ).*#engineering,/u });
	},
});

export const StillRunning = meta.story({
	args: { review: running },
	play: async ({ canvas }) => {
		canvas.getByRole("button", { name: "Running" });
		await expect(canvas.getByText(/^Elapsed /u)).toBeVisible();
	},
});

export const Failed = meta.story({
	args: { review: failed },
	play: async ({ canvas }) => {
		await expect(canvas.getAllByText("Failed")).toHaveLength(2);
	},
});

export const PartialScan = meta.story({
	args: { review: scan },
	play: async ({ canvas }) => {
		await expect(canvas.getAllByText("Partial")).toHaveLength(2);
		// The badge explains itself to a keyboard as well, its stop reason after its sentence.
		await expect(canvas.getByRole("button", { name: "Partial" })).toHaveAccessibleDescription(
			"Its results cover only the work it reached. The review’s budget was used up.",
		);
	},
});

async function expectCompactRow({ canvas }: Pick<StoryContext, "canvas">) {
	const link = canvas.getByRole("link", { name: /^(?!Trace ).*#1423,/u });
	await expect(link).toHaveTextContent(completed.item.title ?? completed.item.label);
	await expect(canvas.getByRole("button", { name: /^Track review of #1423,/u })).toBeVisible();
	await expect(canvas.queryByText("Open review")).toBeNull();
}

export const Narrow = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async (context) => {
		await expectNoPageOverflow();
		await expectCompactRow(context);
	},
});

/** The widest table that still stacks its rows, such as in a wide panel. */
export const StackedAtItsWidest = meta.story({
	parameters: { frameClassName: "w-167.5" },
	play: expectCompactRow,
});

export const OpenInThePanel = meta.story({
	args: { open: true },
	play: async ({ canvas }) => {
		const row = canvas.getByRole("row", { name: /#1423/u });
		await expect(row).toHaveAttribute("data-state", "open");
	},
});

export const FeedbackNotWritten = meta.story({
	args: { review: { ...completed, feedbackAfterReview: { work: "NOT_WRITTEN" } } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Couldn’t write its comment on the work.")).toBeVisible();
		await expectNoPageOverflow();
	},
});
