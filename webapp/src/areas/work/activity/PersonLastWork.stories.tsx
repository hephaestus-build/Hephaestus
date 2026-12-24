import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { PEOPLE } from "@/stories/activity-story-data";
import { withProvider } from "@/stories/decorators";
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
	tags: ["autodocs"],
	args: { lastWork: pullRequest, providerType: "GITHUB" },
});

/** The title opens the work at the provider. Under it stand its place and the time. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link")).toHaveAttribute("href", pullRequest.work?.htmlUrl);
		await expect(canvas.getByRole("img", { name: "Open pull request" })).toBeVisible();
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
	decorators: [withProvider("GITLAB")],
	args: { providerType: "GITLAB" },
});

export const Dark = meta.story({ globals: { theme: "dark" } });

export const Reflow = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});
