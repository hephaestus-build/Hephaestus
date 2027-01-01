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
		permission: { status: "ready", reviewsEnabled: true, enabled: false },
		onChange: fn(),
		latest: { status: "ready" },
	},
});

export const AllowComments = meta.story({
	args: { permission: { status: "ready", reviewsEnabled: false, enabled: false } },
	play: async ({ canvas, args }) => {
		await expect(
			canvas.getByRole("group", { name: "May Hephaestus comment in these repositories?" }),
		).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Yes, allow comments" }));
		await expect(args.onChange).toHaveBeenCalledTimes(1);
		await expect(args.onChange).toHaveBeenCalledWith(true);
	},
});
export const PrivateFeedback = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: { permission: { status: "ready", reviewsEnabled: false, enabled: false } },
	play: async ({ canvas, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: "No, keep feedback private" }));
		await expect(args.onChange).toHaveBeenCalledTimes(1);
		await expect(args.onChange).toHaveBeenCalledWith(false);
		await expectNoPageOverflow();
	},
});
export const TurningOn = meta.story({
	args: {
		permission: { status: "ready", reviewsEnabled: false, enabled: false },
		saving: "private",
	},
	play: async ({ canvas, args }) => {
		await expect(canvas.getByRole("button", { name: "Yes, allow comments" })).toBeDisabled();
		await userEvent.click(canvas.getByRole("button", { name: "Turning on Reviews…" }));
		await expect(args.onChange).not.toHaveBeenCalled();
	},
});
export const ReadyToRead = meta.story({
	play: async ({ args, canvas }) => {
		await expect(canvas.getByText("Hephaestus can read these repositories.")).toBeVisible();
		await expect(canvas.getByText("No pull request is available to show.")).toBeVisible();
		const toggle = canvas.getByRole("switch", {
			name: "May Hephaestus comment in these repositories?",
		});
		await expect(toggle).not.toBeChecked();
		await expect(toggle).toHaveAccessibleDescription(/reply, react, and edit its own comments/u);
		await userEvent.click(toggle);
		await expect(args.onChange).toHaveBeenCalledWith(true);
		await expect(toggle).not.toBeChecked();
	},
});

export const TurnOff = meta.story({
	args: {
		permission: { status: "ready", reviewsEnabled: true, enabled: true },
		latest: {
			status: "ready",
			change: { ...change, status: "COMPLETE", explanation: "Hephaestus posted a comment." },
		},
	},
	play: async ({ args, canvas }) => {
		await expect(canvas.getByRole("link", { name: change.title })).toHaveAttribute(
			"href",
			change.url,
		);
		await expect(canvas.getByText("Complete")).toBeVisible();
		await expect(canvas.getByText("Hephaestus posted a comment.")).toBeVisible();
		const toggle = canvas.getByRole("switch");
		await expect(toggle).toBeChecked();
		await userEvent.click(toggle);
		await expect(args.onChange).toHaveBeenCalledWith(false);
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
		await expect(
			canvas.getByRole("switch", { name: "May Hephaestus comment in these projects?" }),
		).toBeVisible();
		await expect(canvas.getByText(/No practice applies/u)).toBeVisible();
		await expect(canvas.queryByRole("link")).not.toBeInTheDocument();
	},
});
export const ChooseRepositories = meta.story({
	args: { reading: "empty" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Choose repositories to review.")).toBeVisible();
		await expect(canvas.queryByRole("switch")).not.toBeInTheDocument();
	},
});
export const FirstSync = meta.story({ args: { reading: "waiting" } });
export const NoSelectionLeft = meta.story({
	args: { reading: "empty", permission: { status: "ready", reviewsEnabled: true, enabled: true } },
	play: async ({ canvas, args }) => {
		await userEvent.click(canvas.getByRole("switch"));
		await expect(args.onChange).toHaveBeenCalledWith(false);
	},
});
export const Loading = meta.story({
	args: { reading: "loading", permission: { status: "loading" }, latest: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("switch")).not.toBeInTheDocument();
		await expect(
			canvas.queryByText("Hephaestus can read these repositories."),
		).not.toBeInTheDocument();
	},
});
/**
 * A problem of the connection stops the sync. The line says what Reviews wait for, and a switch
 * that is off cannot be turned on until the connection syncs again.
 */
export const SyncStopped = meta.story({
	args: {
		reading: "stopped",
		permission: { status: "ready", reviewsEnabled: true, enabled: false },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Reviews wait until the connection syncs again.")).toBeVisible();
		await expect(canvas.getByRole("switch")).toBeDisabled();
	},
});
export const Saving = meta.story({
	args: { saving: "allow" },
	play: async ({ canvas, args }) => {
		const toggle = canvas.getByRole("switch");
		await userEvent.click(toggle);
		await expect(args.onChange).not.toHaveBeenCalled();
		await expect(toggle).not.toBeChecked();
	},
});
const retryPermission = fn();
export const PermissionUnavailable = meta.story({
	args: {
		permission: {
			status: "error",
			error: new Error("503"),
			pending: false,
			onRetry: retryPermission,
		},
		latest: { status: "ready", change: { ...change, status: "RUNNING" } },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Running")).toBeVisible();
		await expect(canvas.queryByRole("switch")).not.toBeInTheDocument();
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(retryPermission).toHaveBeenCalledOnce();
	},
});
export const LatestUnavailable = meta.story({
	args: {
		reading: "unavailable",
		permission: { status: "ready", reviewsEnabled: true, enabled: true },
		latest: { status: "error", error: new Error("503"), pending: false, onRetry: fn() },
	},
	play: async ({ canvas, args }) => {
		await expect(canvas.queryByText(/is available to show/u)).not.toBeInTheDocument();
		await userEvent.click(canvas.getByRole("switch"));
		await expect(args.onChange).toHaveBeenCalledWith(false);
	},
});

export const OutlinePermission = meta.story({
	args: {
		source: "Outline",
		permission: { status: "ready", reviewsEnabled: false, enabled: false },
	},
	play: async ({ canvas, args }) => {
		await expect(
			canvas.getByRole("group", { name: "May Hephaestus comment in these collections?" }),
		).toBeVisible();
		await expect(canvas.getByText(/resolve and reopen threads it started/u)).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Yes, allow comments" }));
		await expect(args.onChange).toHaveBeenCalledWith(true);
	},
});
export const OutlineReviews = meta.story({
	args: {
		source: "Outline",
		permission: { status: "ready", reviewsEnabled: true, enabled: true },
		latest: {
			status: "ready",
			change: { title: "Queue limits", seenAt: change.seenAt, status: "COMPLETE" },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/Last document seen/u)).toBeVisible();
		await expect(canvas.getByRole("switch")).toHaveAccessibleDescription(
			/resolve and reopen threads it started/u,
		);
	},
});

/** Figma: Hephaestus comments only in the files that everyone in the workspace can see. */
export const FigmaPermission = meta.story({
	args: {
		source: "Figma",
		permission: { status: "ready", reviewsEnabled: false, enabled: false },
	},
	play: async ({ canvas, args }) => {
		await expect(
			canvas.getByRole("group", { name: "May Hephaestus comment in these files?" }),
		).toBeVisible();
		await expect(
			canvas.getByText(/in the files that everyone in this workspace can see/u),
		).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "No, keep feedback private" }));
		await expect(args.onChange).toHaveBeenCalledWith(false);
	},
});
export const FigmaReviews = meta.story({
	args: {
		source: "Figma",
		permission: { status: "ready", reviewsEnabled: true, enabled: true },
		latest: {
			status: "ready",
			change: { title: "Payment", seenAt: change.seenAt, status: "COMPLETE" },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/Last design seen/u)).toBeVisible();
		await expect(canvas.getByRole("switch")).toHaveAccessibleDescription(
			/It posts a correction as a reply/u,
		);
	},
});
