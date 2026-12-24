import { expect, fn, userEvent } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow } from "@/stories/reflow";

import { AuthErrorPage } from "./AuthErrorPage";

/**
 * Where the server sends a sign-in or account connection that it refused. The code picks the words;
 * a code the page does not know, including one named like a built-in property, gets the generic
 * message.
 */
const meta = preview.meta({
	component: AuthErrorPage,
	parameters: { layout: "fullscreen" },
	tags: ["autodocs"],
	args: { code: "oauth_failure", next: { kind: "sign-in" } },
});

export const NoAccount = meta.story({
	args: { code: "no_account" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent("User settings");
	},
});

export const ConnectionFailed = meta.story({
	args: { code: "connection_failed" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent("We could not finish with Figma");
	},
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		const alert = canvas.getByRole("alert");
		await expect(
			canvas.getByRole("heading", { level: 1, name: "Sign-in did not complete" }),
		).toBeVisible();
		await expect(alert).toHaveTextContent(
			"We could not finish signing you in with that provider. Try again from the sign-in page.",
		);
		await expect(canvas.getByRole("link", { name: "Back to sign in" })).toHaveAttribute(
			"href",
			"/login",
		);
	},
});

export const ProviderUnavailable = meta.story({
	args: { code: "idp_unavailable" },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { level: 1, name: "Provider unavailable" }),
		).toBeVisible();
	},
});

/** An instance admin blocked the account; the page says so instead of a generic sign-in failure. */
export const AccountBlocked = meta.story({
	args: { code: "account_blocked" },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { level: 1, name: "This account is blocked" }),
		).toBeVisible();
		await expect(canvas.getByText(/Ask your instance admin to unblock it/u)).toBeVisible();
	},
});

/** `toString` is on every object's prototype: the page must not read it as a known code. */
export const UnknownCode = meta.story({
	args: { code: "toString" },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { level: 1, name: "We could not sign you in" }),
		).toBeVisible();
		await expect(canvas.getByRole("alert")).toHaveTextContent(
			"Try again. If it keeps failing, contact your instance operator.",
		);
	},
});

export const NoCode = meta.story({
	args: { code: undefined },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { level: 1, name: "We could not sign you in" }),
		).toBeVisible();
	},
});

/** Signed out since the refusal: sign in again, and come back to where connecting was headed. */
export const StepUpSignedOut = meta.story({
	args: { code: "step_up_required", next: { kind: "sign-in", returnTo: "/settings" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Back to sign in" })).toHaveAttribute(
			"href",
			"/login?returnTo=/settings",
		);
	},
});

const onConfirm = fn();

/** Still signed in, only too long ago: confirm access here rather than bounce through sign-in. */
export const StepUpSignedIn = meta.story({
	args: { code: "step_up_required", next: { kind: "confirm-access", onConfirm } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", {
				level: 1,
				name: "Confirm access before connecting that account",
			}),
		).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Confirm access" }));
		await expect(onConfirm).toHaveBeenCalledOnce();
		await expect(canvas.queryByRole("link", { name: "Back to sign in" })).not.toBeInTheDocument();
	},
});

export const ErasedIdentity = meta.story({
	args: { code: "identity_processing_suppressed" },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { level: 1, name: "This account cannot be connected" }),
		).toBeVisible();
	},
});

/** The stored record may be another person's: the page names the contact who can decide, and where to find them. */
export const UncertainIdentity = meta.story({
	args: { code: "identity_uncertain" },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", {
				level: 1,
				name: "We could not confirm that this account is yours",
			}),
		).toBeVisible();
		await expect(canvas.getByRole("alert")).toHaveTextContent("privacy contact");
		await expect(canvas.getByRole("link", { name: /^privacy notice/u })).toHaveAttribute(
			"href",
			"/privacy",
		);
	},
});

export const SecondIdentity = meta.story({
	args: { code: "provider_already_linked" },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { level: 1, name: "Another account is already connected" }),
		).toBeVisible();
	},
});

export const Dark = meta.story({ globals: { theme: "dark" } });

/** The longest description, at the narrowest supported width. */
export const OnAPhone = meta.story({
	args: { code: "client_not_registered" },
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: expectNoPageOverflow,
});
