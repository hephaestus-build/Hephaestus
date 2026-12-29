import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { WorkspacePasskeyPolicySection } from "./WorkspacePasskeyPolicySection";

const optional = {
	status: "ready" as const,
	owner: true,
	required: false,
	instanceRequired: false,
	assuranceEnforced: true,
};
const retry = fn();
const meta = preview.meta({
	component: WorkspacePasskeyPolicySection,
	args: { state: optional, onChange: fn() },
});
export const Optional = meta.story();
export const Required = meta.story({ args: { state: { ...optional, required: true } } });
export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("region", { name: "Admin passkeys" })).toHaveAttribute(
			"aria-busy",
			"true",
		);
	},
});
export const Error = meta.story({
	args: { state: { status: "error", error: { status: 503 }, pending: false, onRetry: retry } },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.queryByRole("switch")).toBeNull();
		await expect(canvas.getByRole("alert")).toHaveTextContent(
			"We could not load the passkey policy",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Retry (admin passkeys)" }));
		await expect(retry).toHaveBeenCalledOnce();
	},
});
/** A permission failure needs a change of access before another attempt can help. */
export const AccessDenied = meta.story({
	args: { state: { status: "error", error: { status: 403 }, pending: false, onRetry: retry } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent(
			"You do not have access to the passkey policy",
		);
		await expect(canvas.queryByRole("button", { name: /Retry/u })).toBeNull();
	},
});
export const SaveFailed = meta.story({
	args: { saveError: "We could not save the passkey policy. Try again." },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("switch")).not.toBeChecked();
		await expect(canvas.getByRole("alert")).toHaveTextContent(
			"We could not save the passkey policy.",
		);
		await expect(canvas.queryByRole("button", { name: /Retry/u })).toBeNull();
	},
});
export const Pending = meta.story({
	args: { pending: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("switch")).toHaveAttribute("aria-busy", "true");
	},
});
export const InstanceRequired = meta.story({
	args: { state: { ...optional, instanceRequired: true } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("switch", { name: "Require admin passkeys" })).toBeChecked();
		await expect(canvas.getByRole("switch", { name: "Require admin passkeys" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});
export const Admin = meta.story({
	args: { state: { ...optional, owner: false } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("switch", { name: "Require admin passkeys" }),
		).toHaveAccessibleDescription("Only a workspace owner can change this policy.");
	},
});

export const AssuranceDisabled = meta.story({
	args: {
		state: { ...optional, assuranceEnforced: false, required: false, instanceRequired: true },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("switch", { name: "Require admin passkeys" })).not.toBeChecked();
		await expect(
			canvas.getByRole("switch", { name: "Require admin passkeys" }),
		).not.toHaveAttribute("aria-disabled", "true");
		await expect(
			canvas.getByText(/policy is saved, but extra authentication checks are disabled/u),
		).toBeVisible();
		await expect(canvas.queryByText(/Verify your passkey in Your settings/u)).toBeNull();
	},
});
