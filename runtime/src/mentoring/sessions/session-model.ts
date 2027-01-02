import { z } from "zod";
import { reference, withImages, type ImageInput } from "#src/platform/runtime/images.ts";
import {
	grant,
	imageBudget,
	providerFailure,
	providerTimeoutMs,
	resolveModel,
} from "#src/platform/runtime/models.ts";
import { id } from "#src/platform/runtime/schema.ts";
import {
	boundedText,
	imageInput,
	javaRequest,
	sha,
	within,
	type Env,
	type SessionBinding,
} from "#src/platform/runtime/transport.ts";
import { RefusedError } from "./session/refused.ts";

const positive = z.int().positive();
const chunk = z.object({
	choices: z.array(z.object({ finish_reason: z.string().nullish() })),
	usage: z
		.object({
			prompt_tokens: positive,
			completion_tokens: positive,
			prompt_tokens_details: z
				.object({ cached_tokens: z.int().nonnegative().optional() })
				.nullish(),
		})
		.nullish(),
});

// Pi can consume the stream only once the final usage receipt is durable.
export function readReceipt(stream: string) {
	let usage;
	let finish: string | undefined;
	let ended = false;
	for (const line of stream.split(/\r?\n/u)) {
		if (!line.startsWith("data:")) {
			continue;
		}
		if (ended) {
			throw new Error("Invalid completion");
		}
		const data = line.slice(5).trim();
		if (data === "[DONE]") {
			ended = true;
			continue;
		}
		const item = chunk.parse(JSON.parse(data));
		if (item.usage) {
			if (usage) {
				throw new Error("Repeated usage");
			}
			usage = item.usage;
		}
		for (const choice of item.choices) {
			if (choice.finish_reason != null) {
				finish = choice.finish_reason;
			}
		}
	}
	if (!ended || !usage || finish === undefined) {
		throw new Error("Incomplete receipt");
	}
	const cached = usage.prompt_tokens_details?.cached_tokens ?? 0;
	if (cached > usage.prompt_tokens) {
		throw new Error("Invalid usage");
	}
	return {
		usable: finish === "stop" || finish === "tool_calls",
		input: usage.prompt_tokens,
		output: usage.completion_tokens,
		cached,
	};
}

// The bytes of one request. Java admits no larger one.
export const wire = 512_000;
const prompt = z.looseObject({ messages: z.array(z.unknown()).min(1), stream: z.literal(true) });
const recorded = z.strictObject({ recorded: z.literal(true) });
const authorized = z.strictObject({ state: z.literal("send") });

// An admin stopped the instance. Nothing was sent, and the same call is refused until the release.
export class PausedError extends Error {
	override readonly name = "PausedError";
}
function granted(answer: Awaited<ReturnType<typeof javaRequest>>, what: string): unknown {
	if (answer.ok) {
		return answer.value;
	}
	throw answer.reason === "paused" ? new PausedError(what) : new RefusedError(answer.reason);
}

const asks = 10;
// Java fails a call while somebody writes what the call must hold, and it is then the engine that asks
// again. Without that, one such moment costs the turn a try and leaves its reservation open. Java
// answers a repeated reservation with the same grant, and permits one dispatch only once.
async function reached<T>(ask: () => Promise<T>, signal: AbortSignal) {
	for (let number = 1; ; number += 1) {
		signal.throwIfAborted();
		try {
			return await ask();
		} catch (error) {
			if (number === asks) {
				throw error;
			}
		}
		await scheduler.wait(1000, { signal });
	}
}

export async function waitForGrant(
	request: () => Promise<unknown>,
	signal: AbortSignal,
	wait = async (ms: number) => scheduler.wait(ms, { signal }),
) {
	for (;;) {
		signal.throwIfAborted();
		const result = grant.parse(await request());
		if (result.state === "granted") {
			return result;
		}
		await wait(Math.max(100, Date.parse(result.retryAt) - Date.now()));
	}
}

const user = z.object({ role: z.literal("user") });
const tool = z.object({ role: z.literal("tool"), content: z.string() });
const opened = z.object({
	state: z.literal("opened"),
	item: id,
	partType: id,
	partKey: id,
	version: id,
	image: reference,
});
// Only tool output supplies a reference. A quote in a user or assistant message is never an instruction to fetch.
function imageReads(messages: readonly unknown[]) {
	const reads = [];
	for (const raw of messages) {
		const message = tool.safeParse(raw);
		if (!message.success || !message.data.content.includes('"image":')) {
			continue;
		}
		try {
			const result = opened.safeParse(JSON.parse(message.data.content));
			if (result.success) {
				const { item, partType, partKey, version, image } = result.data;
				// Only an open that asks for the picture returns one.
				reads.push({ image, input: { item, partType, partKey, version, as: "picture" } });
			}
		} catch {
			// Other tools can return plain text.
		}
	}
	return reads;
}
export function metered(
	env: Env,
	storage: DurableObjectStorage,
	binding: SessionBinding,
	call: string,
	// What started the turn of this call. Java stores the tokens of each call with it.
	cause?: object,
	turn?: string,
) {
	const key = `payment:${call}`;
	async function settle(receipt: object) {
		const ack = await javaRequest(env, binding, "settle", call, receipt);
		if (!ack.ok || !recorded.safeParse(ack.value).success) {
			throw new Error("Missing settlement");
		}
		await storage.delete(key);
	}
	return async (request: Request) => {
		const prior = await storage.get<object>(key);
		if (prior) {
			await settle(prior);
			throw new Error("Completion unavailable");
		}
		const input = prompt.parse(await request.json());
		const content = JSON.stringify(input);
		const session = binding.owner.startsWith("session:") ? binding.owner.slice(8) : undefined;
		const owner =
			session === undefined
				? { kind: "case", id: binding.owner.slice(12) }
				: { kind: "session", address: session };
		const images: ImageInput[] = [];
		if (session === undefined || turn !== undefined) {
			for (const { image, input: query } of imageReads(input.messages)) {
				const imageKey = await sha(JSON.stringify([binding.owner, turn, query, image.sha256]));
				const body =
					session === undefined
						? { owner, key: imageKey, input: query }
						: { owner, turn, cause, input: query };
				images.push(imageInput(env, binding, image, imageKey, body));
			}
		}
		const maxInput =
			new TextEncoder().encode(content).length +
			256 +
			imageBudget(env.MODELS, binding.workspace, images);
		if (maxInput > wire) {
			// Pi knows this answer: it sums up the older part of the conversation and asks again.
			return Response.json({ error: { message: "Prompt is too long" } }, { status: 413 });
		}
		// A durable session's role is its kind: `personal` or `shared`.
		const role = session?.slice(0, session.indexOf(":")) ?? "calibration";
		const inputDigest = await sha(content);
		// A rate limit ends one attempt. The next attempt waits while the pool pauses.
		for (let number = 1; ; number += 1) {
			const attempt = { owner, call, attempt: number, inputDigest, cause };
			const res = await waitForGrant(async () => {
				const reservation = await reached(
					async () => javaRequest(env, binding, "reserve", call, { ...attempt, role, maxInput }),
					request.signal,
				);
				return granted(reservation, "Reservation");
			}, request.signal);
			const info = { ...attempt, lease: res.lease };
			const model = await resolveModel(env.MODELS, binding.workspace, res.binding);
			if (!model) {
				await settle({ ...info, end: "refused", reason: "MODEL_UNBOUND" });
				throw new Error("Model unavailable");
			}
			// A user message may follow the tool results. Never split the calls from their results.
			const split = input.messages.length - Number(user.safeParse(input.messages.at(-1)).success);
			const messages =
				images.length === 0
					? input.messages
					: [
							...(await withImages(input.messages.slice(0, split), images, model.imageTokens)),
							...input.messages.slice(split),
						];
			const dispatch = await reached(
				async () => javaRequest(env, binding, "dispatch", call, info),
				request.signal,
			);
			authorized.parse(granted(dispatch, "Dispatch"));
			const result = await within(providerTimeoutMs, async (limit) => {
				const signal = AbortSignal.any([request.signal, limit]);
				return complete(
					env,
					model,
					{ ...input, messages: [...messages] },
					signal,
					call,
					res.maxOutput,
				);
			});
			const receipt = { ...info, ...result.receipt };
			await storage.put(key, receipt);
			await settle(receipt);
			if (result.stream !== undefined) {
				return new Response(result.stream, { headers: { "content-type": "text/event-stream" } });
			}
			if (!("cooldownMs" in result.receipt)) {
				throw new Error("Completion unavailable");
			}
		}
	};
}

async function complete(
	env: Env,
	model: { url: string; key?: string; model: string },
	input: z.infer<typeof prompt>,
	signal: AbortSignal,
	call: string,
	maxOutput: number,
) {
	const started = Date.now();
	try {
		const response = await env.PROVIDER.fetch(model.url, {
			method: "POST",
			redirect: "manual",
			signal,
			headers: {
				"content-type": "application/json",
				...(model.key === undefined ? {} : { authorization: `Bearer ${model.key}` }),
			},
			body: JSON.stringify({
				...input,
				model: model.model,
				n: 1,
				max_tokens: maxOutput,
				max_completion_tokens: undefined,
				stream_options: { include_usage: true },
			}),
		});
		if (!response.ok) {
			return { receipt: providerFailure(response) };
		}
		const stream = await boundedText(response, 4_194_304);
		const { usable, ...counts } = readReceipt(stream);
		const usage = { ...counts, elapsedMs: Date.now() - started };
		if (!usable) {
			return { receipt: { end: "failed", reason: "PROVIDER_FAILED", usage } };
		}
		return {
			stream,
			receipt: { end: "usable", usage, response: { id: call, digest: await sha(stream) } },
		};
	} catch {
		return { receipt: { end: "uncertain", reason: "UNCERTAIN" } };
	}
}
