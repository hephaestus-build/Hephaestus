import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { story } from "#screenshot-story";
import { PageBackLink } from "@/components/patterns/details/PageBack";
import { ReviewPracticeRow } from "@/components/practice-vocabulary/ReviewPracticeRow";
import { Button } from "@/components/ui/button";
import { ItemGroup } from "@/components/ui/item";
import { minutesBefore } from "@/stories/story-clock";
import { ReviewPage } from "./ReviewPage";

const item = { ...story.work.paging, id: "219", removedAt: undefined };
const { practice, headline } = story.feedback.verify;
const ready = {
	status: "ready",
	item,
	createdAt: minutesBefore(35),
	reviewStatus: "COMPLETE",
	origin: "EVENT",
} as const;
const meta = preview.meta({
	component: ReviewPage,
	args: {
		back: (
			<PageBackLink render={<a href="/w/orbit/work/reviews" />}>
				Back to reviews of your work
			</PageBackLink>
		),
		work: <a href="/w/orbit/work/219" />,
		state: ready,
	},
	parameters: { chromatic: { viewports: [320, 390, 1440] } },
});

export const OwnResult = meta.story({
	args: {
		state: {
			...ready,
			outcomes: { met: 0, notMet: 1, couldNotDetermine: 0, doesNotApply: 0 },
		},
		practices: () => (
			<ItemGroup render={<ul />} variant="outline">
				<ReviewPracticeRow name={practice.name} version={4} state={{ outcome: "NOT_MET" }}>
					<p className="px-4 pb-3">{headline}</p>
				</ReviewPracticeRow>
			</ItemGroup>
		),
		feedback: <p>Hephaestus posted feedback on the work.</p>,
	},
});
export const WorkflowAndFeedback = meta.story({
	args: {
		practices: () => <p>Evidence from the change</p>,
		workflow: <p>The check read the pull request description.</p>,
		feedback: <p>Hephaestus posted feedback on the work.</p>,
		changes: <p>Two earlier reviews of this work</p>,
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("tab", { name: "Workflow" }));
		await expect(canvas.getByText("The check read the pull request description.")).toBeVisible();
		await userEvent.click(canvas.getByRole("tab", { name: "Feedback" }));
		await expect(canvas.getByText("Hephaestus posted feedback on the work.")).toBeVisible();
		await userEvent.click(canvas.getByRole("tab", { name: "Changes" }));
		await expect(canvas.getByText("Two earlier reviews of this work")).toBeVisible();
	},
});
export const Admin = meta.story({
	args: {
		practices: () => <p>Only Alex Rivera can read the results.</p>,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Only Alex Rivera can read the results.")).toBeVisible();
		await expect(canvas.queryByText(headline)).not.toBeInTheDocument();
	},
});
export const Running = meta.story({
	args: {
		state: { ...ready, reviewStatus: "RUNNING" },
		practices: () => <p>Waiting for results.</p>,
	},
});
export const Failed = meta.story({
	args: {
		state: { ...ready, reviewStatus: "FAILED" },
		practices: () => <p>There are no results to show.</p>,
	},
});
export const Loading = meta.story({ args: { state: { status: "loading" } } });
export const Locked = meta.story({
	args: {
		state: { status: "locked" },
		admin: <p>Confirm with your passkey to see the admin tools.</p>,
	},
});
export const Unavailable = meta.story({
	args: { state: { status: "error", error: { status: 404 }, pending: false, onRetry: fn() } },
});

const calibration = fn();
const calibrationReview = "10000000-0000-4000-8000-000000000005";
export const RunAgainWith = meta.story({
	args: {
		actions: (
			<Button
				variant="outline"
				onClick={() => {
					calibration({
						to: "/w/$workspaceSlug/practices/calibration",
						params: { workspaceSlug: "orbit" },
						search: { reviewId: calibrationReview, practiceId: "17" },
					});
				}}
			>
				Run again with …
			</Button>
		),
		practices: () => (
			<ItemGroup render={<ul />} variant="outline">
				<ReviewPracticeRow name={practice.name} version={4} state={{ outcome: "NOT_MET" }}>
					<p className="px-4 pb-3">{headline}</p>
				</ReviewPracticeRow>
			</ItemGroup>
		),
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Run again with …" }));
		await expect(calibration).toHaveBeenCalledWith(
			expect.objectContaining({ search: { reviewId: calibrationReview, practiceId: "17" } }),
		);
	},
});
