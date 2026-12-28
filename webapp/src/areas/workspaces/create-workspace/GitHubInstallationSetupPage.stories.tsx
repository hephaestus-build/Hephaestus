import { expect, fn, userEvent } from "storybook/test";
import preview from "#.storybook/preview";

import { GitHubInstallationSetupPage } from "./GitHubInstallationSetupPage";

const meta = preview.meta({
	component: GitHubInstallationSetupPage,
	parameters: { layout: "fullscreen" },
	tags: ["page"],
	args: { state: { status: "confirm", onConfirm: fn() } },
});

/** Nothing reaches the server until the person continues. */
export const Confirm = meta.story({
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Confirm installation" }));
		if (args.state.status === "confirm") {
			await expect(args.state.onConfirm).toHaveBeenCalledOnce();
		}
	},
});

/** The check runs. The installer cannot start a second check. */
export const Pending = meta.story({
	args: { state: { status: "pending" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Checking…")).toBeVisible();
		// A status, not a button: nothing to press while the check runs.
		await expect(canvas.queryByRole("button", { name: "Checking…" })).toBeNull();
	},
});

/** GitHub's code works once. Show the reason for the error without offering a second check. */
export const Failed = meta.story({
	args: {
		state: {
			status: "error",
			message: "Sign in to Hephaestus with the GitHub account that installed the app.",
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { name: "Couldn’t confirm the installation" }),
		).toBeVisible();
		await expect(canvas.getByRole("alert")).toHaveTextContent(
			"Sign in to Hephaestus with the GitHub account that installed the app.",
		);
		await expect(canvas.queryByRole("button", { name: "Confirm installation" })).toBeNull();
		await expect(canvas.getByRole("link", { name: "Go to Hephaestus" })).toHaveAttribute(
			"href",
			"/",
		);
	},
});

/** Never a silent nothing: the installer learns who decides next. */
export const AwaitingApproval = meta.story({
	args: { state: { status: "awaiting-approval", canApprove: false } },
	play: async ({ canvas }) => {
		canvas.getByRole("heading", { name: "Pending instance admin approval" });
		canvas.getByText("Hephaestus can use this installation once an instance admin approves it.");
		await expect(canvas.queryByRole("link", { name: "Review installations" })).toBeNull();
	},
});

/** An instance admin goes on to the list where they adopt the installation. */
export const AwaitingApprovalForAnAdmin = meta.story({
	args: { state: { status: "awaiting-approval", canApprove: true } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Review installations" })).toHaveAttribute(
			"href",
			"/admin/workspaces/access",
		);
	},
});

/** A declined installation says so, instead of telling the installer it still waits. */
export const Declined = meta.story({
	args: { state: { status: "declined", canApprove: false } },
	play: async ({ canvas }) => {
		canvas.getByText("Installation declined");
		await expect(canvas.queryByText(/once an instance admin approves it/u)).toBeNull();
	},
});

/** The installation's workspace is not named to someone who is not its member. */
export const DeclinedForAnAdmin = meta.story({
	args: { state: { status: "declined", canApprove: true } },
});

export const ReadyElsewhere = meta.story({
	args: { state: { status: "ready-elsewhere" } },
	play: async ({ canvas }) => {
		canvas.getByText("This installation already has a workspace");
		await expect(canvas.getByRole("link", { name: "Go to Hephaestus" })).toHaveAttribute(
			"href",
			"/",
		);
	},
});

/** The wait ends by itself, and the page says how long it can take. */
export const SettingUp = meta.story({
	args: { state: { status: "setting-up" } },
	play: async ({ canvas }) => {
		canvas.getByText("Setting up your workspace");
		canvas.getByText(/Your workspace will appear in the sidebar.*about 20 minutes/u);
	},
});

/** Nobody can adopt the installation yet, so there is no link to the list of installations. */
export const WaitingForDeletion = meta.story({
	args: { state: { status: "waiting-for-deletion" } },
	play: async ({ canvas }) => {
		canvas.getByText("Workspace deletion in progress");
		await expect(canvas.queryByRole("link", { name: "Review installations" })).toBeNull();
	},
});

/** Signed out, the page cannot know whether this installation needs an approval, so it gives the rule. */
export const SignedOut = meta.story({
	args: { state: { status: "signed-out", requiresApproval: true, onSignIn: fn() } },
	play: async ({ canvas }) => {
		canvas.getByRole("heading", { name: "Sign in to check the installation" });
		canvas.getByText(/New installations require instance admin approval.*usually isn’t needed/u);
		await expect(canvas.queryByRole("button", { name: "Confirm installation" })).toBeNull();
		await expect(canvas.getByRole("button", { name: "Sign in" })).toBeEnabled();
	},
});

/** Where everyone may create workspaces, the page does not speak of an approval. */
export const SignedOutSelfService = meta.story({
	args: { state: { status: "signed-out", requiresApproval: false, onSignIn: fn() } },
	play: async ({ canvas }) => {
		canvas.getByText("Hephaestus sets up the workspace for this installation.");
		await expect(canvas.queryByText(/instance admin approval/u)).toBeNull();
	},
});

export const Invalid = meta.story({
	args: { state: { status: "invalid" } },
	play: async ({ canvas }) => {
		canvas.getByText("This link is incomplete");
		await expect(canvas.getByRole("link", { name: "Go to Hephaestus" })).toHaveAttribute(
			"href",
			"/",
		);
	},
});
