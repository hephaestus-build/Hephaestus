import preview from "#.storybook/preview";

import { hoursBefore } from "@/stories/story-clock";

import { SilentModeStatusCard } from "./SilentModeStatusCard";

const meta = preview.meta({
	component: SilentModeStatusCard,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		settings: { etag: '"0"', silentModeEngaged: false },
	},
});

export const Delivering = meta.story();

export const Engaged = meta.story({
	args: {
		settings: {
			etag: '"0"',
			silentModeEngaged: true,
			silentModeChangedAt: hoursBefore(2),
			silentModeChangedByAccountId: 42,
		},
	},
});

export const Loading = meta.story({
	args: { settings: undefined, isLoading: true },
});

export const Unavailable = meta.story({
	args: { settings: undefined, isError: true },
});
