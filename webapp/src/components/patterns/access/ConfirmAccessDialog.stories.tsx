import { expect, fn, screen, userEvent, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";

import { GitHubIcon, GitLabIcon } from "@/components/icons/brand";
import { expectSettledVisible } from "@/stories/overlay";
import { Stateful } from "@/stories/stateful";
import { ConfirmAccessDialog } from "./ConfirmAccessDialog";

const gitlab = {
	registrationId: "gitlab-team",
	providerType: "GITLAB",
	mark: GitLabIcon,
	use: "SIGN_IN" as const,
	displayName: "Team GitLab",
};
const github = {
	registrationId: "github",
	providerType: "GITHUB",
	mark: GitHubIcon,
	use: "SIGN_IN" as const,
	displayName: "GitHub",
};

const retry = fn();
const meta = preview.meta({
	component: ConfirmAccessDialog,
	parameters: { docs: isolatedDocs },
	args: {
		open: true,
		onOpenChange: fn(),
		onSignIn: fn(),
		maxAgeSeconds: 300,
		state: { status: "ready", providers: [gitlab] },
	},
	render: (args) => (
		<Stateful initial={args.open}>
			{(open, setOpen) => (
				<ConfirmAccessDialog
					{...args}
					open={open}
					onOpenChange={(next) => {
						setOpen(next);
						args.onOpenChange(next);
					}}
				/>
			)}
		</Stateful>
	),
});

/** After signing in, repeat the action within the time the server allows. */
export const Default = meta.story({
	play: async ({ args }) => {
		const dialog = await screen.findByRole("dialog", { name: "Confirm access" });
		await expectSettledVisible(dialog);
		await expect(dialog).toHaveTextContent(
			"Sign in again, then retry your action within 5 minutes.",
		);

		await userEvent.click(screen.getByRole("button", { name: "Continue with Team GitLab" }));
		await expect(args.onSignIn).toHaveBeenCalledWith("gitlab-team");
	},
});

/** Some protected actions do not specify a time limit. */
export const NoWindowGiven = meta.story({
	args: { maxAgeSeconds: undefined },
	play: async () => {
		const dialog = await screen.findByRole("dialog", { name: "Confirm access" });
		await expect(dialog).toHaveTextContent("Sign in again, then retry your action.");
		await expect(dialog).not.toHaveTextContent("within");
	},
});

/** An account may be linked to several registrations of the same provider. */
export const SeveralLinkedRegistrations = meta.story({
	args: { state: { status: "ready", providers: [github, gitlab] } },
	play: async () => {
		await screen.findByRole("dialog", { name: "Confirm access" });
		await expect(screen.getAllByRole("button", { name: /^Continue with/u })).toHaveLength(2);
	},
});

/** Nothing is clickable until the account's own registrations are known. */
export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async () => {
		await screen.findByText("Loading sign-in options…");
		await expect(screen.queryByRole("button", { name: /^Continue with/u })).toBeNull();
	},
});

/** The list could not be read, so the dialog says so and offers the retry rather than a dead end. */
export const FailedToLoad = meta.story({
	args: { state: { status: "error", error: { status: 503 }, onRetry: retry, pending: false } },
	play: async () => {
		await expect(
			await within(await screen.findByRole("dialog")).findByRole("alert"),
		).toHaveTextContent("We could not load the sign-in options");
		await userEvent.click(screen.getByRole("button", { name: "Retry" }));
		await expect(retry).toHaveBeenCalled();
	},
});

/** The sign-in options read again: the same Retry keeps focus, reads "Retrying…", and ignores Enter. */
export const Retrying = meta.story({
	args: { state: { status: "error", error: { status: 503 }, onRetry: retry, pending: true } },
	play: async () => {
		const button = await screen.findByRole("button", { name: "Retrying…" });
		await expect(button).toHaveAttribute("aria-disabled", "true");
		button.focus();
		await userEvent.keyboard("{Enter}");
		await expect(button).toHaveFocus();
		await expect(retry).not.toHaveBeenCalled();
	},
});

/**
 * The account is linked to nothing this instance still offers. Signing in with a registration the
 * account has never used would resolve a different account, so there is no button to offer.
 */
export const NoLinkedProvider = meta.story({
	args: { state: { status: "ready", providers: [] } },
	play: async () => {
		const dialog = await screen.findByRole("dialog", { name: "Confirm access" });
		await expect(dialog).toHaveTextContent("Contact your instance admin");
		await expect(dialog).not.toHaveTextContent("Sign in again");
		await expect(screen.queryByRole("button", { name: /^Continue with/u })).toBeNull();
	},
});

/** The dialog is the full viewport at 320px, where a long provider name has to wrap. */
export const LongProviderName = meta.story({
	args: {
		state: {
			status: "ready",
			providers: [
				{
					registrationId: "gitlab-engineering-europe",
					providerType: "GITLAB",
					mark: GitLabIcon,
					use: "SIGN_IN" as const,
					displayName: "European engineering and platform operations GitLab",
				},
			],
		},
	},
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		const button = await screen.findByRole("button", {
			name: "Continue with European engineering and platform operations GitLab",
		});
		await expectSettledVisible(button);
		// The label wraps rather than spilling out of the panel: WCAG 2.2 SC 1.4.10 (Reflow).
		await expect(button.scrollWidth).toBeLessThanOrEqual(button.clientWidth);
	},
});

/** A refused action is not a trap: dismissing it leaves the action untouched and the page in place. */
export const Dismiss = meta.story({
	play: async ({ args }) => {
		await screen.findByRole("dialog", { name: "Confirm access" });
		await userEvent.keyboard("{Escape}");
		await expect(args.onOpenChange).toHaveBeenCalledWith(false);
	},
});

export const CustomGitLabRegistration = meta.story({
	args: {
		state: {
			status: "ready",
			providers: [
				{
					registrationId: "company-sso",
					providerType: "GITLAB",
					mark: GitLabIcon,
					use: "SIGN_IN" as const,
					displayName: "Company GitLab",
				},
			],
		},
	},
	play: async () => {
		const button = await screen.findByRole("button", { name: /Company GitLab/u });
		// The provider mark beside the label is decorative, so it adds nothing to the button's name.
		await expect(button).toHaveAccessibleName("Continue with Company GitLab");
	},
});
