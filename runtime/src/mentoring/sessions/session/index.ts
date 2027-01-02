import { BACKGROUND_CONTEXT as cx } from "@earendil-works/chord/context";
import { openAICompletionsApi } from "@earendil-works/pi-ai/api/openai-completions.lazy";
import { createModels, createProvider } from "@earendil-works/pi-ai/models";
import { getCurrentTools } from "@earendil-works/pi-ai/utils/transcript";
import {
	type ConversationId,
	Harness,
	type HarnessOptions,
	type HarnessSettings,
	type ToolRegistration,
} from "@earendil-works/pi-durable";
import { openDurableObjectSqliteStorage } from "@earendil-works/pi-durable/storage/sqlite/cloudflare";
import { z } from "zod";

import { sha } from "#src/platform/runtime/transport.ts";

export { BACKGROUND_CONTEXT as cx } from "@earendil-works/chord/context";

export async function openSession(
	storage: DurableObjectStorage,
	options: Omit<HarnessOptions, "settings"> & { settings?: HarnessSettings },
	resume = true,
) {
	const session = await Harness.open(
		await openDurableObjectSqliteStorage(storage, { prefix: "pi_" }),
		{
			...options,
			settings: {
				...options.settings,
				stream: { ...options.settings?.stream, maxRetries: 0 },
				retry: options.settings?.retry ?? { enabled: false },
			},
		},
		cx,
	);
	if (resume) {
		session.resume();
	}
	return session;
}

export async function conversation(
	session: Harness,
	id: ConversationId | undefined,
	systemPrompt: string,
	modelId: string,
	tools?: ToolRegistration[],
	// How often the model may use tools before one input ends without an answer. Unset, nothing ends it.
	maxTurns?: number,
) {
	if (id !== undefined) {
		const room = await session.conversation(id, cx);
		if (!room) {
			throw new Error("Missing session conversation");
		}
		return room;
	}
	return session.createConversation(
		{
			ownership: { kind: "ownerless" },
			agent: { model: { provider: "gw", modelId }, instructions: systemPrompt, tools, maxTurns },
		},
		cx,
	);
}

const transcript = z.object({
	messages: z.array(
		z.custom<{ role: string }>((one) => typeof one === "object" && one !== null && "role" in one),
	),
});
// The last message of a request, and whether the model gets tools. Pi declares the tools in system messages.
// Only a request that sums up a conversation has none.
export function requested(context: unknown) {
	const { messages } = transcript.parse(context);
	return { last: messages.at(-1) ?? {}, tools: getCurrentTools(messages).length > 0 };
}

const usual = { contextWindow: 120_000, maxTokens: 8192 };
// The gateway resolves the actual model and credentials after reserving the call.
// `sizes` are the model's own context and answer sizes, where the caller knows them.
export function sessionModels(
	ids: string | string[],
	send: (request: Request, call: string, modelId: string, context: unknown) => Promise<Response>,
	sizes = usual,
) {
	const models = createModels();
	const api = openAICompletionsApi();
	// Pi persists both the provider session id and the transcript before it requests a completion.
	const transport =
		(modelId: string, sessionId: string | undefined, context: unknown): typeof globalThis.fetch =>
		async (input, init) => {
			if (sessionId === undefined || sessionId.length === 0) {
				throw new Error("Missing provider session");
			}
			const call = await sha(JSON.stringify([modelId, sessionId, context]));
			return send(new Request(input, init), call, modelId, context);
		};
	models.setProvider(
		createProvider({
			id: "gw",
			baseUrl: "https://model.invalid/v1",
			auth: { apiKey: { name: "runtime", resolve: async () => ({ auth: { apiKey: "runtime" } }) } },
			models: (typeof ids === "string" ? [ids] : ids).map(
				(modelId) =>
					({
						id: modelId,
						provider: "gw",
						baseUrl: "https://model.invalid/v1",
						name: modelId,
						api: "openai-completions",
						reasoning: false,
						input: ["text"],
						cost: { input: 0, output: 0, cacheRead: 0, cacheWrite: 0 },
						...sizes,
					}) as const,
			),
			api: {
				stream: (model, context, options) =>
					api.stream(model, context, {
						...options,
						fetch: transport(model.id, options?.sessionId, context),
						maxRetries: 0,
					}),
				streamSimple: (model, context, options) =>
					api.streamSimple(model, context, {
						...options,
						fetch: transport(model.id, options?.sessionId, context),
						maxRetries: 0,
					}),
			},
		}),
	);
	return models;
}
