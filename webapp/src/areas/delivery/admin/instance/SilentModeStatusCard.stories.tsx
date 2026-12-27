import preview from "#.storybook/preview";

import { hoursBefore } from "@/stories/story-clock";

import { SilentModeStatusCard } from "./SilentModeStatusCard";

const meta = preview.meta({
	component: SilentModeStatusCard,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		silentMode: { etag: '"0"', engaged: false },
	},
});

export const Delivering = meta.story();

export const Engaged = meta.story({
	args: {
		silentMode: {
			etag: '"0"',
			engaged: true,
			changedAt: hoursBefore(2),
			changedByAccountId: 42,
		},
	},
});

export const Loading = meta.story({
	args: { silentMode: undefined, loading: true },
});

export const Unavailable = meta.story({
	args: { silentMode: undefined, isError: true },
});
