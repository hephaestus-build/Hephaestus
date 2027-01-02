import { expect, fn, screen, userEvent } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { renderDialog } from "@/stories/DialogExample";

import type { LoginProviderView } from "@/api/types.gen";
import { expectSettledVisible } from "@/stories/overlay";
import {
	expectControlOnScreen,
	expectDialogBodyScrolls,
	expectDialogFitsViewport,
} from "@/stories/reflow";

import { LoginProviderFormDialog } from "./LoginProviderFormDialog";

const editing: LoginProviderView = {
	registrationId: "gitlab-acme",
	type: "GITLAB",
	use: "SIGN_IN",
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
	use: "LINK_ONLY",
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
	use: "LINK_ONLY",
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
	render: renderDialog(LoginProviderFormDialog),
	parameters: { docs: isolatedDocs, layout: "centered" },
	args: {
		open: true,
		onOpenChange: fn(),
		editing: null,
		pending: false,
		onCreate: fn(),
		onUpdate: fn(),
	},
});

export const Create = meta.story({
	play: async () => {
		await expectSettledVisible(await screen.findByText("Add sign-in provider"));
		await expect(screen.getByLabelText("Registration ID")).toBeEnabled();
		screen.getByLabelText("Instance base URL");
	},
});

export const InvalidAt320Pixels = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async ({ args }) => {
		const dialog = await screen.findByRole("dialog", { name: "Add sign-in provider" });
		await expectSettledVisible(dialog);
		await expect(window.innerWidth).toBe(320);
		const registrationId = screen.getByRole("textbox", { name: "Registration ID" });
		const baseUrl = screen.getByRole("textbox", { name: "Instance base URL" });
		const submit = screen.getByRole("button", { name: "Add provider" });
		const footerTop = submit.getBoundingClientRect().top;

		await userEvent.type(registrationId, "GitLab Acme");
		await userEvent.click(baseUrl);
		await userEvent.paste("http://gitlab.example.com");
		await userEvent.type(screen.getByLabelText("Client ID"), "client");
		await userEvent.type(screen.getByLabelText("Client secret"), "secret");
		await userEvent.click(submit);

		await expect(registrationId).toHaveFocus();
		await expect(registrationId).toHaveAttribute("aria-invalid", "true");
		await expect(registrationId).toHaveAccessibleDescription(
			/The registration ID forms part of the redirect URI.*Enter 2 to 63 lowercase letters, digits, or hyphens\. Start with a letter\./u,
		);
		await expect(baseUrl).toHaveAttribute("aria-invalid", "true");
		await expect(baseUrl).toHaveAccessibleDescription(/Enter an HTTPS URL\./u);
		await expect(args.onCreate).not.toHaveBeenCalled();
		await expectDialogFitsViewport(dialog);
		await expectDialogBodyScrolls(dialog);
		await expectControlOnScreen(submit);
		await expectControlOnScreen(screen.getByRole("button", { name: "Cancel" }));
		await expect(Math.abs(submit.getBoundingClientRect().top - footerTop)).toBeLessThan(1);

		await userEvent.clear(registrationId);
		await userEvent.type(registrationId, "gitlab-acme");
		await expect(registrationId).toBeValid();
		await expect(registrationId).not.toHaveAccessibleDescription(/Start with a letter/u);
		await expect(baseUrl).toHaveAttribute("aria-invalid", "true");
	},
});

export const GitHubEnterprise = meta.story({
	play: async ({ args }) => {
		await userEvent.type(await screen.findByLabelText("Registration ID"), "engineering");
		await userEvent.type(screen.getByLabelText("Instance base URL"), "https://gitlab.example.org");
		await userEvent.type(screen.getByLabelText("Client secret"), "other-app");
		await userEvent.click(screen.getByRole("combobox", { name: "Provider type" }));
		await userEvent.click(await screen.findByRole("option", { name: /GitHub Enterprise Server/u }));
		const address = screen.getByLabelText("Instance base URL");
		await expect(address).toHaveValue("https://github.com");
		await expect(screen.getByLabelText("Client secret")).toHaveValue("");
		await expect(screen.getByText(/oauth2\/code\/engineering/u)).toBeVisible();
		await userEvent.clear(address);
		await userEvent.type(address, "https://github.example.org");
		await userEvent.type(screen.getByLabelText("Client ID"), "engineering-app");
		await userEvent.type(screen.getByLabelText("Client secret"), "secret");
		await userEvent.click(screen.getByRole("button", { name: "Add provider" }));
		await expect(args.onCreate).toHaveBeenCalledWith(
			expect.objectContaining({
				registrationId: "engineering",
				type: "GITHUB",
				baseUrl: "https://github.example.org",
				clientId: "engineering-app",
				clientSecret: "secret",
			}),
		);
	},
});

export const CreateOutline = meta.story({
	play: async () => {
		await userEvent.click(await screen.findByRole("combobox", { name: "Provider type" }));
		await userEvent.click(await screen.findByRole("option", { name: /Outline/iu }));

		screen.getByLabelText("Instance base URL");
		screen.getByText(/marked “connect only” cannot sign people in/iu);
		screen.getByText(/Settings → Applications/u);
	},
});

export const EditFigma = meta.story({
	args: {
		editing: {
			...editing,
			registrationId: "figma",
			type: "FIGMA",
			use: "SIGN_IN",
			displayName: "Figma",
			baseUrl: "https://www.figma.com",
			redirectUri: "https://public.example/api/login/oauth2/code/figma",
			scopes: "current_user:read file_content:read file_versions:read",
		},
	},
	play: async () => {
		screen.getByText(/People can sign in with Figma/u);
		screen.getByText("https://public.example/api/login/oauth2/code/figma");
		await expect(screen.getByLabelText("Scopes")).toBeDisabled();
	},
});

export const EditSlack = meta.story({
	args: { editing: editingSlack },
	play: async () => {
		await expectSettledVisible(await screen.findByText("Edit sign-in provider"));
		await expect(screen.queryByLabelText("Instance base URL")).not.toBeInTheDocument();
		screen.getByText(/Use the same Slack app client ID and secret/u);
		await expect(screen.getByRole("combobox", { name: "Provider type" })).toHaveTextContent(
			"Slack (connect only)",
		);
	},
});

export const EditOutline = meta.story({
	args: { editing: editingOutline },
	play: async () => {
		await expectSettledVisible(await screen.findByText("Edit sign-in provider"));
		await expect(screen.getByLabelText("Registration ID")).toBeDisabled();
		await expect(screen.getByLabelText("Instance base URL")).toHaveValue(
			"https://outline.acme.test",
		);
		await expect(screen.getByLabelText("Instance base URL")).toBeDisabled();
		screen.getByText(editingOutline.redirectUri);
	},
});

export const Edit = meta.story({
	args: { editing },
	play: async ({ args }) => {
		await expectSettledVisible(await screen.findByText("Edit sign-in provider"));
		await expect(screen.getByLabelText("Registration ID")).toBeDisabled();
		await expect(screen.getByLabelText("Instance base URL")).toBeDisabled();
		await userEvent.type(screen.getByLabelText("Display name"), " EU");
		await userEvent.click(screen.getByRole("button", { name: "Save changes" }));
		await expect(args.onUpdate).toHaveBeenCalledWith(
			editing.registrationId,
			expect.objectContaining({ displayName: "ACME GitLab EU", baseUrl: undefined }),
		);
	},
});

const editingOidc: LoginProviderView = {
	registrationId: "school",
	type: "OIDC",
	use: "SIGN_IN",
	displayName: "School Login",
	baseUrl: "https://login.school.test/realms/students",
	scopes: "openid profile email",
	enabled: true,
	seededFromEnv: false,
	redirectUri: "https://hephaestus.example.com/api/login/oauth2/code/school",
	createdAt: new Date("2026-11-27T00:00:00Z"),
	updatedAt: new Date("2026-11-27T00:00:00Z"),
	identifierClaim: "uid",
};

/** An OpenID Connect provider asks for its issuer and names the client settings to register. */
export const CreateOpenIdConnect = meta.story({
	play: async () => {
		await userEvent.click(await screen.findByRole("combobox", { name: "Provider type" }));
		await userEvent.click(await screen.findByRole("option", { name: /OpenID Connect/iu }));

		await expect(screen.getByLabelText("Issuer URL")).toBeEnabled();
		await expect(screen.getByRole("textbox", { name: "Identifier claim" })).toHaveValue("");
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
		await expectSettledVisible(await screen.findByText("Edit sign-in provider"));
		await expect(screen.getByLabelText("Issuer URL")).toBeDisabled();
		await expect(screen.getByRole("textbox", { name: "Identifier claim" })).toHaveValue("uid");
		await userEvent.click(screen.getByLabelText("Display name"));
		await userEvent.paste(" for students");
		await userEvent.click(screen.getByRole("button", { name: "Save changes" }));
		await expect(args.onUpdate).toHaveBeenCalledWith(
			"school",
			expect.objectContaining({ baseUrl: undefined }),
		);
	},
});

export const InvalidIdentifierClaim = meta.story({
	args: { editing: editingOidc },
	play: async () => {
		const claim = await screen.findByRole("textbox", { name: "Identifier claim" });
		await userEvent.type(claim, " name");
		await userEvent.click(screen.getByRole("button", { name: "Save changes" }));
		await expect(claim).toHaveAttribute("aria-invalid", "true");
	},
});

export const SavingOpenIdConnect = meta.story({
	args: { editing: editingOidc, pending: true },
	play: async () => {
		await expect(await screen.findByRole("button", { name: "Save changes" })).toBeDisabled();
	},
});

export const UnrecognizedRegistration = meta.story({
	args: {
		editing: {
			...editing,
			type: "OTHER",
			registrationId: "campus",
			displayName: "Campus",
			baseUrl: "https://campus.example.org",
		},
	},
	play: async () => {
		await expectSettledVisible(await screen.findByText("Edit sign-in provider"));
		const type = screen.getByRole("combobox", { name: "Provider type" });
		await expect(type).toBeDisabled();
		await expect(type).toHaveTextContent("Another provider");
		await expect(screen.queryByLabelText("Instance base URL")).toBeNull();
		await expect(screen.getByLabelText("Provider URL")).toHaveValue("https://campus.example.org");
	},
});
