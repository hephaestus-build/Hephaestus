import type { StoryContext } from "@storybook/react-vite";
import { expect, fn, screen, within } from "storybook/test";
import preview from "#.storybook/preview";

import type { ReviewSummary } from "@/api/types.gen";
import { ReviewDayTable } from "@/modules/reviews/history/lists/ReviewDayTable";
import { expectNoPageOverflow } from "@/stories/reflow";

import { UTC_DAY_TITLE, WITHHELD_CONTENT } from "@/domain/reviews/review-content-state";
import { formatCalendarDate, formatUtcShortDay } from "@/lib/dates";

import { reviews, utcDayOf, withheldReview } from "@/mocks/fixtures/review-records";
import { REQUEST_BLOCKED } from "@/modules/reviews/requests/RequestReviewAction";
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
const partial = review("dddddddd-9999-9999-9999-999999999999");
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
	args: { workspaceSlug: "demo", review: completed },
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

export const Complete = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Complete").parentElement).toHaveAttribute("title", "Complete");
		await expect(canvas.queryByRole("button", { name: "Complete" })).not.toBeInTheDocument();
		await expect(canvas.queryByRole("link", { name: /^#1423/u })).not.toBeInTheDocument();
		canvas.getByText("Event");
		await expect(canvas.queryByText("Failed")).toBeNull();
		await expect(
			canvas.getByRole("link", { name: /^Open review of Hephaestus#1423,/u }),
		).toHaveAttribute("href", `/w/demo/reviews/${completed.id}?view=workspace`);
	},
});

/** A withheld review reveals neither the work nor its checks. */
export const BoardReview = meta.story({
	args: { review: withheldReview(completed, "HIDDEN") },
	play: async ({ canvas }) => {
		canvas.getByText(WITHHELD_CONTENT.HIDDEN);
		await expect(canvas.queryByText(/^#1423/u)).toBeNull();
		// Its time is its UTC day (ADR 0125 decision 14): the date, with no clock time.
		const day = utcDayOf(completed.createdAt);
		canvas.getByRole("link", {
			name: `Open review of Work unavailable, ${formatCalendarDate(day)}`,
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
	args: { request: { onRequest: requestReview } },
	play: async ({ canvas, userEvent }) => {
		requestReview.mockClear();
		await userEvent.click(canvas.getByRole("button", { name: /^Actions for review of /u }));
		await userEvent.click(
			within(await screen.findByRole("menu")).getByRole("menuitem", { name: /^Request review/u }),
		);
		await expect(requestReview).toHaveBeenCalledOnce();
	},
});

export const RequestBlockedWhileRunning = meta.story({
	args: {
		review: running,
		request: { blocked: REQUEST_BLOCKED.active },
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /^Actions for review of /u }));
		const item = within(await screen.findByRole("menu")).getByRole("menuitem", {
			name: /^Request review/u,
		});
		await expect(item).toHaveAttribute("aria-disabled", "true");
		await expect(item).toHaveAccessibleDescription(REQUEST_BLOCKED.active);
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
		await expect(canvas.getByText("76 of 200 parts finished")).toBeVisible();
		canvas.getByText("Continuing");
	},
});

export const AConversation = meta.story({
	args: { review: conversation },
	play: async ({ canvas }) => {
		canvas.getByRole("link", { name: /^Open review of #engineering,/u });
	},
});

export const StillRunning = meta.story({
	args: { review: running },
	play: async ({ canvas }) => {
		canvas.getByText("Running");
	},
});

export const Failed = meta.story({
	args: { review: failed },
	play: async ({ canvas }) => {
		await expect(canvas.getAllByText("Failed")).toHaveLength(2);
	},
});

export const Partial = meta.story({
	args: { review: partial },
	play: async ({ canvas }) => {
		await expect(canvas.getAllByText("Partial")).toHaveLength(2);
		// The badge explains itself to a keyboard as well, its stop reason after its sentence.
		await expect(canvas.getByRole("button", { name: "Partial" })).toHaveAccessibleDescription(
			"Its checks cover only the work it reached. The review’s budget was used up.",
		);
	},
});

async function expectMenuAfterLink({ canvas }: Pick<StoryContext, "canvas">) {
	const link = canvas
		.getByRole("link", { name: /^Open review of Hephaestus#1423,/u })
		.getBoundingClientRect();
	const menu = canvas
		.getByRole("button", { name: /^Actions for review of Hephaestus#1423,/u })
		.getBoundingClientRect();
	await expect(menu.left).toBeGreaterThanOrEqual(link.right);
	await expect(menu.top).toBeLessThan(link.bottom);
	await expect(menu.bottom).toBeGreaterThan(link.top);
}

/** Stacked on a phone, the row's menu stands at the end of the line of the link that opens it. */
export const Narrow = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async (context) => {
		await expectNoPageOverflow();
		await expectMenuAfterLink(context);
	},
});

/** The widest table that still stacks its rows, such as in a wide panel. */
export const StackedAtItsWidest = meta.story({
	parameters: { frameClassName: "w-167.5" },
	play: expectMenuAfterLink,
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
		await expect(
			canvas.getByRole("button", { name: "Complete, feedback not written" }),
		).toBeVisible();
		await expectNoPageOverflow();
	},
});
