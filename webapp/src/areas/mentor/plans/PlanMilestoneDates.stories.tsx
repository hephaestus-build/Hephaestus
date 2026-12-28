import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { inStoryYear } from "@/stories/story-clock";

import { PlanMilestoneDates } from "./PlanMilestoneDates";

const meta = preview.meta({
	component: PlanMilestoneDates,
	args: {
		milestone: { planDate: "2027-01-22", date: "2027-01-25", daysLater: 3 },
		range: { start: "2027-01-18", end: "2027-02-02" },
		timeZone: "Europe/Berlin",
		today: inStoryYear("01-20T12:00"),
	},
});

export const Moved = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("22 January 2027")).toBeVisible();
		await expect(canvas.getByText("25 January 2027 · three days later")).toBeVisible();
	},
});

export const DoneOnPhone = meta.story({
	globals: { viewport: { value: "phone390" } },
	args: {
		milestone: {
			planDate: "2027-01-22",
			date: "2027-01-22",
			daysLater: 0,
			doneAt: inStoryYear("01-20T12:00"),
		},
		range: undefined,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Marked done")).toBeVisible();
	},
});
