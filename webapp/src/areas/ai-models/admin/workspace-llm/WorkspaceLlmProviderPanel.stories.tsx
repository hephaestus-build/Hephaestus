import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";
import { ApplyAlertUpdate, expectAlertUpdate } from "@/stories/alert-update";

import type { WorkspaceLlmConnection, WorkspaceLlmModel } from "@/api/types.gen";
import { withStandardPage } from "@/stories/decorators";
import { daysBefore } from "@/stories/story-clock";

import { WorkspaceLlmProviderPanel } from "./WorkspaceLlmProviderPanel";

const openAi: WorkspaceLlmConnection = {
	id: 1,
	slug: "my-openai",
	displayName: "My OpenAI account",
	authMode: "BEARER",
	apiProtocol: "openai-responses",
	purposes: ["PRACTICE_REVIEW", "CONVERSATION"],
	baseUrl: "https://api.openai.com/v1",
	enabled: true,
	hasApiKey: true,
	apiKeyLast4: "ab12",
	createdAt: new Date("2026-06-01T10:00:00Z"),
};

const onPrem: WorkspaceLlmConnection = {
	...openAi,
	id: 2,
	slug: "on-prem-vllm",
	displayName: "On-prem vLLM",
	apiProtocol: "openai-completions",
	baseUrl: "https://vllm.example.test/v1",
	hasApiKey: false,
	apiKeyLast4: undefined,
};

const gpt: WorkspaceLlmModel = {
	id: 10,
	connectionId: openAi.id,
	connectionDisplayName: openAi.displayName,
	slug: "gpt-5-mini",
	displayName: "GPT-5 mini",
	upstreamModelId: "openai/gpt-5-mini",
	brand: "OPENAI",
	dataHandlingTier: "CLOUD",
	operatedBy: "PROVIDER",
	enabled: true,
	readiness: "READY",
	forcedToolChoice: true,
	pricingMode: "PRICED",
	per1mInputUsd: 0.25,
	per1mOutputUsd: 2,
	currency: "USD",
	limits: { contextWindow: 128_000, maxOutputTokens: 16_384, bounded: true },
	createdAt: new Date("2026-06-01T10:00:00Z"),
};

function columnLeft(region: HTMLElement, column: string): number {
	return within(region).getByRole("columnheader", { name: column }).getBoundingClientRect().left;
}

const meta = preview.meta({
	component: WorkspaceLlmProviderPanel,
	parameters: { layout: "fullscreen" },
	decorators: [withStandardPage],
	args: {
		state: { status: "ready", connections: [openAi, onPrem], models: [gpt] },
		registrationAllowed: true,
		testResults: new Map(),
		testingConnectionIds: new Set<number>(),
		writingConnectionIds: new Set<number>(),
		writingModelIds: new Set<number>(),
		onAddConnection: fn(),
		onEditConnection: fn(),
		onTestConnection: fn(),
		onDisconnect: fn(),
		onAddModel: fn(),
		onEditModel: fn(),
		onDeleteModel: fn(),
	},
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Your providers" })).toBeVisible();
		const chat = within(canvas.getByRole("region", { name: "My OpenAI account" }));
		await expect(chat.getByText("Responses API")).toBeVisible();
		await expect(chat.getByText("Key ends in ab12")).toBeVisible();
		await expect(chat.getByRole("table", { name: "Models on My OpenAI account" })).toBeVisible();
		const onPremProvider = within(canvas.getByRole("region", { name: "On-prem vLLM" }));
		await expect(onPremProvider.getByText("Chat Completions API")).toBeVisible();
		await expect(onPremProvider.getByText(", for Practice reviews and Ask Hephaestus")).toHaveClass(
			"sr-only",
		);
		await expect(
			onPremProvider.getByRole("cell", {
				name: "This provider has no models yet.",
			}),
		).toBeVisible();
		await expect(
			onPremProvider.getByRole("button", { name: "Add model to On-prem vLLM" }),
		).toBeVisible();
		const keeps = chat.getByRole("button", { name: "Disconnect My OpenAI account" });
		await expect(keeps).toBeDisabled();
		await expect(keeps).toHaveAccessibleDescription("To disconnect, delete its models first.");
		await expect(chat.getByText("To disconnect, delete its models first.")).toBeVisible();
		await expect(
			onPremProvider.getByRole("button", { name: "Disconnect On-prem vLLM" }),
		).toBeEnabled();
		await expect(onPremProvider.queryByText("To disconnect, delete its models first.")).toBeNull();
		for (const column of ["Data handling", "Price", "Status", "Actions"]) {
			await expect(columnLeft(canvas.getByRole("region", { name: "On-prem vLLM" }), column)).toBe(
				columnLeft(canvas.getByRole("region", { name: "My OpenAI account" }), column),
			);
		}
	},
});

export const KeyRefused = meta.story({
	args: {
		state: {
			status: "ready",
			connections: [{ ...openAi, keyRefusedAt: daysBefore(3) }, onPrem],
			models: [gpt],
		},
	},
	play: async ({ canvas }) => {
		const refused = within(canvas.getByRole("region", { name: "My OpenAI account" }));
		await expect(
			refused.getByText("The provider refuses the API key of “My OpenAI account”"),
		).toBeVisible();
		await expect(refused.getByText("3 days ago")).toBeVisible();
		const accepted = within(canvas.getByRole("region", { name: "On-prem vLLM" }));
		await expect(accepted.queryByText(/First refused/u)).toBeNull();
	},
});

export const ProviderOff = meta.story({
	args: {
		state: {
			status: "ready",
			connections: [{ ...openAi, enabled: false }, onPrem],
			// The server answers CONNECTION_OFF for every model on a connection that is off.
			models: [{ ...gpt, readiness: "CONNECTION_OFF" }],
		},
	},
	play: async ({ canvas }) => {
		const off = within(canvas.getByRole("region", { name: "My OpenAI account" }));
		await expect(off.getByText("Off")).toBeVisible();
		await expect(off.getByRole("cell", { name: "Connection off" })).toBeVisible();
		await expect(off.queryByText("Ready")).toBeNull();
		const on = within(canvas.getByRole("region", { name: "On-prem vLLM" }));
		await expect(on.queryByText("Off")).toBeNull();
	},
});

export const Empty = meta.story({
	args: { state: { status: "ready", connections: [], models: [] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Your providers" })).toBeVisible();
		await expect(canvas.getByText("Connect your own provider")).toBeVisible();
		await expect(canvas.getAllByRole("button", { name: "Add provider" })).toHaveLength(1);
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("button")).toBeNull();
		await expect(canvas.queryByRole("status")).toBeNull();
	},
});

export const LoadFailed = meta.story({
	args: {
		state: {
			status: "error",
			pending: false,
			error: { status: 503, title: "Unavailable" },
			onRetry: fn(),
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not load your AI providers")).toBeVisible();
		await expect(canvas.queryByText("Connect your own provider")).toBeNull();
	},
});

export const RegistrationBlocked = meta.story({
	args: { registrationAllowed: false },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("New workspace providers and models are disabled")).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Add provider" })).toBeNull();
		await expect(canvas.queryByRole("button", { name: /^Add model/u })).toBeNull();
		await expect(canvas.getByRole("button", { name: "Edit My OpenAI account" })).toBeEnabled();
		await expect(canvas.queryByText(/Add a model/u)).toBeNull();
	},
});

export const EmptyRegistrationBlocked = meta.story({
	args: { registrationAllowed: false, state: { status: "ready", connections: [], models: [] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No workspace providers")).toBeVisible();
		await expect(
			canvas.getByText("Ask an instance admin to allow new providers and models."),
		).toBeVisible();
		await expect(canvas.queryByText("Connect your own provider")).toBeNull();
		await expect(canvas.queryByRole("button", { name: "Add provider" })).toBeNull();
	},
});

export const TestResults = meta.story({
	args: {
		testResults: new Map([
			[openAi.id, { status: "answered", result: { reachable: true, modelCount: 12 } }],
			[
				onPrem.id,
				{
					status: "answered",
					result: { reachable: false, modelCount: 0, statusCode: 404, message: "HTTP 404" },
				},
			],
		]),
	},
	render: (args) => (
		<ApplyAlertUpdate>
			{(updated) => (
				<WorkspaceLlmProviderPanel {...args} testResults={updated ? args.testResults : new Map()} />
			)}
		</ApplyAlertUpdate>
	),
	play: async ({ canvas, userEvent }) => {
		const chat = within(canvas.getByRole("region", { name: "My OpenAI account" }));
		await expectAlertUpdate(chat, "Connected. 12 models available.", async () =>
			userEvent.click(canvas.getByRole("button", { name: "Apply update" })),
		);
		const onPremProvider = within(canvas.getByRole("region", { name: "On-prem vLLM" }));
		await expect(onPremProvider.getByRole("alert")).toHaveTextContent("HTTP 404");
		await expect(onPremProvider.getByRole("status")).toBeEmptyDOMElement();
	},
});

export const Testing = meta.story({
	args: { testingConnectionIds: new Set([openAi.id]) },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Testing… My OpenAI account" })).toBeDisabled();
		await expect(
			canvas.getByRole("button", { name: "Test connection to On-prem vLLM" }),
		).toBeEnabled();
	},
});

export const RefreshFailed = meta.story({
	args: {
		state: {
			status: "ready",
			connections: [openAi],
			models: [gpt],
			refreshFailure: { error: { status: 503 }, pending: false, onRetry: fn() },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not refresh your AI providers")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeEnabled();
		await expect(canvas.getByRole("table", { name: "Models on My OpenAI account" })).toBeVisible();
	},
});
