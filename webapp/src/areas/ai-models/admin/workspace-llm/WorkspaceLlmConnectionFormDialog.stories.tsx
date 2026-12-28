import { expect, fn, screen, userEvent, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { renderDialog } from "@/stories/DialogExample";

import type { WorkspaceLlmConnection } from "@/api/types.gen";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { expectSettledVisible } from "@/stories/overlay";
import { expectDialogFitsViewport } from "@/stories/reflow";

import { WorkspaceLlmConnectionFormDialog } from "./WorkspaceLlmConnectionFormDialog";

const mockConnection: WorkspaceLlmConnection = {
	id: 1,
	slug: "my-openai",
	displayName: "My OpenAI account",
	authMode: "BEARER",
	apiProtocol: "openai-completions",
	purposes: ["PRACTICE_REVIEW", "CONVERSATION"],
	baseUrl: "https://api.openai.com/v1",
	enabled: true,
	hasApiKey: true,
	apiKeyLast4: "ab12",
	createdAt: new Date("2026-06-01T10:00:00Z"),
};

const meta = preview.meta({
	component: WorkspaceLlmConnectionFormDialog,
	render: renderDialog(WorkspaceLlmConnectionFormDialog),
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

/** The panel's "Add provider" opens this dialog, so its title and submit say the same. */
export const Connect = meta.story({
	play: async () => {
		const dialog = await screen.findByRole("dialog", { name: "Add provider" });
		await expect(within(dialog).getByRole("button", { name: "Add provider" })).toBeEnabled();
		await expect(within(dialog).getByRole("button", { name: "Add provider" })).toHaveAttribute(
			"data-agent-confirm",
			"Adds this AI provider to this workspace.",
		);
	},
});

export const Edit = meta.story({
	args: { editing: mockConnection },
	play: async () => {
		const dialog = await screen.findByRole("dialog", { name: "Edit provider" });
		await expect(within(dialog).getByRole("button", { name: "Save changes" })).toBeEnabled();
		await expect(within(dialog).getByRole("button", { name: "Save changes" })).toHaveAttribute(
			"data-agent-confirm",
			"Saves your changes to this AI provider.",
		);
	},
});

export const Submitting = meta.story({
	args: { editing: mockConnection, pending: true },
	play: async () => {
		const dialog = await screen.findByRole("dialog");
		await expectSettledVisible(dialog);
		await expect(within(dialog).getByRole("button", { name: "Saving…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(within(dialog).getByRole("button", { name: "Cancel" })).toBeEnabled();
	},
});

/** The providers failed to refresh while the form was open: the warning is in the form, and the draft stays editable. */
export const RefreshFailed = meta.story({
	args: {
		editing: mockConnection,
		notice: (
			<QueryErrorAlert
				error={{ status: 503 }}
				title="We could not refresh your AI providers"
				pending={false}
				onRetry={fn()}
			/>
		),
	},
	play: async () => {
		const dialog = await screen.findByRole("dialog");
		await expectSettledVisible(within(dialog).getByText("We could not refresh your AI providers"));
		await expect(within(dialog).getByRole("button", { name: "Retry" })).toBeEnabled();
		const name = within(dialog).getByLabelText("Display name");
		await userEvent.clear(name);
		await userEvent.click(name);
		await userEvent.paste("My OpenAI draft");
		await expect(name).toHaveValue("My OpenAI draft");
	},
});

export const RefreshRetrying = meta.story({
	args: {
		editing: mockConnection,
		notice: (
			<QueryErrorAlert
				error={{ status: 503 }}
				title="We could not refresh your AI providers"
				pending
				onRetry={fn()}
			/>
		),
	},
	play: async () => {
		const dialog = await screen.findByRole("dialog");
		await expect(within(dialog).getByRole("button", { name: "Retrying…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(within(dialog).getByLabelText("Display name")).toBeEnabled();
	},
});

/** WCAG 2.2 SC 1.4.10 at 320 px: a `fixed` popup that outgrows the viewport hangs off both ends. */
export const MobileReflow = meta.story({
	parameters: {
		chromatic: { viewports: [320, 375, 768] },
	},
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await screen.findByRole("button", { name: "Add provider" });
		await expectDialogFitsViewport();
	},
});

export const ValidationError = meta.story({
	play: async () => {
		await userEvent.click(await screen.findByRole("button", { name: "Add provider" }));
		await expectSettledVisible(await screen.findByText(/enter a display name/iu));
	},
});
