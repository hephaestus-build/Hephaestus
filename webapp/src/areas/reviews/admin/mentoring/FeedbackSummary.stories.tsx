import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import {
	deliveredCounts,
	readyReviewOverview,
	quietPracticeReviewOverview,
	reviewOverviewScope,
	withheldByReasonCounts,
} from "@/areas/reviews/admin/practice-reviews/fixtures";
import { PracticeReviewsLayout } from "@/areas/reviews/admin/practice-reviews/PracticeReviewsLayout";
import { toUtcDayParam } from "@/lib/date-range-search";
import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";
import { daysBefore } from "@/stories/story-clock";
import { FeedbackSummary } from "./FeedbackSummary";
import { weeks } from "./mentoring-fixtures";

const recentWeeks = weeks.map((row) => {
	const date = daysBefore(row.week === "2026-10-12" ? 22 : 2);
	date.setUTCDate(date.getUTCDate() - ((date.getUTCDay() + 6) % 7));
	return { ...row, week: toUtcDayParam(date) };
});
const meta = preview.meta({
	component: FeedbackSummary,
	parameters: {
		layout: "fullscreen",
		router: { initialUrl: "/w/demo/admin/practices/reviews/feedback" },
	},
	decorators: [withStandardPage],
	args: {
		workspaceSlug: "demo",
		previous: { status: "none" },
		scope: reviewOverviewScope,
		range: "30d",
		onRangeChange: fn(),
		overview: readyReviewOverview(),
		delivered: { status: "ready", counts: deliveredCounts, stale: false },
		withheld: { status: "ready", counts: withheldByReasonCounts, stale: false },
		activity: { status: "ready", weeks: recentWeeks },
		search: { from: reviewOverviewScope.from, to: reviewOverviewScope.to, utcDates: true },
	},
	render: (args) => (
		<PracticeReviewsLayout workspaceSlug={args.workspaceSlug} entry="sent-feedback">
			<FeedbackSummary {...args} />
		</PracticeReviewsLayout>
	),
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("table", { name: "Feedback by practice" })).toHaveTextContent(
			"Explain the change",
		);
		await expectNoPageOverflow();
	},
});
export const Narrow = meta.story({ ...Default.input, globals: { viewport: { value: "reflow" } } });
export const Empty = meta.story({
	args: {
		overview: readyReviewOverview(quietPracticeReviewOverview),
		delivered: { status: "ready", counts: { byLocation: [], partlyDelivered: 0 }, stale: false },
		withheld: { status: "ready", counts: [], stale: false },
		activity: { status: "ready", weeks: [] },
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("table", { name: "Feedback by practice" })).toBeNull();
		await expectNoPageOverflow();
	},
});
export const Loading = meta.story({
	args: {
		overview: { status: "loading" },
		delivered: { status: "loading" },
		withheld: { status: "loading" },
		activity: { status: "loading" },
	},
});
export const ErrorState = meta.story({
	args: { overview: { status: "error", error: { status: 500 }, pending: false, onRetry: fn() } },
});
