import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import type { ReviewFeedback } from "@/api/types.gen";
import { InlineLink } from "@/components/ui/inline-link";
import { withStandardPage } from "@/stories/decorators";
import { daysBefore } from "@/stories/story-clock";

import { MentoringFeedbackPage } from "./MentoringFeedbackPage";

const comment: ReviewFeedback = {
	id: "8448c76b-3ebd-46c1-8ea4-b5ebbe9709b1",
	reviewId: "1193d09f-e7ea-4a05-a3e0-e3b91cfb6290",
	item: { id: "219", label: "#219", kind: "scm.pull_request", title: "Page the dashboard query" },
	bodyPreview: "Reviewers cannot see how to check your change",
	bodyTruncated: false,
	copyCounts: { planned: 0, writeStarted: 0, posted: 0, failed: 1, withheld: 0, retracted: 0 },
	createdAt: daysBefore(8),
	deliveredAt: null,
	destination: "ON_WORK",
	location: "GITHUB",
	person: null,
	replacesId: null,
	resultCount: 1,
	state: "FAILED",
	stopReason: null,
	textHidden: false,
	unverifiedHistory: false,
	withdrawn: false,
};
const ready = {
	status: "ready" as const,
	rows: [comment],
	hasMore: false,
	isLoadingMore: false,
	onLoadMore: fn(),
};
const meta = preview.meta({
	component: MentoringFeedbackPage,
	decorators: [withStandardPage],
	parameters: { layout: "fullscreen", chromatic: { viewports: [390, 1440] } },
	tags: ["page"],
	args: {
		sending: { status: "ready", deliveryStatus: "ACTIVE" },
		defaults: {
			status: "ready",
			settings: { defaultFeedbackMode: "AUTOMATIC", workCopyEnabled: true },
			editDefault: <InlineLink href="#default">Change the workspace default</InlineLink>,
		},
		summary: {
			status: "ready",
			summary: {
				from: daysBefore(7),
				to: daysBefore(0),
				sent: 7,
				withheld: null,
				openFailures: [],
			},
		},
		comments: { ...ready, rows: [{ ...comment, state: "DELIVERED", deliveredAt: daysBefore(1) }] },
		failedOnly: false,
		pending: false,
		onSetSending: fn(),
		onChooseFailed: fn(),
		repairFor: () => <InlineLink href="#integrations">Open integrations</InlineLink>,
		rowTitle: (row) => <InlineLink href="#review">{row.item?.title}</InlineLink>,
		rowStatus: (row) => (row.state === "FAILED" ? "Failed" : "Posted"),
		rowActions: () => null,
	},
});

export const Sending = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Stop sending feedback" }));
		await expect(args.onSetSending).toHaveBeenLastCalledWith("PAUSED");
		await expect(canvas.getByRole("link", { name: "Page the dashboard query" })).toBeVisible();
	},
});

export const Stopped = meta.story({
	args: { sending: { status: "ready", deliveryStatus: "PAUSED" } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Start again" }));
		await expect(args.onSetSending).toHaveBeenLastCalledWith("ACTIVE");
	},
});

export const RefusedConnection = meta.story({
	args: {
		summary: {
			status: "ready",
			summary: {
				from: daysBefore(7),
				to: daysBefore(0),
				sent: 7,
				withheld: null,
				openFailures: [
					{ reason: "DELIVERY_FAILED", description: "GitHub refused the connection", count: 1 },
				],
			},
		},
		comments: ready,
	},
	globals: { theme: "dark" },
	play: async ({ canvas, args, userEvent }) => {
		await expect(canvas.getByRole("link", { name: "Open integrations" })).toBeVisible();
		await userEvent.click(canvas.getByRole("radio", { name: "Failed (1)" }));
		await expect(args.onChooseFailed).toHaveBeenLastCalledWith(true);
	},
});

export const NoComments = meta.story({ args: { comments: { ...ready, rows: [] } } });

export const Loading = meta.story({
	args: {
		sending: { status: "loading" },
		defaults: { status: "loading" },
		summary: { status: "loading" },
		comments: { status: "loading" },
	},
});

export const ErrorState = meta.story({
	args: {
		comments: { status: "error", error: { status: 500 }, onRetry: fn(), pending: false },
	},
});
