import { expect, fn, screen, userEvent } from "storybook/test";
import preview from "#.storybook/preview";

import { SignInButtons } from "./SignInButtons";

const meta = preview.meta({
	component: SignInButtons,
	args: {
		passkey: { status: "ready", onSignIn: fn() },
		onSignIn: fn(),
		onDevSignIn: fn(async () => undefined),
		options: {
			status: "ready",
			providers: [
				{ registrationId: "github", displayName: "GitHub", providerType: "GITHUB", use: "SIGN_IN" },
				{ registrationId: "gitlab", displayName: "GitLab", providerType: "GITLAB", use: "SIGN_IN" },
			],
		},
	},
	parameters: { layout: "centered" },
});

export const Figma = meta.story({
	args: {
		options: {
			status: "ready",
			providers: [
				{ registrationId: "figma", providerType: "FIGMA", use: "SIGN_IN", displayName: "Figma" },
			],
		},
	},
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Continue with Figma" }));
		await expect(args.onSignIn).toHaveBeenCalledWith("figma");
	},
});

export const Default = meta.story({
	// What happens on a press is the route's contract, asserted in `-login-route.test.tsx`.
	play: async () => {
		await expect(await screen.findByRole("button", { name: "Continue with GitHub" })).toBeEnabled();
		await expect(screen.getByRole("button", { name: "Continue with GitLab" })).toBeEnabled();
	},
});

/**
 * Discovery also advertises providers that can only be linked to a session that already exists. An
 * OAuth button for one of them leads to a path that cannot authenticate anybody.
 */
export const LinkOnlyProvidersHidden = meta.story({
	args: {
		options: {
			status: "ready",
			providers: [
				{ registrationId: "github", displayName: "GitHub", providerType: "GITHUB", use: "SIGN_IN" },
				{ registrationId: "slack", displayName: "Slack", providerType: "SLACK", use: "LINK_ONLY" },
				{
					registrationId: "outline",
					displayName: "Outline",
					providerType: "OUTLINE",
					use: "LINK_ONLY",
				},
			],
		},
	},
	play: async () => {
		await screen.findByRole("button", { name: "Continue with GitHub" });
		await expect(screen.queryByRole("button", { name: /slack|outline/iu })).toBeNull();
	},
});

/** The server advertises the `dev` provider outside production only; the form sits beside the others. */
export const WithDevSignIn = meta.story({
	args: {
		options: {
			status: "ready",
			providers: [
				{ registrationId: "github", displayName: "GitHub", providerType: "GITHUB", use: "SIGN_IN" },
				{
					registrationId: "dev",
					displayName: "Dev sign-in",
					providerType: "DEV",
					use: "DEV_SIGN_IN",
				},
			],
		},
	},
	play: async () => {
		await expect(await screen.findByRole("button", { name: "Continue with GitHub" })).toBeEnabled();
		await expect(screen.getByRole("button", { name: "Continue as dev admin" })).toBeEnabled();
	},
});

export const Loading = meta.story({
	args: { options: { status: "loading" } },
	parameters: { layout: "padded" },
	render: (args) => (
		<div className="mx-auto max-w-sm">
			<SignInButtons {...args} />
		</div>
	),
	play: async ({ canvas, canvasElement }) => {
		await expect(await canvas.findByText("Loading sign-in options…")).toHaveAttribute(
			"role",
			"status",
		);
		const options = canvasElement.querySelectorAll('[data-slot="skeleton"]');
		await expect(options).toHaveLength(2);
		for (const option of options) {
			await expect(option.getBoundingClientRect().width).toBeGreaterThan(0);
		}
	},
});

/** A connected provider may be unavailable while a registered passkey still works. */
export const Empty = meta.story({
	args: { options: { status: "ready", providers: [] } },
	play: async () => {
		await expect(
			await screen.findByRole("button", { name: "Sign in with a passkey" }),
		).toBeEnabled();
	},
});

export const DiscoveryFailed = meta.story({
	args: { options: { pending: false, status: "error", onRetry: fn() } },
	play: async ({ args }) => {
		if (args.options.status !== "error") {
			throw new Error("story misconfigured");
		}
		await expect(screen.getByRole("button", { name: "Sign in with a passkey" })).toBeEnabled();
		await userEvent.click(await screen.findByRole("button", { name: "Retry" }));
		await expect(args.options.onRetry).toHaveBeenCalled();
		await expect(screen.queryByRole("button", { name: /continue with/iu })).toBeNull();
	},
});

export const RetryPending = meta.story({
	args: { options: { status: "error", onRetry: fn(), pending: true } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Retrying…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

/** A provider name long enough to wrap; the button grows rather than clipping it. */
export const LongProviderName = meta.story({
	args: {
		options: {
			status: "ready",
			providers: [
				{
					registrationId: "university-gitlab",
					displayName: "Technical University of Munich — Research GitLab",
					providerType: "GITLAB",
					use: "SIGN_IN",
				},
			],
		},
	},
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
});

/**
 * An operator names an OpenID Connect provider, so the button reads "Continue with" that name. A
 * person who already signs in another way is told to connect it in Settings: a new sign-in through
 * it creates a new account, and accounts are never joined by email.
 */
export const SingleSignOn = meta.story({
	args: {
		options: {
			status: "ready",
			providers: [
				{ registrationId: "github", displayName: "GitHub", providerType: "GITHUB", use: "SIGN_IN" },
				{
					registrationId: "school",
					displayName: "School Login",
					providerType: "OIDC",
					use: "SIGN_IN",
					baseUrl: "https://login.school.test/realms/students",
				},
			],
		},
	},
	play: async () => {
		await expect(
			await screen.findByRole("button", { name: "Continue with School Login" }),
		).toBeEnabled();
		await expect(
			screen.getByText(
				"Already use Hephaestus? Sign in as before, then connect School Login in Settings.",
			),
		).toBeVisible();
	},
});

export const PasskeysUnsupported = meta.story({
	args: { passkey: { status: "unsupported" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("This browser doesn’t support passkeys.")).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Sign in with a passkey" })).toBeNull();
	},
});

export const PasskeyPending = meta.story({
	args: { passkey: { status: "pending", onSignIn: fn() } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Signing in…" })).toHaveAttribute(
			"aria-busy",
			"true",
		);
	},
});

/** The route also returns to this state after a canceled browser prompt. */
export const PasskeyReady = meta.story({
	play: async ({ args, canvas }) => {
		if (args.passkey.status !== "ready") {
			throw new Error("Expected a ready passkey");
		}
		const button = canvas.getByRole("button", { name: "Sign in with a passkey" });
		await userEvent.click(button);
		await expect(args.passkey.onSignIn).toHaveBeenCalledOnce();
		await expect(canvas.getByRole("alert")).toBeEmptyDOMElement();
		await expect(button).toBeEnabled();
	},
});

export const PasskeyRefused = meta.story({
	args: { passkey: { status: "refused", onSignIn: fn() } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Couldn’t sign in with a passkey")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Continue with GitHub" })).toBeEnabled();
	},
});

export const PasskeyConnectionFailed = meta.story({
	args: { passkey: { status: "unavailable", onSignIn: fn() } },
	play: async ({ args, canvas }) => {
		if (args.passkey.status !== "unavailable") {
			throw new Error("Expected a connection failure");
		}
		await expect(canvas.getByText("Couldn’t reach Hephaestus")).toBeVisible();
		await expect(canvas.getByText("Check your connection, then reload the page.")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Sign in with a passkey" }));
		await expect(args.passkey.onSignIn).toHaveBeenCalledOnce();
	},
});
