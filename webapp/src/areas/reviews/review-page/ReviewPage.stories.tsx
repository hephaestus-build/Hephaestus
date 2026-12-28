import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { story } from "@/../e2e/screenshots/story";
import { PageBackLink } from "@/components/patterns/details/PageBack";
import { ReviewPracticeRow } from "@/components/practice-vocabulary/ReviewPracticeRow";
import { ItemGroup } from "@/components/ui/item";
import { minutesBefore } from "@/stories/story-clock";
import { ReviewPage } from "./ReviewPage";
import { ReviewRunTrace } from "./ReviewRunTrace";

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
			practices: (
				<ItemGroup render={<ul />} variant="outline">
					<ReviewPracticeRow name={practice.name} version={4} state={{ outcome: "NOT_MET" }}>
						<p className="px-4 pb-3">{headline}</p>
					</ReviewPracticeRow>
				</ItemGroup>
			),
			feedback: <p>Hephaestus posted feedback on the work.</p>,
		},
	},
});
export const Admin = meta.story({
	args: {
		state: {
			...ready,
			practices: <p>Only the person can read the results.</p>,
			feedback: <p>Feedback finished</p>,
		},
		admin: <ReviewRunTrace phases={[]} elapsed="32 s" cost="$0.02" />,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Feedback finished")).toBeVisible();
		await expect(canvas.queryByText(headline)).not.toBeInTheDocument();
	},
});
export const Running = meta.story({
	args: { state: { ...ready, reviewStatus: "RUNNING", practices: <p>Waiting for results.</p> } },
});
export const Failed = meta.story({
	args: {
		state: { ...ready, reviewStatus: "FAILED", practices: <p>There are no results to show.</p> },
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
