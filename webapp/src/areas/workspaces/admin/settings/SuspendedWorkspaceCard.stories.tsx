import { expect, fn, screen, within } from "storybook/test";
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
		deleting: false,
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
		await expect(canvas.queryByRole("button", { name: "Erase in 30 days" })).toBeNull();
	},
});

const ownerErasure = { pending: false, onSchedule: fn(), onCancel: fn() };

/** An owner confirms that the closed workspace may be erased in 30 days. */
export const ClosedOwner = meta.story({
	args: { closed: true, erasure: ownerErasure },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Erase in 30 days" }));
		const dialog = await screen.findByRole("alertdialog");
		await expect(dialog).toHaveTextContent(/erase applied software engineering in 30 days/iu);
		await userEvent.click(within(dialog).getByRole("button", { name: "Erase in 30 days" }));
		await expect(args.erasure?.onSchedule).toHaveBeenCalledOnce();
	},
});

/** The erasure date is set. Every admin reads it; an owner can keep the workspace. */
export const ErasureDateSet = meta.story({
	args: { closed: true, eraseAfter: new Date("2027-01-20T10:00:00Z"), erasure: ownerErasure },
	play: async ({ args, canvas, userEvent }) => {
		await expect(
			canvas.getByText(/erases this workspace on or soon after 20 January 2027/iu),
		).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Keep workspace" }));
		await expect(args.erasure?.onCancel).toHaveBeenCalledOnce();
		await expect(args.erasure?.onSchedule).not.toHaveBeenCalled();
	},
});

/** An owner deleted the closed workspace before its erasure date. Nobody can stop that, so no action is offered. */
export const Deleting = meta.story({
	args: {
		closed: true,
		deleting: true,
		eraseAfter: new Date("2027-01-20T10:00:00Z"),
		erasure: ownerErasure,
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("Hephaestus is deleting Applied Software Engineering"),
		).toBeVisible();
		await expect(canvas.queryByText(/20 January 2027/u)).toBeNull();
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});

/** The change of the erasure date is under way: the button cannot send it twice. */
export const ErasurePending = meta.story({
	args: { closed: true, erasure: { ...ownerErasure, pending: true } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Erase in 30 days" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

/** The server refused the change of the erasure date and says why. */
export const ErasureFailed = meta.story({
	args: {
		closed: true,
		erasure: {
			...ownerErasure,
			error: "Only a closed workspace can be erased this way. Delete it in its settings instead.",
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent(
			/could not change the erasure date/iu,
		);
		await expect(canvas.getByRole("button", { name: "Erase in 30 days" })).toBeEnabled();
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
