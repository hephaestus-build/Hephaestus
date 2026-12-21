import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";

import { SuspendedWorkspaceCard } from "./SuspendedWorkspaceCard";

const meta = preview.meta({
	component: SuspendedWorkspaceCard,
	parameters: { layout: "fullscreen", chromatic: { viewports: [320, 1440] } },
	decorators: [withStandardPage],
	tags: ["autodocs"],
	args: {
		workspaceName: "Applied Software Engineering",
		github: true,
		closed: false,
		resuming: false,
		onResume: fn(),
	},
});

/** An admin reads what suspension stops and resumes the workspace. */
export const Suspended = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await expect(
			canvas.getByText("Applied Software Engineering is suspended", { exact: false }),
		).toBeVisible();
		await expect(canvas.getByText(/if an admin also suspended the workspace/iu)).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Resume workspace" }));
		await expect(args.onResume).toHaveBeenCalledOnce();
	},
});

/** The resume is under way: the button cannot send it twice. */
export const Resuming = meta.story({
	args: { resuming: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Resuming…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

/** A GitLab workspace: no provider suspends it, so the card says nothing about GitHub. */
export const GitLab = meta.story({
	args: { github: false },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText(/GitHub/u)).toBeNull();
	},
});

/** GitHub reported that the app was uninstalled. Only a new installation reopens it, so no resume is offered. */
export const Closed = meta.story({
	args: { closed: true },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("Applied Software Engineering is closed", { exact: false }),
		).toBeVisible();
		await expect(canvas.getByText(/install the app again/iu)).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Resume workspace" })).toBeNull();
	},
});

/** The server refused the resume and says why. The admin can try again. */
export const ResumeFailed = meta.story({
	args: {
		resumeError:
			"GitHub has suspended the Hephaestus app for this workspace. Unsuspend the app in the GitHub settings of the organization or account. Then resume the workspace if an admin also suspended it.",
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent(/could not resume the workspace/iu);
		await expect(canvas.getByRole("button", { name: "Resume workspace" })).toBeEnabled();
	},
});
