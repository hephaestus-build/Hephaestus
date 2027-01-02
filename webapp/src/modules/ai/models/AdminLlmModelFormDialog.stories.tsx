import { expect, fn, screen, userEvent, within, mocked } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { renderDialog } from "@/stories/DialogExample";

import type { LlmModel } from "@/api/types.gen";
import { DATA_HANDLING_DEFS } from "@/domain/learning/data-handling-defs";
import { expectSettledVisible } from "@/stories/overlay";
import {
	expectControlOnScreen,
	expectDialogBodyScrolls,
	expectDialogFitsViewport,
} from "@/stories/reflow";

import {
	AdminLlmModelFormDialog,
	type AdminLlmModelFormDialogProps,
} from "./AdminLlmModelFormDialog";
import type { WorkspaceOption } from "./workspace-options";

const mockModel: LlmModel = {
	dataHandlingTier: "CLOUD",
	operatedBy: "PROVIDER",
	dataHandlingNote: "EU region, zero-retention agreement renews 2027-01",
	id: 1,
	slug: "gpt-5-eu",
	displayName: "GPT-5",
	upstreamModelId: "gpt-5",
	connectionId: 1,
	connectionDisplayName: "OpenAI production",
	enabled: true,
	readiness: "READY",
	reasoningEffort: "MEDIUM",
	visibility: "GRANTED",
	grantedWorkspaceIds: [1],
	currentPrice: {
		id: 1,
		pricingMode: "PRICED",
		per1mInputUsd: 3,
		per1mOutputUsd: 15,
		currency: "USD",
		effectiveFrom: new Date("2026-05-01T00:00:00Z"),
	},
	limits: {
		contextWindow: 1_050_000,
		contextWindowSource: "CATALOG",
		maxOutputTokens: 128_000,
		maxOutputTokensSource: "CATALOG",
		bounded: true,
	},
	createdAt: new Date("2026-05-01T10:00:00Z"),
};

/** A self-hosted model whose server reports only its context window. */
const selfHostedModel: LlmModel = {
	...mockModel,
	id: 3,
	slug: "gpt-oss",
	displayName: "gpt-oss-120b",
	upstreamModelId: "openai/gpt-oss-120b",
	limits: {
		contextWindow: 131_072,
		contextWindowSource: "DISCOVERED",
		maxOutputTokens: 16_384,
		maxOutputTokensSource: "DERIVED",
		bounded: true,
	},
};

/** A model whose provider reports no limits, and that no admin has given any. */
const unboundedModel: LlmModel = {
	...selfHostedModel,
	id: 4,
	limits: { bounded: false },
};

/** A model from before data handling could be declared: no operator, still saveable. */
const legacyModel: LlmModel = {
	...mockModel,
	id: 2,
	slug: "gpt-4-legacy",
	displayName: "GPT-4 (legacy)",
	dataHandlingTier: "UNDECLARED",
	operatedBy: undefined,
	dataHandlingNote: undefined,
};

const mockWorkspaces: WorkspaceOption[] = [
	{ id: 1, displayName: "Example Workspace", workspaceSlug: "example-workspace" },
	{ id: 2, displayName: "Acme Corp", workspaceSlug: "acme" },
];

/**
 * The admin declares who operates the model and the form derives the tier developers will see,
 * previewed live with the same badge and guarantee rows the developer's page renders. Rejected
 * alternatives: a tier picker (an admin would pick the label that sounds best rather than the fact
 * the agreement states) and inferring the tier from the connection's hostname (a gateway can front
 * anything). "Not declared" stays saveable so an instance upgraded from before the declaration
 * keeps running practice reviews; it is a warning, never a block.
 */
const meta = preview.meta({
	component: AdminLlmModelFormDialog,
	render: renderDialog(AdminLlmModelFormDialog),
	parameters: { docs: isolatedDocs, layout: "centered" },
	args: {
		open: true,
		onOpenChange: fn(),
		editing: null,
		workspaceOptions: mockWorkspaces,
		probedModelIds: ["gpt-5", "gpt-5-mini"],
		pending: false,
		onSave: fn<AdminLlmModelFormDialogProps["onSave"]>(),
	},
});

async function fillIdentity(dialog: HTMLElement) {
	await userEvent.type(within(dialog).getByLabelText("Display name"), "GPT-5");
	await userEvent.type(within(dialog).getByLabelText("Upstream model ID"), "gpt-5");
}

export const Default = meta.story();

export const AddModel = meta.story({
	play: async ({ args }) => {
		const dialog = await screen.findByRole("dialog");
		within(dialog).getByRole("radiogroup", { name: "Operated by" });
		await expectSettledVisible(within(dialog).getByText("Not declared"));

		await fillIdentity(dialog);
		await userEvent.click(within(dialog).getByRole("radio", { name: "A provider" }));
		await userEvent.click(within(dialog).getByRole("button", { name: /^add model$/iu }));
		await expect(args.onSave).toHaveBeenCalledOnce();
	},
});

export const DeclaredPreview = meta.story({
	play: async ({ args }) => {
		const dialog = await screen.findByRole("dialog");
		await fillIdentity(dialog);
		await userEvent.click(within(dialog).getByRole("radio", { name: "A provider" }));

		await expectSettledVisible(within(dialog).getByText("Cloud"));
		// The preview's guarantee rows are the only definition list in the form.
		const rows = within(dialog).getAllByRole("term");
		await expect(rows.map((row) => row.textContent)).toStrictEqual(
			DATA_HANDLING_DEFS.CLOUD.facts.map((fact) => fact.term),
		);

		await userEvent.click(within(dialog).getByRole("button", { name: /^add model$/iu }));
		await expect(args.onSave).toHaveBeenCalledOnce();
		await expect(mocked(args.onSave).mock.calls[0]?.[0].metadata).toMatchObject({
			operatedBy: "PROVIDER",
		});
	},
});

export const EditModel = meta.story({
	args: { editing: mockModel },
	play: async () => {
		const dialog = await screen.findByRole("dialog");
		await expect(within(dialog).getByRole("radio", { name: "A provider" })).toBeChecked();
		await expectSettledVisible(within(dialog).getByText("Cloud"));
	},
});

/** Every step of the save runs under its own button's label, and Cancel still closes the form. */
export const Submitting = meta.story({
	args: { editing: mockModel, pending: true },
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

/**
 * A declared row holds only its exact tier, so re-declaring a model drops it out of every row that
 * held it. The form cannot see bindings, so the warning follows the tier change, not a binding.
 */
export const RedeclareLeavesRows = meta.story({
	args: { editing: mockModel },
	play: async () => {
		const dialog = await screen.findByRole("dialog");
		await expect(within(dialog).queryByText(/stop serving/u)).not.toBeInTheDocument();

		await userEvent.click(within(dialog).getByRole("radio", { name: "Your organization" }));
		await expectSettledVisible(
			within(dialog).getByText("Assignments holding this model as Cloud stop serving"),
		);

		await userEvent.click(within(dialog).getByRole("radio", { name: "A provider" }));
		await expect(within(dialog).queryByText(/stop serving/u)).not.toBeInTheDocument();
	},
});

export const EditLegacyUndeclared = meta.story({
	args: { editing: legacyModel },
	play: async ({ args }) => {
		const dialog = await screen.findByRole("dialog");
		for (const name of ["Your organization", "A provider"]) {
			await expect(within(dialog).getByRole("radio", { name })).not.toBeChecked();
		}
		await expectSettledVisible(within(dialog).getByText("Not declared"));
		// The undeclared row takes any model, so declaring one leaves no row behind.
		await userEvent.click(within(dialog).getByRole("radio", { name: "Your organization" }));
		await expect(within(dialog).queryByText(/stop serving/u)).not.toBeInTheDocument();
		await userEvent.click(within(dialog).getByRole("button", { name: "Leave undeclared" }));
		await userEvent.click(within(dialog).getByRole("button", { name: /save changes/iu }));
		await expect(args.onSave).toHaveBeenCalledOnce();
	},
});

export const ReasoningEffortProviderDefault = meta.story({
	args: { editing: { ...mockModel, reasoningEffort: undefined } },
	play: async () => {
		const dialog = await screen.findByRole("dialog");
		await userEvent.click(within(dialog).getByRole("button", { name: "Limits and capabilities" }));
		await expect(
			await within(dialog).findByRole("combobox", { name: "Reasoning effort" }),
		).toHaveTextContent("Provider default");
	},
});

export const ReasoningEffortExtraHigh = meta.story({
	args: { editing: { ...mockModel, reasoningEffort: "XHIGH" } },
	play: async () => {
		const dialog = await screen.findByRole("dialog");
		await userEvent.click(within(dialog).getByRole("button", { name: "Limits and capabilities" }));
		await expect(
			await within(dialog).findByRole("combobox", { name: "Reasoning effort" }),
		).toHaveTextContent("Extra high");
	},
});

export const EditKeepsAccessSeparate = meta.story({
	args: { editing: mockModel },
	play: async () => {
		await expect(screen.queryByText("Initial workspace access")).not.toBeInTheDocument();
	},
});

export const ValidationError = meta.story({
	play: async () => {
		await userEvent.click(await screen.findByRole("button", { name: /add model/iu }));
		await expectSettledVisible(await screen.findByText(/enter a display name/iu));
		await expectSettledVisible(await screen.findByText(/enter the upstream model ID/iu));
	},
});

/** Token limits are an exception to tune, not a step to complete, so they wait behind a disclosure. */
export const AdvancedDisclosure = meta.story({
	play: async () => {
		const dialog = await screen.findByRole("dialog");
		await expect(within(dialog).queryByLabelText(/^Context window/u)).not.toBeInTheDocument();

		await userEvent.click(within(dialog).getByRole("button", { name: "Limits and capabilities" }));
		const contextWindow = await within(dialog).findByLabelText(/^Context window/u);
		await fillIdentity(dialog);
		await userEvent.type(contextWindow, "3000000000");
		await userEvent.click(within(dialog).getByRole("button", { name: "Limits and capabilities" }));
		await userEvent.click(within(dialog).getByRole("button", { name: /^add model$/iu }));

		// The invalid field cannot hide: the disclosure reopens on the error it holds.
		const reopened = await within(dialog).findByLabelText(/^Context window/u);
		await expect(reopened).toHaveAttribute("aria-invalid", "true");
		await expectSettledVisible(await within(dialog).findByText(/tokens or fewer/u));
	},
});

/** Each limit names its source; a blank field keeps the provider's value and saves nothing over it. */
export const DiscoveredLimits = meta.story({
	args: { editing: selfHostedModel },
	play: async ({ args }) => {
		const dialog = await screen.findByRole("dialog");
		await userEvent.click(within(dialog).getByRole("button", { name: "Limits and capabilities" }));
		await expectSettledVisible(await within(dialog).findByText(/The provider reports 131,072/u));
		await expect(
			within(dialog).getByText(/16,384: a quarter of the context window/u),
		).toBeVisible();
		await expect(within(dialog).getByLabelText(/^Context window/u)).toHaveAttribute(
			"placeholder",
			"131072",
		);

		await userEvent.click(within(dialog).getByRole("button", { name: /^save changes$/iu }));
		await expect(mocked(args.onSave).mock.calls[0]?.[0].metadata).toMatchObject({
			clearContextWindow: true,
			clearMaxOutputTokens: true,
		});
	},
});

/** A model that reads images carries what one image can cost; clearing it stops the images. */
export const ReadsImages = meta.story({
	args: { editing: { ...mockModel, imageTokens: 1600 } },
	play: async ({ args }) => {
		const dialog = await screen.findByRole("dialog");
		await userEvent.click(within(dialog).getByRole("button", { name: "Limits and capabilities" }));
		const imageTokens = await within(dialog).findByLabelText(/^Input tokens per image/u);
		await expect(imageTokens).toHaveValue("1,600");
		await userEvent.clear(imageTokens);
		await userEvent.click(within(dialog).getByRole("button", { name: /^save changes$/iu }));
		await expect(mocked(args.onSave).mock.calls[0]?.[0].metadata).toMatchObject({
			clearImageTokens: true,
		});
	},
});

/** A model that cannot run says so, and opens the two fields that fix it. */
export const LimitsMissing = meta.story({
	args: { editing: unboundedModel },
	play: async () => {
		const dialog = await screen.findByRole("dialog");
		await expectSettledVisible(within(dialog).getByText("This model cannot run yet"));
		await expect(within(dialog).getByLabelText(/^Max output tokens/u)).toBeVisible();
		await expect(within(dialog).getAllByText(/^Unknown\./u)).toHaveLength(2);
	},
});

/**
 * At the WCAG 2.2 SC 1.4.10 reflow width (320 px). Proves `DialogBody`'s bound: only the body
 * scrolls, so the title stays pinned and "Add model" reachable, and the fact cards stack.
 */
export const MobileReflow = meta.story({
	parameters: {
		chromatic: { viewports: [320, 375, 768] },
	},
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		const submit = await screen.findByRole("button", { name: /^add model$/iu });
		await expectDialogFitsViewport();
		await expectDialogBodyScrolls();
		await expectControlOnScreen(submit);
		await expectControlOnScreen(screen.getByRole("button", { name: /^close$/iu }));
	},
});

export const Dark = meta.story({
	args: { editing: legacyModel },
	globals: { theme: "dark" },
	play: async () => {
		const dialog = await screen.findByRole("dialog");
		await expectSettledVisible(within(dialog).getByText("Not declared"));
	},
});

export const ToolChoiceTest = meta.story({
	args: { editing: mockModel, capabilities: { test: { status: "idle" }, onProbe: fn() } },
});
