import { expect, fn, screen, userEvent, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { renderDialog } from "@/stories/DialogExample";

import type { LlmConnection } from "@/api/types.gen";
import { expectSettledVisible } from "@/stories/overlay";
import { expectDialogFitsViewport } from "@/stories/reflow";

import {
	AdminLlmConnectionFormDialog,
	type AdminLlmConnectionFormDialogProps,
} from "./AdminLlmConnectionFormDialog";

const mockConnection: LlmConnection = {
	id: 1,
	slug: "openai-production",
	displayName: "OpenAI production",
	authMode: "BEARER",
	apiProtocol: "openai-responses",
	purposes: ["PRACTICE_REVIEW", "CONVERSATION"],
	baseUrl: "https://openai-production.example.com/openai",
	enabled: true,
	hasApiKey: true,
	apiKeyLast4: "ab12",
	createdAt: new Date("2026-05-01T10:00:00Z"),
};

const meta = preview.meta({
	component: AdminLlmConnectionFormDialog,
	render: renderDialog(AdminLlmConnectionFormDialog),
	parameters: { docs: isolatedDocs, layout: "centered" },
	args: {
		open: true,
		onOpenChange: fn(),
		editing: null,
		pending: false,
		onCreate: fn(),
		onUpdate: fn(),
		onProbe: fn(),
		onProbeSaved: fn(),
		onProbed: fn(),
	},
});

export const AddConnection = meta.story();

export const EditConnection = meta.story({
	args: { editing: mockConnection },
});

/** The save says so in its own button, and Cancel still closes the form while it runs. */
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

export const SavedProbeRefused = meta.story({
	args: {
		editing: mockConnection,
		onProbeSaved: fn<AdminLlmConnectionFormDialogProps["onProbeSaved"]>((_id, callbacks) =>
			callbacks.onSuccess({
				reachable: false,
				models: [],
				statusCode: 401,
				message: "The provider answered with HTTP 401.",
			}),
		),
	},
	play: async () => {
		const dialog = within(await screen.findByRole("dialog"));
		const failure = dialog.getByRole("status");
		await expect(failure).toBeEmptyDOMElement();

		await userEvent.click(dialog.getByRole("button", { name: "Test saved connection" }));
		const message = await within(failure).findByText(/^We could not fetch the model list\./u);
		await expectSettledVisible(message);
		await expect(dialog.queryByRole("alert")).toBeNull();
		await expect(failure).toHaveTextContent(
			"We could not fetch the model list. The provider answered with HTTP 401. You can still save the connection and enter a model ID.",
		);
	},
});

export const Probing = meta.story({
	args: { editing: mockConnection },
	play: async () => {
		const dialog = within(await screen.findByRole("dialog"));
		const trigger = dialog.getByRole("button", { name: "Test saved connection" });
		await userEvent.click(trigger);
		await expect(trigger).toHaveTextContent("Testing…");
		await expect(trigger).toHaveAttribute("aria-disabled", "true");
		await expect(trigger).toHaveFocus();
	},
});

export const DiscoveryUnsupported = meta.story({
	args: {
		onProbe: fn<AdminLlmConnectionFormDialogProps["onProbe"]>((_request, callbacks) =>
			callbacks.onSuccess({
				reachable: false,
				models: [],
				statusCode: 404,
				message: "The provider answered with HTTP 404.",
			}),
		),
	},
	play: async () => {
		const baseUrl = await screen.findByLabelText("Base URL");
		await userEvent.clear(baseUrl);
		await userEvent.click(baseUrl);
		await userEvent.paste("https://example.com");
		await userEvent.click(screen.getByRole("button", { name: "Test and fetch models" }));
		await expectSettledVisible(await screen.findByText(/could not fetch the model list/iu));
		await expect(screen.getByRole("button", { name: "Add connection" })).toBeEnabled();
	},
});

export const ValidationError = meta.story({
	play: async () => {
		await userEvent.click(await screen.findByRole("button", { name: "Add connection" }));
		await expectSettledVisible(await screen.findByText(/enter a display name/iu));
	},
});

/** At the WCAG 2.2 SC 1.4.10 reflow width (320 px): the dialog must stay inside the viewport. */
export const MobileReflow = meta.story({
	parameters: {
		chromatic: { viewports: [320, 375, 768] },
	},
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await screen.findByRole("button", { name: "Add connection" });
		await expectDialogFitsViewport();
	},
});
