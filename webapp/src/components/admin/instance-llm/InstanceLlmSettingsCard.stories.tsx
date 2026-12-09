import { expect, fn, userEvent } from "storybook/test";
import preview from "#.storybook/preview";

import type { InstanceLlmSettings } from "@tumaet/hephaestus-sdk/generated/types.gen";

import { InstanceLlmSettingsCard } from "./InstanceLlmSettingsCard";

const mockSettings: InstanceLlmSettings = {
	allowWorkspaceConnections: true,
	allowedEgressHosts: "api.openai.com\nllm.example.com",
};

const meta = preview.meta({
	component: InstanceLlmSettingsCard,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		settings: mockSettings,
		loading: false,
		pending: false,
		onSave: fn(),
	},
	decorators: [
		(Story) => (
			<div className="max-w-xl">
				<Story />
			</div>
		),
	],
});

export const Default = meta.story();

export const NoAllowlistOwnProviderDisabled = meta.story({
	args: {
		settings: { allowWorkspaceConnections: false },
	},
});

export const Loading = meta.story({
	args: { settings: undefined, loading: true },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("Instance-wide rules that apply to every workspace."),
		).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Save settings" })).not.toBeInTheDocument();
	},
});

export const EditedButUnsaved = meta.story({
	play: async ({ canvas }) => {
		const ownProvider = canvas.getByRole("switch", {
			name: /let workspaces add providers and models/iu,
		});
		await userEvent.click(ownProvider);
		await expect(ownProvider).toHaveAttribute("aria-checked", "false");
	},
});
