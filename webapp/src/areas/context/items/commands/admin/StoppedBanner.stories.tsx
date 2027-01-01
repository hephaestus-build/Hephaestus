import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { minutesBefore } from "@/stories/story-clock";

import { StoppedBanner } from "./StoppedBanner";

const meta = preview.meta({
	component: StoppedBanner,
	parameters: { layout: "padded" },
	args: { stoppedAt: minutesBefore(12) },
});

export const Stopped = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/no reviews run and nothing is sent/u)).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Manage operating mode" })).toHaveAttribute(
			"href",
			"/admin/settings#silent-mode",
		);
	},
});
