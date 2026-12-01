import type { Meta, StoryObj } from "@storybook/react-vite";
import { expect, fn, screen } from "storybook/test";

import { expectNoPageOverflow } from "@/stories/reflow";

import { LoginPage } from "./LoginPage";

const meta = {
	component: LoginPage,
	args: {
		onSignIn: fn(),
		onDevSignIn: fn(async () => undefined),
		options: {
			status: "ready",
			providers: [
				{ registrationId: "github", displayName: "GitHub", providerType: "GITHUB" },
				{ registrationId: "gitlab", displayName: "GitLab", providerType: "GITLAB" },
			],
		},
	},
	parameters: { layout: "fullscreen" },
} satisfies Meta<typeof LoginPage>;
export default meta;
type Story = StoryObj<typeof meta>;

export const Default: Story = {
	play: async () => {
		await expect(await screen.findByRole("button", { name: "Continue with GitHub" })).toBeEnabled();
		await expect(screen.getByRole("link", { name: /privacy notice/iu })).toHaveAttribute(
			"href",
			"/privacy",
		);
		await expect(screen.getByRole("link", { name: /imprint/iu })).toHaveAttribute(
			"href",
			"/imprint",
		);
		await expect(screen.getByRole("link", { name: /privacy notice/iu })).toHaveAttribute(
			"target",
			"_blank",
		);
		// A first-contact page says that Hephaestus is software and can be wrong.
		await expect(screen.getByText(/AI writes it and can make mistakes/u)).toBeVisible();
		await expect(screen.getByRole("link", { name: /Who can see what/u })).toHaveAttribute(
			"href",
			expect.stringMatching(/\/user\/privacy#who-can-see-what$/u),
		);
	},
};
/** After the person deleted their own account: the notice stays until they leave the page. */
export const AccountDeleted: Story = {
	args: { notice: "account-deleted" },
	play: async () => {
		const notice = await screen.findByRole("note");
		await expect(notice).toHaveTextContent("Your account is deleted");
		await expect(notice).toHaveTextContent("nobody can sign in to this account again");
		await expect(screen.getByRole("button", { name: "Continue with GitHub" })).toBeEnabled();
	},
};
export const Cancelled: Story = { args: { error: "access_denied" } };
export const ProviderUnavailable: Story = { args: { error: "idp_unavailable" } };
export const UnknownError: Story = { args: { error: "unknown" } };
export const Loading: Story = { args: { options: { status: "loading" } } };
export const Empty: Story = { args: { options: { status: "ready", providers: [] } } };
export const DiscoveryFailed: Story = { args: { options: { status: "error", onRetry: fn() } } };
export const DevelopmentSignIn: Story = {
	args: {
		options: {
			status: "ready",
			providers: [{ registrationId: "dev", displayName: "Development", providerType: "DEV" }],
		},
	},
};

/** A provider name long enough to wrap, at the narrowest supported width. */
export const Narrow: Story = {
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
				},
			],
		},
	},
};

export const Dark: Story = { globals: { theme: "dark" } };

export const AccountErasurePending: Story = {
	args: { notice: "account-erasure-pending" },
	play: async () => {
		await expect(screen.getByRole("note")).toHaveTextContent("Your deletion request was accepted");
	},
};

export const AccountErasureNeedsAdmin: Story = {
	args: { notice: "account-erasure-needs-admin" },
	play: async () => {
		await expect(screen.getByRole("note")).toHaveTextContent(
			"Your deletion request needs an administrator",
		);
	},
};
