import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { minutesBefore } from "@/stories/story-clock";

import { RestoreHoldBanner } from "./RestoreHoldBanner";

const meta = preview.meta({
	component: RestoreHoldBanner,
	parameters: { layout: "padded" },
	args: { heldSince: minutesBefore(12).toISOString() },
});

export const Held = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/Recovery paused reviews/u)).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Check recovery" })).toHaveAttribute(
			"href",
			"/admin/settings#held-sends",
		);
	},
});
