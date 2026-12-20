import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow, expectReachableControls } from "@/stories/reflow";

import { REVIEW_THREAD, UNAVAILABLE_REVIEW_THREAD } from "./fixtures";
import { TeamThreadHeader } from "./TeamThreadHeader";

const meta = preview.meta({
	component: TeamThreadHeader,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		thread: REVIEW_THREAD,
		teamName: "Wayfinding",
		reviewedVersionLink: <a href="#version-1" />,
	},
});

/** A review discussion names its version, opens it, and says who reads it and from when. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { name: "\u2068Journey map\u2069, version 1" }),
		).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Open the reviewed version" })).toBeVisible();
		await expect(
			canvas.getByText(
				/read this review discussion\. You see the messages from the time you joined\./u,
			),
		).toBeVisible();
	},
});

/**
 * The reviewed version is no longer available: no link and no title, and the thread says what that hides. It never
 * says why the version went: that a version was erased would tell other members that a person erased their data.
 */
export const VersionUnavailable = meta.story({
	args: { thread: UNAVAILABLE_REVIEW_THREAD },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Version 1" })).toBeVisible();
		await expect(
			canvas.getByText(
				"Evidence no longer available. The reviewed version can no longer be opened, and messages that cited it are hidden.",
			),
		).toBeVisible();
		await expect(canvas.queryByRole("link")).toBeNull();
	},
});

/** Hephaestus does not mentor the team now: one line, with no cause and no member named. */
export const MentorPaused = meta.story({
	args: { mentorPaused: true },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(
				"Hephaestus is not mentoring this team now. Reviews show their observations.",
			),
		).toBeVisible();
	},
});

export const Reflow = meta.story({
	...Default.input,
	globals: { viewport: { value: "reflow" } },
	parameters: { chromatic: { viewports: [320] } },
	play: async ({ canvas }) => {
		await expectNoPageOverflow();
		await expectReachableControls([
			canvas.getByRole("link", { name: "Open the reviewed version" }),
		]);
	},
});
