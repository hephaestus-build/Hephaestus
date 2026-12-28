import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { story } from "#screenshot-story";
import { PageBackLink } from "@/components/patterns/details/PageBack";
import { PracticeFeedbackCard } from "@/components/practice-vocabulary/PracticeFeedbackCard";
import { Button } from "@/components/ui/button";
import { minutesBefore } from "@/stories/story-clock";
import { WorkPage } from "./WorkPage";

const item = { ...story.work.paging, id: "219", removedAt: undefined };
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
		reviews: <a href="/w/orbit/reviews/review-paging">Completed review</a>,
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Review again" }));
		await expect(ask).toHaveBeenCalledOnce();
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
		reviews: <p>Completed review</p>,
		history: <p>Pull request opened</p>,
	},
});
export const Loading = meta.story({ args: { state: { status: "loading" } } });
export const Unavailable = meta.story({
	args: { state: { status: "error", error: { status: 404 }, pending: false, onRetry: fn() } },
});
