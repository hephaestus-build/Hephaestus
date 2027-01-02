import { expect, fn, userEvent } from "storybook/test";
import preview from "#.storybook/preview";
import { expectNoPageOverflow } from "@/stories/reflow";
import { minutesBefore } from "@/stories/story-clock";
import { ConnectionReviews } from "./ConnectionReviews";

const change = {
	title: "Keep a draft when the connection drops",
	seenAt: minutesBefore(4),
	url: "https://github.com/acme/editor/pull/42",
};
const meta = preview.meta({
	component: ConnectionReviews,
	parameters: { layout: "padded" },
	args: {
		source: "GitHub",
		reading: "ready",
		reviewsEnabled: true,
		onTurnOn: fn(),
		latest: { status: "ready" },
	},
});

export const ReviewsOff = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: { reviewsEnabled: false },
	play: async ({ canvas, args }) => {
		await expect(canvas.getByText("Reviews are off in this workspace.")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Turn on Reviews" }));
		await expect(args.onTurnOn).toHaveBeenCalledOnce();
		await expectNoPageOverflow();
	},
});
export const TurningOn = meta.story({
	args: { reviewsEnabled: false, turningOn: true },
	play: async ({ canvas, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Turning on Reviews…" }));
		await expect(args.onTurnOn).not.toHaveBeenCalled();
	},
});
export const ReadyToRead = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Hephaestus can read these repositories.")).toBeVisible();
		await expect(canvas.getByText("No pull request is available to show.")).toBeVisible();
		await expect(canvas.queryByRole("button")).not.toBeInTheDocument();
	},
});
export const Commented = meta.story({
	args: {
		latest: {
			status: "ready",
			change: { ...change, status: "COMPLETE", explanation: "Hephaestus posted a comment." },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: change.title })).toHaveAttribute(
			"href",
			change.url,
		);
		await expect(canvas.getByText("Complete")).toBeVisible();
		await expect(canvas.getByText("Hephaestus posted a comment.")).toBeVisible();
	},
});
export const NoComment = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: {
		latest: {
			status: "ready",
			change: {
				...change,
				status: "COMPLETE",
				explanation: "Hephaestus could not comment in this repository.",
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("Hephaestus could not comment in this repository."),
		).toBeVisible();
		await expect(canvas.queryByText(/posted a comment/u)).not.toBeInTheDocument();
		await expectNoPageOverflow();
	},
});
export const NoMatch = meta.story({
	args: {
		source: "GitLab",
		latest: {
			status: "ready",
			change: {
				title: "Show a warning before removing a project",
				seenAt: change.seenAt,
				explanation: "No practice applies to this merge request.",
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/No practice applies/u)).toBeVisible();
		await expect(canvas.queryByRole("link")).not.toBeInTheDocument();
	},
});
export const ChooseRepositories = meta.story({
	args: { reading: "empty", reviewsEnabled: false },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Choose repositories to review.")).toBeVisible();
		await expect(canvas.queryByRole("button")).not.toBeInTheDocument();
	},
});
export const FirstSync = meta.story({ args: { reading: "waiting" } });
export const Loading = meta.story({
	args: { reading: "loading", latest: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(
			canvas.queryByText("Hephaestus can read these repositories."),
		).not.toBeInTheDocument();
	},
});
/** A problem of the connection stops the sync. The line says what Reviews wait for. */
export const SyncStopped = meta.story({
	args: { reading: "stopped" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Reviews wait until the connection syncs again.")).toBeVisible();
	},
});
export const Running = meta.story({
	args: { latest: { status: "ready", change: { ...change, status: "RUNNING" } } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Running")).toBeVisible();
	},
});
const retryLatest = fn();
export const LatestUnavailable = meta.story({
	args: {
		reading: "unavailable",
		latest: { status: "error", error: new Error("503"), pending: false, onRetry: retryLatest },
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByText(/is available to show/u)).not.toBeInTheDocument();
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(retryLatest).toHaveBeenCalledOnce();
	},
});

export const OutlineReviews = meta.story({
	args: {
		source: "Outline",
		latest: {
			status: "ready",
			change: { title: "Queue limits", seenAt: change.seenAt, status: "COMPLETE" },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Hephaestus can read these collections.")).toBeVisible();
		await expect(canvas.getByText(/Last document seen/u)).toBeVisible();
	},
});
export const FigmaReviews = meta.story({
	args: {
		source: "Figma",
		latest: {
			status: "ready",
			change: { title: "Payment", seenAt: change.seenAt, status: "COMPLETE" },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Hephaestus can read these files.")).toBeVisible();
		await expect(canvas.getByText(/Last design seen/u)).toBeVisible();
	},
});
