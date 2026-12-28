import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import type { PracticeStandingResult } from "@/api/types.gen";
import { focusedChanges } from "@/stories/practice-detail-story-mock-data";
import { pullRequest } from "@/stories/practice-profile-story-mock-data";

import { PracticeReviewExamples } from "./PracticeStandingList";

const strength = {
	deliveredFeedback: null,
	item: pullRequest(902),
	origin: "EVENT",
	outcome: "MET",
	resultId: "ef3ae0f8-d65e-44de-84b3-f126678e1067",
	severity: null,
	title: "The change has one purpose",
} satisfies PracticeStandingResult;
const concern = {
	...strength,
	item: pullRequest(936),
	outcome: "NOT_MET",
	resultId: "ef3ae0f8-d65e-44de-84b3-f126678e1068",
	title: "Split the rename from the behavior change",
} satisfies PracticeStandingResult;

const meta = preview.meta({
	component: PracticeReviewExamples,
	args: {
		practices: [{ ...focusedChanges, strengths: [strength], toWorkOn: [concern] }],
		onOpen: fn(),
	},
});

export const RecentExamples = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByRole("heading", { name: "What went well" })).toBeVisible();
		await expect(canvas.getByRole("heading", { name: "What to work on" })).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: concern.title }));
		await expect(args.onOpen).toHaveBeenCalledWith(focusedChanges.slug, concern.resultId);
	},
});

export const NoExamples = meta.story({
	args: { practices: [focusedChanges] },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("heading", { name: "Examples from reviews" })).toBeNull();
	},
});
