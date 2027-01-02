import { expect, fn, screen, within } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow } from "@/stories/reflow";

import { LoginPage } from "./LoginPage";

const meta = preview.meta({
	component: LoginPage,
	tags: ["page"],
	args: {
		host: "hephaestus.example.org",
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
	parameters: { layout: "fullscreen" },
});

export const Default = meta.story({
	play: async () => {
		await expect(await screen.findByRole("button", { name: "Continue with GitHub" })).toBeEnabled();
		await expect(screen.getByRole("button", { name: "Sign in with a passkey" })).toBeEnabled();
		await expect(screen.getByRole("link", { name: /^Privacy/u })).toHaveAttribute(
			"href",
			"/privacy",
		);
		await expect(screen.getByRole("link", { name: /^Imprint/u })).toHaveAttribute(
			"href",
			"/imprint",
		);
		await expect(screen.getByRole("link", { name: /^Privacy/u })).toHaveAttribute(
			"target",
			"_blank",
		);
		// A first-contact page says that Hephaestus is software and can be wrong.
		await expect(screen.getByText(/can make mistakes/u)).toBeVisible();
	},
});
export const Cancelled = meta.story({ args: { error: "access_denied" } });
export const ProviderUnavailable = meta.story({ args: { error: "idp_unavailable" } });
export const UnknownError = meta.story({ args: { error: "unknown" } });
export const Loading = meta.story({ args: { options: { status: "loading" } } });
export const Empty = meta.story({ args: { options: { status: "ready", providers: [] } } });
export const DiscoveryFailed = meta.story({
	args: { options: { pending: false, status: "error", onRetry: fn() } },
});
export const DevelopmentSignIn = meta.story({
	args: {
		options: {
			status: "ready",
			providers: [
				{
					registrationId: "dev",
					displayName: "Development",
					providerType: "DEV",
					use: "DEV_SIGN_IN",
				},
			],
		},
	},
});

/** A provider name long enough to wrap, at the narrowest supported width. */
export const Narrow = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: expectNoPageOverflow,
	args: {
		error: "idp_unavailable",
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
});

export const Dark = meta.story({ globals: { theme: "dark" } });

const reference = "3b0c0a52-6a5d-4c56-9d0e-0a6f4f6f2f0e";

/** After the person deleted their own account: the notice stays until they leave the page. */
export const AccountErasurePending = meta.story({
	args: { notice: { needsAdmin: false, request: { reference, emailFollows: true } } },
	play: async () => {
		const notice = screen.getByRole("note");
		await expect(notice).toHaveTextContent("Your account deletion is in progress");
		await expect(notice).toHaveTextContent("We’ll email you when the erasure is complete.");
		await expect(notice).toHaveTextContent(`Request reference ${reference}`);
		await expect(within(notice).getByRole("link", { name: /^privacy notice/u })).toHaveAttribute(
			"href",
			"/privacy",
		);
		await expect(screen.getByRole("button", { name: "Continue with GitHub" })).toBeEnabled();
	},
});

export const AccountErasureNeedsAdmin = meta.story({
	args: { notice: { needsAdmin: true, request: { reference, emailFollows: true } } },
	play: async () => {
		await expect(screen.getByRole("note")).toHaveTextContent(
			"An instance admin needs to finish your account deletion",
		);
	},
});

/** The server sends no email, or the account has no verified address. */
export const AccountErasureWithoutEmail = meta.story({
	args: { notice: { needsAdmin: false, request: { reference, emailFollows: false } } },
	play: async () => {
		const notice = screen.getByRole("note");
		await expect(notice).toHaveTextContent("We can’t send you a confirmation email.");
		await expect(notice).not.toHaveTextContent("We’ll email you");
	},
});

/** The server accepted the deletion, but its answer did not reach the page with a reference. */
export const AccountErasureWithoutReference = meta.story({
	args: { notice: { needsAdmin: false } },
	play: async () => {
		const notice = screen.getByRole("note");
		await expect(notice).toHaveTextContent("Your account deletion is in progress");
		await expect(notice).not.toHaveTextContent(/reference|email/u);
	},
});

/** The reference wraps at the narrowest supported width. */
export const AccountErasureNarrow = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: { notice: { needsAdmin: true, request: { reference, emailFollows: false } } },
	play: expectNoPageOverflow,
});
