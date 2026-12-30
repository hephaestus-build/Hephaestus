import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { PEOPLE, gitLabMergeRequest, lastWorkOn } from "@/stories/activity-story-data";
import { expectNoPageOverflow } from "@/stories/reflow";
import { daysBefore } from "@/stories/story-clock";

import { PersonLastWork } from "./PersonLastWork";

function lastWorkOf(login: string) {
	const lastWork = PEOPLE.find(({ person }) => person.login === login)?.lastWork;
	if (lastWork === undefined) {
		throw new Error(`The story data has no last work of ${login}`);
	}
	return lastWork;
}

const pullRequest = lastWorkOf("bob");

const meta = preview.meta({
	component: PersonLastWork,
	parameters: { layout: "centered" },
	args: { lastWork: pullRequest },
});

/** The title opens the work at the provider. Under it stand its place and the time. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link")).toHaveAttribute(
			"href",
			"https://github.com/hephaestus-build/Hephaestus/pull/2301",
		);
		await expect(canvas.getByRole("link", { name: /#2301.*Pull request.*Open/u })).toBeVisible();
	},
});

export const Issue = meta.story({ args: { lastWork: lastWorkOf("chen") } });

/** The provider no longer has the work: there is nothing to open, and the time stays. */
export const Gone = meta.story({
	args: { lastWork: { occurredAt: daysBefore(2) } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("link")).not.toBeInTheDocument();
		await expect(canvas.getByText(/ago$/u)).toBeVisible();
	},
});

export const GitLab = meta.story({
	args: { lastWork: lastWorkOn(gitLabMergeRequest, daysBefore(2)) },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: /!42.*aet\/pipelines/u })).toHaveAttribute(
			"href",
			"https://gitlab.example.com/aet/pipelines/-/merge_requests/42",
		);
	},
});

export const Dark = meta.story({ globals: { theme: "dark" } });

export const Reflow = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});
