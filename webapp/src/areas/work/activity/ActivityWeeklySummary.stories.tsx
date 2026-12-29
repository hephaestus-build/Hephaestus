import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { OVERVIEW, readyOverview } from "@/stories/activity-story-data";

import { ActivityWeeklySummary } from "./ActivityWeeklySummary";

const meta = preview.meta({
	component: ActivityWeeklySummary,
	args: { state: readyOverview(OVERVIEW), providerType: "GITHUB", week: { onChange: fn() } },
});

export const Default = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		const [bar] = canvas.getAllByRole("button", { pressed: false });
		if (!bar) {
			throw new Error("Missing week");
		}
		await userEvent.click(bar);
		await expect(args.week.onChange).toHaveBeenCalledWith(
			expect.stringMatching(/^\d{4}-\d{2}-\d{2}$/u),
		);
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
});

const onRetry = fn();

export const ReadFailed = meta.story({
	args: { state: { status: "error", error: new Error("Unavailable"), pending: false, onRetry } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(onRetry).toHaveBeenCalledOnce();
	},
});
