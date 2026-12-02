import { expect, fn, screen, userEvent } from "storybook/test";
import preview from "#.storybook/preview";

import type { LoginProviderView } from "@/api/types.gen";
import { expectSettledVisible } from "@/stories/overlay";

import { LoginProviderFormDialog } from "./LoginProviderFormDialog";

const editing: LoginProviderView = {
	registrationId: "gitlab-acme",
	type: "GITLAB",
	displayName: "ACME GitLab",
	baseUrl: "https://gitlab.acme.test",
	scopes: "read_user",
	enabled: true,
	seededFromEnv: false,
	redirectUri: "https://hephaestus.example.com/api/login/oauth2/code/gitlab-acme",
	createdAt: new Date("2026-05-02T00:00:00Z"),
	updatedAt: new Date("2026-05-02T00:00:00Z"),
};

const editingSlack: LoginProviderView = {
	registrationId: "slack",
	type: "SLACK",
	displayName: "Slack",
	baseUrl: "https://slack.com",
	scopes: "openid profile email",
	enabled: true,
	seededFromEnv: true,
	redirectUri: "https://hephaestus.example.com/api/login/oauth2/code/slack",
	createdAt: new Date("2026-05-02T00:00:00Z"),
	updatedAt: new Date("2026-05-02T00:00:00Z"),
};

const editingOutline: LoginProviderView = {
	registrationId: "outline-acme",
	type: "OUTLINE",
	displayName: "ACME Outline",
	baseUrl: "https://outline.acme.test",
	scopes: "read",
	enabled: true,
	seededFromEnv: false,
	redirectUri: "https://hephaestus.example.com/api/login/oauth2/code/outline-acme",
	createdAt: new Date("2026-07-02T00:00:00Z"),
	updatedAt: new Date("2026-07-02T00:00:00Z"),
};

const meta = preview.meta({
	component: LoginProviderFormDialog,
	parameters: { layout: "centered" },
	tags: ["autodocs"],
	args: {
		open: true,
		onOpenChange: fn(),
		editing: null,
		isSubmitting: false,
		onCreate: fn(),
		onUpdate: fn(),
	},
});

export const Create = meta.story({
	play: async () => {
		await expectSettledVisible(await screen.findByText("Add login provider"));
		await expect(screen.getByLabelText("Registration ID")).toBeEnabled();
		screen.getByLabelText("Instance base URL");
	},
});

export const CreateOutline = meta.story({
	play: async () => {
		await userEvent.click(await screen.findByRole("combobox", { name: "Provider type" }));
		await userEvent.click(await screen.findByRole("option", { name: /Outline/iu }));

		screen.getByLabelText("Instance base URL");
		screen.getByText(/nobody signs in to Hephaestus with it/iu);
		screen.getByText(/Settings → Applications/u);
	},
});

export const EditSlack = meta.story({
	args: { editing: editingSlack },
	play: async () => {
		await expectSettledVisible(await screen.findByText("Edit login provider"));
		await expect(screen.queryByLabelText("Instance base URL")).not.toBeInTheDocument();
		screen.getByText(/Use the same Slack app client ID and secret/u);
	},
});

export const EditOutline = meta.story({
	args: { editing: editingOutline },
	play: async () => {
		await expectSettledVisible(await screen.findByText("Edit login provider"));
		await expect(screen.getByLabelText("Registration ID")).toBeDisabled();
		await expect(screen.getByLabelText("Instance base URL")).toHaveValue(
			"https://outline.acme.test",
		);
		screen.getByText(editingOutline.redirectUri);
	},
});

export const Edit = meta.story({
	args: { editing },
	play: async () => {
		await expectSettledVisible(await screen.findByText("Edit login provider"));
		await expect(screen.getByLabelText("Registration ID")).toBeDisabled();
	},
});

const editingOidc: LoginProviderView = {
	registrationId: "school",
	type: "OIDC",
	displayName: "School Login",
	baseUrl: "https://login.school.test/realms/students",
	scopes: "openid profile email",
	enabled: true,
	seededFromEnv: false,
	redirectUri: "https://hephaestus.example.com/api/login/oauth2/code/school",
	createdAt: new Date("2026-11-27T00:00:00Z"),
	updatedAt: new Date("2026-11-27T00:00:00Z"),
};

/** An OpenID Connect provider asks for its issuer and names the client settings to register. */
export const CreateOpenIdConnect = meta.story({
	play: async () => {
		await userEvent.click(await screen.findByRole("combobox", { name: "Provider type" }));
		await userEvent.click(await screen.findByRole("option", { name: /OpenID Connect/iu }));

		await expect(screen.getByLabelText("Issuer URL")).toBeEnabled();
		screen.getByText(/PKCE \(S256\)/u);
		await expect(screen.getByLabelText("Scopes")).toHaveAttribute(
			"placeholder",
			"openid profile email",
		);
	},
});

/** The issuer keys every identity that the provider signed in, so it cannot change. */
export const EditOpenIdConnect = meta.story({
	args: { editing: editingOidc },
	play: async ({ args }) => {
		await expectSettledVisible(await screen.findByText("Edit login provider"));
		await expect(screen.getByLabelText("Issuer URL")).toBeDisabled();
		await userEvent.type(screen.getByLabelText("Display name"), " for students");
		await userEvent.click(screen.getByRole("button", { name: "Save changes" }));
		await expect(args.onUpdate).toHaveBeenCalledWith(
			"school",
			expect.objectContaining({ baseUrl: undefined }),
		);
	},
});
