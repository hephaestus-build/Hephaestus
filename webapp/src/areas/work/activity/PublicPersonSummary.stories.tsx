import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { PEOPLE, spanOf } from "@/stories/activity-story-data";
import { withStandardPage } from "@/stories/decorators";
import { DEFAULT_ACTIVITY_PRESET } from "./activity-period";
import { PublicPersonSummary } from "./PublicPersonSummary";

const [first] = PEOPLE;
if (!first) {
	throw new Error("Missing activity fixture");
}
const row = { counts: first.counts, weeks: first.weeks };
const meta = preview.meta({
	component: PublicPersonSummary,
	parameters: { layout: "fullscreen" },
	decorators: [withStandardPage],
	args: { row, stale: false, span: spanOf(DEFAULT_ACTIVITY_PRESET) },
});

export const Default = meta.story({});
export const Updating = meta.story({ args: { stale: true } });
export const NoWeeks = meta.story({
	args: {
		row: {
			counts: {
				activeWeeks: 0,
				contributions: 0,
				issuesOpened: 0,
				peopleHelped: 0,
				pullRequestsMerged: 0,
				pullRequestsOpened: 0,
				pullRequestsReviewed: 0,
			},
			weeks: [],
		},
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.queryByRole("link")).not.toBeInTheDocument();
		await userEvent.click(canvas.getByRole("button", { name: "Show weekly contributions" }));
		await expect(canvas.getByText("No weekly activity in this range.")).toBeVisible();
	},
});
