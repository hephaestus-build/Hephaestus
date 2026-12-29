import { expect, fn, screen, userEvent, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";

import { expectDismissed } from "@/stories/overlay";
import { Stateful } from "@/stories/stateful";

import { LoginDialog } from "./LoginDialog";

const meta = preview.meta({
	component: LoginDialog,
	args: {
		open: true,
		onClose: fn(),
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
	render: (args) => (
		<Stateful initial={args.open}>
			{(open, setOpen) => (
				<LoginDialog
					{...args}
					open={open}
					onClose={() => {
						args.onClose();
						setOpen(false);
					}}
				/>
			)}
		</Stateful>
	),
	parameters: { docs: isolatedDocs, layout: "fullscreen" },
});
export const Default = meta.story();
/** The dialog holds the providers and nothing else; where a press leads is the route's contract. */
export const ChooseProvider = meta.story({
	play: async () => {
		const dialog = within(await screen.findByRole("dialog"));
		await expect(dialog.getByRole("button", { name: "Continue with GitLab" })).toBeEnabled();
		// A first-contact surface says that Hephaestus is software and can be wrong.
		await expect(dialog.getByText(/AI writes it and can make mistakes/u)).toBeVisible();
		// The dialog's description, so a screen reader reads it when the dialog opens.
		await expect(screen.getByRole("dialog")).toHaveAccessibleDescription(
			/AI writes it and can make mistakes/u,
		);
	},
});
export const Dismiss = meta.story({
	play: async () => {
		const dialog = within(await screen.findByRole("dialog"));
		await userEvent.click(dialog.getByRole("button", { name: "Close" }));
		await expectDismissed();
	},
});
export const Narrow = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
});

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
