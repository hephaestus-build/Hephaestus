import { expect, fn, screen, userEvent, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { renderDialog } from "@/stories/DialogExample";

import type { LlmModel } from "@/api/types.gen";
import { expectDialogFitsViewport } from "@/stories/reflow";

import { AdminLlmModelAccessDialog } from "./AdminLlmModelAccessDialog";

const model: LlmModel = {
	dataHandlingTier: "UNDECLARED",
	id: 7,
	slug: "gpt-5",
	displayName: "GPT-5",
	upstreamModelId: "gpt-5",
	connectionId: 1,
	connectionDisplayName: "OpenAI production",
	enabled: true,
	readiness: "PRICE_MISSING",
	reasoningEffort: "MEDIUM",
	visibility: "GRANTED",
	grantedWorkspaceIds: [10],
	limits: { contextWindow: 128_000, maxOutputTokens: 16_384, bounded: true },
	createdAt: new Date("2026-07-01T00:00:00Z"),
};

const meta = preview.meta({
	component: AdminLlmModelAccessDialog,
	render: renderDialog(AdminLlmModelAccessDialog),
	parameters: { docs: isolatedDocs, layout: "centered" },
	args: {
		workspacesRetryPending: false,
		open: true,
		onOpenChange: fn(),
		model,
		workspaceOptions: [
			{ id: 10, displayName: "Teaching team", workspaceSlug: "teaching" },
			{ id: 11, displayName: "Research team", workspaceSlug: "research" },
		],
		pending: false,
		onSave: fn(),
	},
});

/**
 * No consequence to show. The empty regions add no space: the last field ends at the body's own
 * padding, not 16px above it.
 */
export const SelectedWorkspaces = meta.story({
	play: async () => {
		const dialog = await screen.findByRole("dialog", { name: "Manage access to GPT-5" });
		for (const region of within(dialog).getAllByRole("status")) {
			await expect(region).toBeEmptyDOMElement();
		}
		const body = within(dialog).getAllByRole("status")[0]?.parentElement;
		const visible = [...(body?.children ?? [])].filter(
			(child) => child.getAttribute("role") !== "status",
		);
		const last = visible.at(-1);
		if (body === null || body === undefined || last === undefined) {
			throw new Error("The dialog body and its last field must render.");
		}
		const padding = Number.parseFloat(getComputedStyle(body).paddingBottom);
		await expect(
			body.getBoundingClientRect().bottom - last.getBoundingClientRect().bottom,
		).toBeCloseTo(padding, 0);
	},
});

/**
 * Narrowing a model that every workspace can use. The live region is in the dialog, empty, before
 * the press, so the consequence that the press brings is announced (ARIA22).
 */
export const NarrowingIsAnnounced = meta.story({
	args: { model: { ...model, visibility: "PUBLIC", grantedWorkspaceIds: [10, 11] } },
	play: async () => {
		const dialog = await screen.findByRole("dialog", { name: "Manage access to GPT-5" });
		const regions = within(dialog).getAllByRole("status");
		for (const region of regions) {
			await expect(region).toBeEmptyDOMElement();
		}
		await userEvent.click(within(dialog).getByRole("radio", { name: /Selected workspaces/u }));
		const message = await within(dialog).findByText("New workspaces will need your approval");
		await expect(regions).toContain(message.closest("[role='status']"));
	},
});

export const WorkspaceListError = meta.story({
	args: {
		workspacesError: {
			type: "about:blank",
			title: "Service Unavailable",
			status: 503,
			detail: "The workspace directory is temporarily unavailable.",
		},
		onRetryWorkspaces: fn(),
	},
});

/** At the WCAG 2.2 SC 1.4.10 reflow width (320 px): the dialog must stay inside the viewport. */
export const MobileReflow = meta.story({
	args: {
		model: { ...model, visibility: "PUBLIC", grantedWorkspaceIds: [] },
		workspaceOptions: Array.from({ length: 14 }, (_, index) => ({
			id: index + 1,
			displayName: `Workspace ${index + 1}`,
			workspaceSlug: `workspace-${index + 1}`,
		})),
	},
	parameters: {
		chromatic: { viewports: [320, 375, 768] },
	},
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await userEvent.click(await screen.findByRole("radio", { name: /^Selected workspaces/iu }));
		await screen.findByRole("button", { name: /save access/iu });
		await expectDialogFitsViewport();
	},
});
