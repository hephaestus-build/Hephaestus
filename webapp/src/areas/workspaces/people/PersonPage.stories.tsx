import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { ActivityWeeklySummary } from "@/areas/work/activity/ActivityWeeklySummary";
import { ReviewAttempts, WorkReviewList } from "@/areas/work/activity/WorkReviewList";
import { ManageButton } from "@/components/patterns/page/ManagePage";
import { readyOverview, OVERVIEW } from "@/stories/activity-story-data";
import { documentAttempts, reviewedWork } from "@/stories/reviewed-work";

import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";

import { orbitPeople, orbitWork } from "@/stories/work-and-people-story-data";
import { PersonPage } from "./PersonPage";

const alex = orbitPeople[0] ?? { id: "7", name: "Alex Rivera", formerMember: false, teams: [] };
const theo = orbitPeople[1] ?? { id: "8", name: "Theo Marsh", formerMember: false, teams: [] };

const meta = preview.meta({
	component: PersonPage,
	parameters: { layout: "fullscreen" },
	decorators: [withStandardPage],
	tags: ["page"],
	args: {
		workspaceSlug: "orbit",
		state: { status: "ready", person: alex },
		own: false,
	},
});

export const WithWork = meta.story({
	args: {
		work: (
			<ul className="space-y-2">
				{orbitWork.map(({ id, work }) => (
					<li key={id}>{work?.title}</li>
				))}
			</ul>
		),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Alex Rivera" })).toBeVisible();
		await expect(canvas.getByText("Export queue depth as a metric")).toBeVisible();
		await expect(canvas.queryByRole("link", { name: "Feedback" })).toBeNull();
	},
});
export const NoWork = meta.story({ args: { state: { status: "ready", person: theo } } });
export const WorkRequiresMembership = meta.story({
	args: { state: { status: "ready", person: theo }, workRestricted: true },
});
export const FormerMember = meta.story({
	args: { state: { status: "ready", person: { ...theo, formerMember: true } } },
});
export const OwnPage = meta.story({ args: { own: true } });
export const Loading = meta.story({ args: { state: { status: "loading" } } });
export const Failed = meta.story({
	args: { state: { status: "error", error: { status: 503 }, pending: false, onRetry: fn() } },
});
export const Mobile = WithWork.extend({
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});
export const Dark = WithWork.extend({ globals: { theme: "dark" } });

export const Admin = meta.story({
	args: {
		adminActions: <ManageButton render={<a href="/w/orbit/people/7/manage" />} />,
		reviews: (
			<WorkReviewList
				staff
				state={{ status: "ready", reviews: reviewedWork }}
				history={() => (
					<ReviewAttempts
						state={{ status: "ready", reviews: documentAttempts }}
						reviewLink={(row) => <a href={`#review-${row.reviewId}`} />}
					/>
				)}
				reviewLink={(row) => <a href={`#review-${row.reviewId}`} />}
				feedbackLink={(_, id) => <a href={`#feedback-${id}`} />}
			/>
		),
		work: (
			<ActivityWeeklySummary
				providerType="GITHUB"
				state={readyOverview(OVERVIEW)}
				week={{ onChange: fn() }}
			/>
		),
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "2 reviews" }));
		await expect(canvas.getByRole("list", { name: "Reviews of this work" })).toHaveTextContent(
			"Failed",
		);
		await expect(canvas.getByRole("link", { name: "Manage" })).toHaveAttribute(
			"href",
			"/w/orbit/people/7/manage",
		);
	},
});
