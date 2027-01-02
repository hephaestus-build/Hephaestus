import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow } from "@/stories/reflow";

import { GitLabSetupSkeleton } from "./GitLabSetupSkeleton";

/**
 * What the GitLab setup shows while the server of the instance is read: the outline of the first
 * step, so the level does not jump on arrival. It shows nothing for the first second.
 */
const meta = preview.meta({
	component: GitLabSetupSkeleton,
	parameters: { layout: "padded" },
});

/** Past the one second it waits for. */
const SHOWN = { timeout: 3000 };

/** The first step: progress, the token field and its button. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("Loading the GitLab setup…", undefined, SHOWN)).toHaveRole(
			"status",
		);
	},
});

export const Dark = meta.story({
	...Default.input,
	globals: { theme: "dark" },
});

/** In a 320 px window no outline pushes the page wider than the window. */
export const OnAPhone = meta.story({
	...Default.input,
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await canvas.findByText("Loading the GitLab setup…", undefined, SHOWN);
		await expectNoPageOverflow();
	},
});
