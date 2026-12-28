import { expect, fn, screen, within } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import { withStandardPage } from "@/stories/decorators";

import { LeaveWorkspaceSection } from "./LeaveWorkspaceSection";

const meta = preview.meta({
	component: LeaveWorkspaceSection,
	parameters: { layout: "fullscreen", chromatic: { viewports: [320, 1440] } },
	decorators: [withStandardPage],
	args: {
		state: {
			status: "ready",
			workspaces: [
				{ slug: "ase", name: "Applied Software Engineering" },
				{ slug: "intro-course", name: "Intro Course" },
			],
		},
		onLeave: fn(async () => undefined),
		onDismissError: fn(),
	},
});

/** The member confirms, and the section asks to leave exactly that workspace. */
export const Leave = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		// The press only opens the confirmation, so a browser assistant says what follows it.
		await expect(canvas.getByRole("button", { name: "Leave Intro Course" })).toHaveAttribute(
			"data-agent-confirm",
			"Removes you from Intro Course after you confirm.",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Leave Intro Course" }));
		const dialog = within(await screen.findByRole("alertdialog"));
		dialog.getByText("Leave Intro Course?");
		await userEvent.click(dialog.getByRole("button", { name: "Leave workspace" }));
		await expect(args.onLeave).toHaveBeenCalledWith("intro-course");
	},
});

/** A leave is under way: its row cannot start it again, and the other rows still can. */
export const Leaving = meta.story({
	args: { leavingSlug: "ase" },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("button", { name: "Leave Applied Software Engineering" }),
		).toBeDisabled();
		await expect(canvas.getByRole("button", { name: "Leave Intro Course" })).toBeEnabled();
	},
});

export const ActiveWorkspaceActions = meta.story({
	args: {
		activeWorkspaceActions: {
			slug: "intro-course",
			content: (
				<Button size="sm" variant="outline">
					Show Get started
				</Button>
			),
		},
	},
	play: async ({ canvas }) => {
		const rows = canvas.getAllByRole("listitem");
		const active = rows.find((row) => row.textContent?.includes("Intro Course"));
		const other = rows.find((row) => row.textContent?.includes("Applied Software Engineering"));
		await expect(active).toHaveTextContent("Show Get started");
		await expect(other).not.toHaveTextContent("Show Get started");
	},
});

/** The last owner cannot leave, and the confirmation stays open with the server's reason. */
export const LastOwner = meta.story({
	args: {
		leaveError:
			"Applied Software Engineering needs an owner who can sign in. Make another member who has signed in an owner first, or delete the workspace.",
		onLeave: fn(async () => {
			throw new Error("409");
		}),
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(
			canvas.getByRole("button", { name: "Leave Applied Software Engineering" }),
		);
		const dialog = within(await screen.findByRole("alertdialog"));
		await expect(dialog.getByRole("alert")).toHaveTextContent(/needs an owner/u);
		await userEvent.click(dialog.getByRole("button", { name: "Leave workspace" }));
		await expect(screen.getByRole("alertdialog")).toBeVisible();
	},
});

/** No membership: the section says so instead of an empty list. */
export const NoWorkspaces = meta.story({
	args: { state: { status: "ready", workspaces: [] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("You are not a member of a workspace.")).toBeVisible();
		await expect(canvas.queryByRole("button", { name: /^Leave/u })).toBeNull();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("button", { name: /^Leave/u })).toBeNull();
	},
});

const retry = fn();

/** The list could not be read: Retry reads it again. */
export const LoadFailed = meta.story({
	args: { state: { status: "error", error: { status: 503 }, pending: false, onRetry: retry } },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent("We could not load your workspaces.");
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(retry).toHaveBeenCalled();
	},
});
