import type { StoryContext } from "@storybook/react-vite";
import { expect, fn, screen, userEvent, within } from "storybook/test";
import preview from "#.storybook/preview";

import type { WorkspaceLlmModel } from "@/api/types.gen";

import { WorkspaceLlmModelsTable } from "./WorkspaceLlmModelsTable";

async function openDeleteConfirm(canvas: StoryContext["canvas"], name: RegExp) {
	await userEvent.click(canvas.getByRole("button", { name }));
	return screen.findByRole("alertdialog");
}

const base = {
	connectionId: 1,
	connectionDisplayName: "My OpenAI account",
	enabled: true,
	readiness: "READY",
	forcedToolChoice: true,
	reasoningEffort: "MEDIUM",
	pricingMode: "PRICED",
	per1mInputUsd: 0.25,
	per1mOutputUsd: 2,
	currency: "USD",
	limits: { contextWindow: 400_000, maxOutputTokens: 128_000, bounded: true },
	createdAt: new Date("2026-06-01T10:00:00Z"),
} satisfies Partial<WorkspaceLlmModel>;

/** One model per declared tier, then one that predates the declaration. */
const mockModels: WorkspaceLlmModel[] = [
	{
		...base,
		id: 2,
		slug: "local-llama",
		displayName: "Local Llama",
		upstreamModelId: "local/llama-3-70b",
		dataHandlingTier: "IN_HOUSE",
		operatedBy: "OWN_ORGANISATION",
		enabled: false,
		readiness: "OFF",
		pricingMode: "NO_CHARGE",
		per1mInputUsd: undefined,
		per1mOutputUsd: undefined,
		priceNote: "self-hosted, no cost",
	},
	{
		...base,
		id: 1,
		slug: "gpt-5-mini",
		displayName: "GPT-5 mini",
		upstreamModelId: "openai/gpt-5-mini",
		brand: "OPENAI",
		dataHandlingTier: "CLOUD",
		operatedBy: "PROVIDER",
		dataHandlingNote: "EU region",
	},
	{
		...base,
		id: 4,
		slug: "legacy",
		displayName: "Legacy model",
		upstreamModelId: "legacy/model",
		dataHandlingTier: "UNDECLARED",
	},
];

const meta = preview.meta({
	component: WorkspaceLlmModelsTable,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		providerName: "My OpenAI account",
		apiProtocol: "openai-completions",
		models: mockModels,
		mutatingIds: new Set<number>(),
		onEdit: fn(),
		onDelete: fn(),
	},
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		const rows = canvas.getAllByRole("row").slice(1);
		const tiers = rows.map((row) => within(row).getAllByRole("cell")[1]?.textContent);
		await expect(tiers).toStrictEqual(["In-house", "Cloud", "Not declared"]);
		const gpt = canvas.getByRole("cell", { name: "GPT-5 mini" });
		await expect(gpt.querySelector("img")).not.toBeNull();
		await expect(
			canvas.getByRole("cell", { name: "Local Llama" }).querySelector("svg"),
		).not.toBeNull();
	},
});

export const Empty = meta.story({
	args: { models: [] },
	play: async ({ canvas }) => {
		const table = canvas.getByRole("table", { name: "Models on My OpenAI account" });
		await expect(
			within(table).getByRole("cell", { name: "No models yet. Add a model to use this provider." }),
		).toBeVisible();
	},
});

/** Rows read the server's readiness for each model; the table shows it and decides nothing. */
function withReadiness(...readiness: WorkspaceLlmModel["readiness"][]): WorkspaceLlmModel[] {
	return mockModels.map((model, index) => ({ ...model, readiness: readiness[index] ?? "READY" }));
}

async function expectStatuses(canvas: StoryContext["canvas"], expected: string[]) {
	const rows = canvas.getAllByRole("row").slice(1);
	const status = rows.map((row) => within(row).getAllByRole("cell")[3]?.textContent);
	await expect(status).toStrictEqual(expected);
}

export const ModelOff = meta.story({
	args: { models: withReadiness("OFF") },
	play: async ({ canvas }) => {
		await expectStatuses(canvas, ["Off", "Ready", "Ready"]);
	},
});

/** A model whose limits nobody knows cannot run, and the table says so. */
export const LimitsMissing = meta.story({
	args: { models: withReadiness("OFF", "LIMITS_MISSING") },
	play: async ({ canvas }) => {
		await expectStatuses(canvas, ["Off", "Limits missing", "Ready"]);
	},
});

/** A workspace model with no price cannot be turned on, as in the instance console. */
export const PriceMissing = meta.story({
	args: { models: withReadiness("READY", "PRICE_MISSING") },
	play: async ({ canvas }) => {
		await expectStatuses(canvas, ["Ready", "Price missing", "Ready"]);
	},
});

export const ConnectionOff = meta.story({
	args: { models: withReadiness("CONNECTION_OFF", "CONNECTION_OFF", "CONNECTION_OFF") },
	play: async ({ canvas }) => {
		await expectStatuses(canvas, ["Connection off", "Connection off", "Connection off"]);
	},
});

export const DeleteConfirm = meta.story({
	play: async ({ canvas }) => {
		const dialog = await openDeleteConfirm(canvas, /delete gpt-5 mini/iu);
		within(dialog).getByText(/stop using this model/iu);
	},
});

/** Only a model that reviews cannot require to call its tool gets a badge beside its readiness. */
export const ToolChoice = meta.story({
	args: {
		models: mockModels.map((model, index) => ({
			...model,
			forcedToolChoice: [undefined, false, true][index],
		})),
	},
	play: async ({ canvas }) => {
		await expectStatuses(canvas, ["OffNot tested", "ReadyThe model decides", "Ready"]);
	},
});

/** Reviews on the Messages API always let the model decide, so no row is marked as not tested. */
export const ToolChoiceOnMessagesApi = meta.story({
	args: {
		apiProtocol: "anthropic-messages",
		models: mockModels.map((model) => ({ ...model, forcedToolChoice: undefined })),
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("Not tested")).toBeNull();
	},
});
