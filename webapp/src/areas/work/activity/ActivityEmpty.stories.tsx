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
	args: { syncing: true, peopleTitle: "No one named in this range" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No one named in this range")).toBeVisible();
		await expect(canvas.getByText(/A sync is still running/u)).toBeVisible();
	},
});

export const Unavailable = meta.story({ args: { absent: "unavailable" } });
