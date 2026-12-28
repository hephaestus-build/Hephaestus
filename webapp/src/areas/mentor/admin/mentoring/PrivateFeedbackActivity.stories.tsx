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
				{ stage: "WITHHELD", pieces: 7 },
			],
			withholdingReasons: [],
		},
		previous: {
			from: daysBefore(14),
			to: daysBefore(7),
			stages: [
				{ stage: "PREPARED", pieces: 17 },
				{ stage: "SENT", pieces: 12 },
				{ stage: "WITHHELD" },
			],
			withholdingReasons: [],
		},
	},
});

export const TwoWeeks = meta.story({
	play: async ({ canvas }) => {
		const table = within(
			canvas.getByRole("table", { name: "Private feedback across two complete weeks" }),
		);
		const sent = within(table.getByRole("row", { name: /Sent 14 12/u }));
		await expect(sent.getByRole("cell", { name: "14" })).toBeVisible();
		const withheld = within(table.getByRole("row", { name: /^Withheld or failed/u }));
		await expect(withheld.getByText("Count withheld")).toBeInTheDocument();
	},
});
