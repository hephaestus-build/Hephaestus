import { expect, fn, screen } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow } from "@/stories/reflow";

import { LoginPage } from "./LoginPage";

const meta = preview.meta({
	component: LoginPage,
	tags: ["page"],
	args: {
		host: "hephaestus.example.org",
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
		await expect(screen.getByText(/answers can be wrong/u)).toBeVisible();
		await expect(screen.getByRole("link", { name: /Who can see what/u })).toHaveAttribute(
			"href",
			expect.stringMatching(/\/user\/privacy#who-can-see-what$/u),
		);
	},
});
/** After the person deleted their own account: the notice stays until they leave the page. */
export const AccountDeleted = meta.story({
	args: { notice: "account-deleted" },
	play: async () => {
		const notice = await screen.findByRole("note");
		await expect(notice).toHaveTextContent("Your account is deleted");
		await expect(notice).toHaveTextContent("Nobody can sign in to this account again");
		await expect(screen.getByRole("button", { name: "Continue with GitHub" })).toBeEnabled();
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

export const AccountErasurePending = meta.story({
	args: { notice: "account-erasure-pending" },
	play: async () => {
		await expect(screen.getByRole("note")).toHaveTextContent("Your deletion request was accepted");
	},
});

export const AccountErasureNeedsAdmin = meta.story({
	args: { notice: "account-erasure-needs-admin" },
	play: async () => {
		await expect(screen.getByRole("note")).toHaveTextContent(
			"Your deletion request needs an instance admin",
		);
	},
});
