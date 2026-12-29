import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { story } from "#screenshot-story";
import type { ProfileReview } from "@/api/types.gen";
import { PageBackLink } from "@/components/patterns/details/PageBack";
import { PracticeFeedbackCard } from "@/components/practice-vocabulary/PracticeFeedbackCard";
import { Button } from "@/components/ui/button";
import {
	detailResult,
	listedResult,
	metWithoutSummary,
	ownFeedback,
	reviewRef,
} from "@/stories/practice-detail-story-mock-data";
import { expectNoPageOverflow } from "@/stories/reflow";
import { minutesBefore } from "@/stories/story-clock";
import { WorkPage, WorkReviews } from "./WorkPage";
import { WorkReviewComparison } from "./WorkReviewComparison";

const item = { ...story.work.paging, id: "219", removedAt: undefined };
const reviews = [
	reviewRef("00000000-0000-4000-8000-000000000221", item, minutesBefore(35)),
	reviewRef("00000000-0000-4000-8000-000000000220", item, minutesBefore(148)),
];
const own: ProfileReview[] = reviews.map((review, index) => ({
	review,
	positionOnWork: reviews.length - index,
	totalOnWork: reviews.length,
	results: [
		{
			...listedResult(detailResult),
			item,
			reviewId: review.id,
			id: review.id.replace(/^0/u, "1"),
			practiceSlug: story.feedback.verify.practice.slug,
			practiceName: story.feedback.verify.practice.name,
			recordedAt: review.createdAt,
		},
		{
			...listedResult(metWithoutSummary),
			item,
			reviewId: review.id,
			id: review.id.replace(/^0/u, "2"),
			practiceSlug: story.feedback.tests.practice.slug,
			practiceName: story.feedback.tests.practice.name,
			outcome: index === 0 ? "MET" : "COULD_NOT_DETERMINE",
			recordedAt: review.createdAt,
		},
	],
	feedback:
		index === 0 ? [ownFeedback(story.feedback.verify.id, { deliveredAt: minutesBefore(35) })] : [],
}));
const ask = fn();
const meta = preview.meta({
	component: WorkPage,
	args: {
		state: { status: "ready", item },
		back: <PageBackLink render={<a href="/w/orbit/work" />}>Back to Work</PageBackLink>,
	},
	parameters: { chromatic: { viewports: [320, 390, 1440] } },
});
export const OwnWork = meta.story({
	args: {
		action: (
			<Button variant="outline" onClick={ask}>
				Review again
			</Button>
		),
		feedback: (
			<PracticeFeedbackCard
				card={{
					feedbackId: story.feedback.verify.id,
					headline: story.feedback.verify.headline,
					practiceName: story.feedback.verify.practice.name,
					practiceSlug: story.feedback.verify.practice.slug,
					body: "The dashboard change gives reviewers no steps to check the second page.",
					nextStep: "Describe how to open the second page and what its result should contain.",
					reviewedWork: [{ ref: item, date: minutesBefore(35), outcome: "NOT_MET" }],
					cleanWork: [],
					cleanNeeded: 3,
					condition: [],
					state: "open",
					timestamp: minutesBefore(35),
					preparedAt: minutesBefore(35),
				}}
			/>
		),
		reviews: (
			<div className="space-y-3">
				<WorkReviewComparison workspaceSlug="orbit" reviews={own} />
				<WorkReviews workspaceSlug="orbit" reviews={reviews} own={own} />
			</div>
		),
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Review again" }));
		await expect(ask).toHaveBeenCalledOnce();
		await expect(canvas.getByText("Now met")).toBeVisible();
		for (const link of canvas.getAllByRole("link", { name: /Complete/u })) {
			await expect(link).toHaveAttribute("href", expect.stringContaining("mine=true"));
		}
		await expect(canvas.getByText("GitHub")).toBeVisible();
		await expect(canvas.getByText(story.feedback.verify.headline)).toBeVisible();
	},
});
export const Colleague = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Page the dashboard query" })).toBeVisible();
		await expect(canvas.queryByRole("heading", { name: "Your feedback" })).not.toBeInTheDocument();
	},
});
export const Admin = meta.story({
	args: {
		metadata: <p>Only Alex Rivera can read their feedback.</p>,
		reviews: <WorkReviews workspaceSlug="orbit" reviews={reviews} own={[]} />,
		history: <p>Pull request opened</p>,
	},
});
export const Loading = meta.story({ args: { state: { status: "loading" } } });
export const Unavailable = meta.story({
	args: { state: { status: "error", error: { status: 404 }, pending: false, onRetry: fn() } },
});

export const DocumentOnPhone = meta.story({
	args: {
		state: {
			status: "ready",
			item: {
				id: "823",
				title: "Handling customer data",
				label: "Handling customer data",
				provider: "OUTLINE",
				kind: "docs.document",
				container: "Policies",
			},
		},
		reviews: <p>No reviews yet.</p>,
	},
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Outline")).toBeVisible();
		await expect(canvas.getByText("Document")).toBeVisible();
		await expectNoPageOverflow();
	},
});
