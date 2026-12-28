import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";

import { daysBefore } from "@/stories/story-clock";
import { PrivateFeedbackActivity } from "./PrivateFeedbackActivity";

const meta = preview.meta({
	component: PrivateFeedbackActivity,
	parameters: { chromatic: { viewports: [390, 1280] } },
	args: {
		current: {
			from: daysBefore(7),
			to: daysBefore(0),
			stages: [
				{ stage: "PREPARED", pieces: 21 },
				{ stage: "SENT", pieces: 14 },
				{ stage: "WITHHELD" },
			],
			withholdingReasons: [],
		},
	},
});

export const LatestCompleteWeek = meta.story({
	play: async ({ canvas }) => {
		const table = within(
			canvas.getByRole("table", { name: "Private feedback in the last complete week" }),
		);
		const sent = within(table.getByRole("row", { name: /Sent 14/u }));
		await expect(sent.getByRole("cell", { name: "14" })).toBeVisible();
		await expect(table.queryByRole("row", { name: /^Withheld or failed/u })).toBeNull();
		await expect(
			canvas.getByText("Some counts are withheld to protect small groups."),
		).toBeVisible();
	},
});

export const CountsWithheld = meta.story({
	args: {
		current: {
			from: daysBefore(7),
			to: daysBefore(0),
			stages: [{ stage: "PREPARED" }, { stage: "SENT" }, { stage: "WITHHELD" }],
			withholdingReasons: [],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Counts are withheld to protect small groups.")).toBeVisible();
		await expect(canvas.queryByRole("table")).toBeNull();
	},
});
