import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import type { ComponentProps } from "react";
import { describe, expect, it, vi } from "vitest";

import type { LoginProviderView } from "@/api/types.gen";

import { LoginProviderFormDialog } from "./LoginProviderFormDialog";

const slackProvider: LoginProviderView = {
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

const outlineProvider: LoginProviderView = {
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

describe("LoginProviderFormDialog", () => {
	it("describes invalid fields and clears their errors when corrected", async () => {
		const onCreate = vi.fn();
		render(
			<LoginProviderFormDialog
				open
				onOpenChange={vi.fn()}
				editing={null}
				pending={false}
				onCreate={onCreate}
				onUpdate={vi.fn()}
			/>,
		);

		const registrationId = screen.getByRole("textbox", { name: "Registration ID" });
		const baseUrl = screen.getByRole("textbox", { name: "Instance base URL" });
		fireEvent.change(registrationId, { target: { value: "GitLab Acme" } });
		fireEvent.change(baseUrl, { target: { value: "http://gitlab.example.com" } });
		fireEvent.change(screen.getByLabelText("Client ID"), { target: { value: "client" } });
		fireEvent.input(screen.getByLabelText("Client secret"), { target: { value: "secret" } });
		fireEvent.click(screen.getByRole("button", { name: "Add provider" }));

		await waitFor(() => {
			expect(registrationId.getAttribute("aria-invalid")).toBe("true");
			expect(
				screen.getByRole("textbox", {
					name: "Registration ID",
					description:
						/The registration ID forms part of the redirect URI.*Enter 2 to 63 lowercase letters, digits, or hyphens\. Start with a letter\./u,
				}),
			).toBe(registrationId);
			expect(baseUrl.getAttribute("aria-invalid")).toBe("true");
			expect(
				screen.getByRole("textbox", {
					name: "Instance base URL",
					description: /Enter an HTTPS URL\./u,
				}),
			).toBe(baseUrl);
		});
		expect(document.activeElement).toBe(registrationId);
		expect(onCreate).not.toHaveBeenCalled();

		fireEvent.change(registrationId, { target: { value: " gitlab-acme " } });
		await waitFor(() => {
			expect(registrationId.getAttribute("aria-invalid")).toBeNull();
			expect(
				screen.queryByRole("textbox", {
					name: "Registration ID",
					description: /Start with a letter/u,
				}),
			).toBeNull();
		});
		expect(baseUrl.getAttribute("aria-invalid")).toBe("true");

		fireEvent.change(baseUrl, { target: { value: "https://gitlab.example.com" } });
		fireEvent.change(screen.getByLabelText("Display name"), { target: { value: " Acme " } });
		fireEvent.change(screen.getByLabelText("Scopes"), { target: { value: " read_user " } });
		fireEvent.click(screen.getByRole("button", { name: "Add provider" }));
		expect(onCreate).toHaveBeenCalledWith({
			registrationId: "gitlab-acme",
			type: "GITLAB",
			displayName: "Acme",
			baseUrl: "https://gitlab.example.com",
			clientId: "client",
			clientSecret: "secret",
			scopes: "read_user",
		});
	});

	it("edits Slack identity providers without requiring a base URL", () => {
		const onUpdate = vi.fn<ComponentProps<typeof LoginProviderFormDialog>["onUpdate"]>();
		render(
			<LoginProviderFormDialog
				open
				onOpenChange={vi.fn()}
				editing={slackProvider}
				pending={false}
				onCreate={vi.fn()}
				onUpdate={onUpdate}
			/>,
		);

		expect(screen.queryByLabelText("Instance base URL")).toBeNull();
		screen.getByText(/Use the same Slack app client ID and secret/u);
		fireEvent.change(screen.getByLabelText("Client ID"), { target: { value: "slack-client" } });
		fireEvent.input(screen.getByLabelText("Client secret"), {
			target: { value: "slack-secret" },
		});
		fireEvent.click(screen.getByRole("button", { name: "Save changes" }));

		expect(onUpdate).toHaveBeenCalledWith("slack", {
			displayName: "Slack",
			baseUrl: undefined,
			clientId: "slack-client",
			clientSecret: "slack-secret",
			scopes: "openid profile email",
		});
	});

	it("offers OUTLINE as a creatable provider type — the server supports it, so the admin must be able to pick it", () => {
		render(
			<LoginProviderFormDialog
				open
				onOpenChange={vi.fn()}
				editing={null}
				pending={false}
				onCreate={vi.fn()}
				onUpdate={vi.fn()}
			/>,
		);

		fireEvent.click(screen.getByRole("combobox", { name: "Provider type" }));
		screen.getByRole("option", { name: /Outline/iu });
	});

	it("shows the fixed Outline address and omits it when saving credentials", () => {
		const onUpdate = vi.fn<ComponentProps<typeof LoginProviderFormDialog>["onUpdate"]>();
		render(
			<LoginProviderFormDialog
				open
				onOpenChange={vi.fn()}
				editing={outlineProvider}
				pending={false}
				onCreate={vi.fn()}
				onUpdate={onUpdate}
			/>,
		);

		const baseUrl = screen.getByLabelText<HTMLInputElement>("Instance base URL");
		expect(baseUrl.value).toBe("https://outline.acme.test");
		expect(baseUrl.disabled).toBe(true);

		fireEvent.change(screen.getByLabelText("Client ID"), { target: { value: "outline-client" } });
		fireEvent.input(screen.getByLabelText("Client secret"), {
			target: { value: "outline-secret" },
		});
		fireEvent.click(screen.getByRole("button", { name: "Save changes" }));

		expect(onUpdate).toHaveBeenCalledWith("outline-acme", {
			displayName: "ACME Outline",
			baseUrl: undefined,
			clientId: "outline-client",
			clientSecret: "outline-secret",
			scopes: "read",
		});
	});

	it("edits and clears the optional OpenID Connect identifier claim", async () => {
		const onUpdate = vi.fn<ComponentProps<typeof LoginProviderFormDialog>["onUpdate"]>();
		const provider: LoginProviderView = {
			...outlineProvider,
			type: "OIDC",
			use: "SIGN_IN",
			registrationId: "school",
			baseUrl: "https://login.school.test/realms/students",
			scopes: "openid profile email",
			identifierClaim: "uid",
		};
		render(
			<LoginProviderFormDialog
				open
				onOpenChange={vi.fn()}
				editing={provider}
				pending={false}
				onCreate={vi.fn()}
				onUpdate={onUpdate}
			/>,
		);

		const claim = screen.getByRole<HTMLInputElement>("textbox", { name: "Identifier claim" });
		const save = screen.getByRole("button", { name: "Save changes" });
		expect(claim.value).toBe("uid");

		fireEvent.change(claim, { target: { value: "invalid claim" } });
		fireEvent.click(save);
		await waitFor(() => expect(claim.getAttribute("aria-invalid")).toBe("true"));
		expect(onUpdate).not.toHaveBeenCalled();

		fireEvent.change(claim, { target: { value: "preferred_username" } });
		fireEvent.click(save);
		expect(onUpdate).toHaveBeenLastCalledWith(
			"school",
			expect.objectContaining({ identifierClaim: "preferred_username" }),
		);

		fireEvent.change(claim, { target: { value: "" } });
		fireEvent.click(save);
		expect(onUpdate).toHaveBeenLastCalledWith(
			"school",
			expect.objectContaining({ identifierClaim: "" }),
		);
	});

	it("sends no identifier claim for an OpenID Connect edit that leaves it unchanged", () => {
		const onUpdate = vi.fn<ComponentProps<typeof LoginProviderFormDialog>["onUpdate"]>();
		render(
			<LoginProviderFormDialog
				open
				onOpenChange={vi.fn()}
				editing={{
					...outlineProvider,
					type: "OIDC",
					use: "SIGN_IN",
					registrationId: "school",
					identifierClaim: "uid",
				}}
				pending={false}
				onCreate={vi.fn()}
				onUpdate={onUpdate}
			/>,
		);

		fireEvent.click(screen.getByRole("button", { name: "Save changes" }));
		expect(onUpdate.mock.calls[0]?.[1]).not.toHaveProperty("identifierClaim");
	});

	it("tells the admin Outline is connect-only and which redirect URI to register in Outline", () => {
		render(
			<LoginProviderFormDialog
				open
				onOpenChange={vi.fn()}
				editing={outlineProvider}
				pending={false}
				onCreate={vi.fn()}
				onUpdate={vi.fn()}
			/>,
		);

		screen.getByText(/marked “connect only” cannot sign people in/u);
		screen.getByText(/Settings → Applications/u);
		screen.getByText(outlineProvider.redirectUri);
	});
});
