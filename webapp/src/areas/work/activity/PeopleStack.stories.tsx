import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { ada, approvedPullRequest, gitLabUser } from "@/stories/activity-story-data";
import { PeopleStack } from "./PeopleStack";

const meta = preview.meta({
	component: PeopleStack,
	parameters: { layout: "centered" },
	args: { people: approvedPullRequest.reviewers ?? [] },
});
export const Reviewers = meta.story({});
export const SharedLogin = meta.story({
	args: {
		people: [
			{ user: ada, state: "REQUESTED" },
			{ user: gitLabUser({ ...ada, id: 11 }), state: "APPROVED" },
		],
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("img", { name: /Ada Lovelace.*GitHub.*review requested/u }),
		).toBeVisible();
		await expect(
			canvas.getByRole("img", { name: /Ada Lovelace.*GitLab.*gitlab.example.com.*approved/u }),
		).toBeVisible();
	},
});
export const Empty = meta.story({ args: { people: [] } });
