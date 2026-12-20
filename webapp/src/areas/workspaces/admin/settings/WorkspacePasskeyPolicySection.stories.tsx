import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { WorkspacePasskeyPolicySection } from "./WorkspacePasskeyPolicySection";

const meta = preview.meta({
	component: WorkspacePasskeyPolicySection,
	tags: ["autodocs"],
	args: { owner: true, required: false, onRetry: fn(), onChange: fn() },
});
export const Optional = meta.story();
export const Required = meta.story({ args: { required: true } });
export const Empty = meta.story({ args: { required: undefined } });
export const Loading = meta.story({ args: { loading: true } });
export const Error = meta.story({
	args: { required: undefined, error: "We could not load the passkey policy." },
});
export const Pending = meta.story({ args: { pending: true } });
export const InstanceRequired = meta.story({
	args: { instanceRequired: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("switch", { name: "Require admin passkeys" })).toBeChecked();
		await expect(canvas.getByRole("switch", { name: "Require admin passkeys" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});
export const Admin = meta.story({ args: { owner: false } });

export const AssuranceDisabled = meta.story({
	args: { assuranceEnforced: false, required: false, instanceRequired: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("switch", { name: "Require admin passkeys" })).not.toBeChecked();
		await expect(
			canvas.getByRole("switch", { name: "Require admin passkeys" }),
		).not.toHaveAttribute("aria-disabled", "true");
		await expect(
			canvas.getByText(/policy is saved, but extra authentication checks are disabled/u),
		).toBeVisible();
		await expect(canvas.queryByText(/Verify your passkey in User settings/u)).toBeNull();
	},
});
