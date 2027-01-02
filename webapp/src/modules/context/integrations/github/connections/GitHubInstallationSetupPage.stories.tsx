import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow } from "@/stories/reflow";

import { GitHubInstallationSetupPage } from "./GitHubInstallationSetupPage";

const onConnect = fn();
const onRetry = fn();
const workspaces = [
	{ slug: "acme", name: "Acme" },
	{ slug: "acme-research", name: "Acme Research" },
];
const choose = { status: "choose", workspaces, connecting: false, onConnect } as const;

/**
 * Where GitHub sends a person who installed the GitHub App from GitHub. The person chooses one of the
 * workspaces that they administer, and Hephaestus asks GitHub whether they own the account.
 */
const meta = preview.meta({
	component: GitHubInstallationSetupPage,
	parameters: { layout: "fullscreen" },
	tags: ["page"],
	args: { state: choose },
});

/** Among several workspaces the person says which one. Nothing reaches the server before that. */
export const ChooseWorkspace = meta.story({
	play: async ({ canvas, userEvent }) => {
		onConnect.mockClear();
		await expect(canvas.getByRole("button", { name: "Connect" })).toBeDisabled();
		await userEvent.click(canvas.getByRole("radio", { name: "Acme Research" }));
		await userEvent.click(canvas.getByRole("button", { name: "Connect" }));
		await expect(onConnect).toHaveBeenCalledOnce();
		await expect(onConnect).toHaveBeenCalledWith("acme-research");
	},
});

/** One workspace needs no choice, so one press connects it. */
export const OneWorkspace = meta.story({
	args: { state: { ...choose, workspaces: workspaces.slice(0, 1) } },
	play: async ({ canvas, userEvent }) => {
		onConnect.mockClear();
		await expect(canvas.getByRole("radio", { name: "Acme" })).toBeChecked();
		await userEvent.click(canvas.getByRole("button", { name: "Connect" }));
		await expect(onConnect).toHaveBeenCalledOnce();
		await expect(onConnect).toHaveBeenCalledWith("acme");
	},
});

/** By keyboard: Tab to the workspaces, the arrow keys choose, Enter connects. */
export const ConnectByKeyboard = meta.story({
	play: async ({ canvas, userEvent }) => {
		onConnect.mockClear();
		await userEvent.tab();
		await expect(canvas.getByRole("radio", { name: "Acme" })).toHaveFocus();
		await userEvent.keyboard("{ArrowDown}{Enter}");
		await expect(onConnect).toHaveBeenCalledOnce();
		await expect(onConnect).toHaveBeenCalledWith("acme-research");
	},
});

/** Hephaestus asks GitHub. The choice cannot change and a second press sends nothing. */
export const Connecting = meta.story({
	args: { state: { ...choose, workspaces: workspaces.slice(0, 1), connecting: true } },
	play: async ({ canvas, userEvent }) => {
		onConnect.mockClear();
		await expect(canvas.getByRole("radio", { name: "Acme" })).toBeDisabled();
		await userEvent.click(canvas.getByRole("button", { name: "Connecting…" }));
		await expect(onConnect).not.toHaveBeenCalled();
	},
});

/** The server's reason, with the way that always works: the Integrations page of the chosen workspace. */
export const Refused = meta.story({
	args: {
		state: {
			...choose,
			workspaces: workspaces.slice(0, 1),
			error: "Sign in to Hephaestus with the GitHub account that installed the app.",
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Couldn’t connect GitHub")).toBeVisible();
		await expect(
			canvas.getByText(/Sign in to Hephaestus with the GitHub account that installed the app\./u),
		).toBeVisible();
		await expect(
			canvas.getByRole("link", { name: "connect GitHub from Integrations" }),
		).toHaveAttribute("href", "/w/acme/admin/integrations");
		await expect(canvas.getByRole("button", { name: "Connect" })).toBeEnabled();
	},
});

/** A member who administers no workspace cannot connect GitHub. The page says who can. */
export const NoWorkspace = meta.story({
	args: { state: { status: "no-workspace" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/You administer no workspace\./u)).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Create workspace" })).toHaveAttribute(
			"href",
			"/workspaces/new",
		);
		await expect(canvas.queryByRole("button", { name: "Connect" })).toBeNull();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Loading your workspaces…")).toBeVisible();
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});

export const LoadFailed = meta.story({
	args: {
		state: {
			status: "error",
			error: { status: 503, detail: "The server is not available." },
			onRetry,
			pending: false,
		},
	},
	play: async ({ canvas, userEvent }) => {
		onRetry.mockClear();
		await expect(canvas.getByText("Couldn’t load your workspaces")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(onRetry).toHaveBeenCalledOnce();
	},
});

/** Signed out, the page sends nothing and keeps GitHub's code in its address for the return. */
export const SignedOut = meta.story({
	args: { state: { status: "signed-out", onSignIn: fn() } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Sign in" })).toBeEnabled();
		await expect(canvas.queryByRole("radio")).toBeNull();
	},
});

/** The address has no code from GitHub, so there is nothing to confirm. */
export const Invalid = meta.story({
	args: { state: { status: "invalid" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("This link is incomplete")).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Go to Hephaestus" })).toHaveAttribute(
			"href",
			"/",
		);
	},
});

const LONG_NAME =
	"Department of Informatics, Chair of Applied Software Engineering, practical course on interactive learning";

export const LongNames = meta.story({
	args: {
		state: {
			...choose,
			workspaces: [
				{ slug: "long", name: LONG_NAME },
				{ slug: "unbroken", name: "Softwareentwicklungspraktikumsteilnehmerverwaltung".repeat(2) },
				...workspaces,
			],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("radio", { name: LONG_NAME })).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const OnAPhone = meta.story({
	args: {
		state: {
			...choose,
			error: "Only an owner of the GitHub account can connect its installation.",
		},
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Connect" })).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const Dark = meta.story({
	globals: { theme: "dark" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("radio", { name: "Acme" })).toBeVisible();
	},
});
