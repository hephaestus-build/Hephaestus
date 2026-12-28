import { expect, fn, screen, within } from "storybook/test";
import preview from "#.storybook/preview";

import type { MentoringComment, MentoringDeliverySummary } from "@/api/types.gen";
import { InlineLink } from "@/components/ui/inline-link";
import { withStandardPage } from "@/stories/decorators";
import { daysBefore } from "@/stories/story-clock";

import { MentoringFeedbackPage } from "./MentoringFeedbackPage";

const comment: MentoringComment = {
	id: "8448c76b-3ebd-46c1-8ea4-b5ebbe9709b1",
	reviewId: "1193d09f-e7ea-4a05-a3e0-e3b91cfb6290",
	item: { id: "219", label: "#219", kind: "scm.pull_request", title: "Page the dashboard query" },
	feedbackId: "a1bdeaea-1c43-4653-9eb3-10a37b0be456",
	attemptedAt: daysBefore(8),
	state: "FAILED",
};
const ready = {
	status: "ready" as const,
	rows: [comment],
	hasMore: false,
	isLoadingMore: false,
	onLoadMore: fn(),
};
const summary: MentoringDeliverySummary = {
	postedByDay: [],
	publicOutcomes: [],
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
			{ stage: "WITHHELD", pieces: 5 },
		],
		withholdingReasons: [],
	},
	openFailures: [],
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
			settings: {
				defaultFeedbackMode: "AUTOMATIC",
				defaultFeedbackModeOverride: "AUTOMATIC",
				workCopyEnabled: true,
			},
			pending: false,
			onChange: fn(),
		},
		summary: { status: "ready", summary },
		comments: { ...ready, rows: [{ ...comment, state: "POSTED", postedAt: daysBefore(1) }] },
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
				...summary,
				openFailures: [
					{
						reason: "DELIVERY_FAILED",
						description: "GitHub refused the connection",
						count: 1,
						oldestFailure: daysBefore(8),
					},
				],
			},
		},
		comments: ready,
	},
	globals: { theme: "dark" },
	play: async ({ canvas, args, userEvent }) => {
		await expect(canvas.getByRole("link", { name: "Open integrations" })).toBeVisible();
		await userEvent.click(canvas.getByRole("radio", { name: "To check (1)" }));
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

export const LegacyWorkspaceDefault = meta.story({
	args: {
		defaults: {
			status: "ready",
			settings: {
				defaultFeedbackMode: "ON_REQUEST",
				defaultFeedbackModeOverride: "ON_REQUEST",
				workCopyEnabled: false,
			},
			pending: false,
			onChange: fn(),
		},
	},
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Change the workspace default" }));
		await expect(canvas.getByText(/saved Only when asked mode/u)).toBeVisible();
		const modes = within(canvas.getByRole("radiogroup", { name: "Workspace feedback mode" }));
		await expect(modes.getAllByRole("radio")).toHaveLength(2);
		await userEvent.click(modes.getByRole("radio", { name: "Automatic" }));
		const dialog = within(await screen.findByRole("alertdialog"));
		await userEvent.click(dialog.getByRole("button", { name: "Cancel" }));
		if (args.defaults.status === "ready") {
			await expect(args.defaults.onChange).not.toHaveBeenCalled();
		}
	},
});

export const NoFeedbackForDocuments = meta.story({
	args: {
		publicDelivery: false,
		privateDelivery: false,
		workLimits: <p>Documents get review results. Hephaestus sends no feedback for them.</p>,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/Documents get review results/u)).toBeVisible();
		await expect(canvas.queryByRole("heading", { name: "Comments on the work" })).toBeNull();
		await expect(canvas.queryByRole("button", { name: "Stop sending feedback" })).toBeNull();
	},
});
