import { fn } from "storybook/test";
import type { FeedbackFlagActionProps } from "@/components/practice-vocabulary/FeedbackFlagAction";
import { daysBefore } from "@/stories/story-clock";

export const flagReaders = [
	{ id: "14", name: "Alex Reader", self: false },
	{ id: "25", name: "Morgan Reader", self: false },
];

export const openFlag = {
	open: true,
	preview: { status: "ready", readers: flagReaders },
	onOpenChange: fn(),
	onSend: fn(),
	onWithdraw: fn(),
} satisfies FeedbackFlagActionProps;

export const flagReadersLoading = {
	...openFlag,
	preview: { status: "loading" },
} satisfies FeedbackFlagActionProps;
export const flagReadersError = {
	...openFlag,
	preview: { status: "error", retry: fn() },
} satisfies FeedbackFlagActionProps;
export const noFlagReaders = {
	...openFlag,
	preview: { status: "ready", readers: [] },
} satisfies FeedbackFlagActionProps;
export const flagSent = {
	...openFlag,
	open: false,
	current: {
		readers: ["Alex Reader", "Morgan Reader"],
		note: "This points to the helper in the older version.",
		flaggedAt: daysBefore(1),
	},
} satisfies FeedbackFlagActionProps;
