import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { ActivityEmpty } from "./ActivityEmpty";

const meta = preview.meta({
	component: ActivityEmpty,
	parameters: { layout: "centered" },
	args: { syncing: false },
});

export const QuietPeriod = meta.story({});
export const Syncing = meta.story({
	args: { syncing: true, peopleTitle: "No one named in this period" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No one named in this period")).toBeVisible();
		await expect(canvas.getByText(/A sync is still running/u)).toBeVisible();
	},
});

/** The route cannot tell who the person is. The level says what every other level says then. */
export const Unavailable = meta.story({
	args: { absent: "unavailable" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Person unavailable")).toBeVisible();
	},
});
