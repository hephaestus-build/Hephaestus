import { z } from "zod";
import { readNames } from "#src/context/queries/reads.ts";
import {
	inputBound,
	type Message,
	type Reply,
	type ResponseTool,
} from "#src/reviews/runs/investigate.ts";
import type { Java } from "#src/reviews/workflows/contract/boundary.ts";
import { WorkflowError } from "./channel.ts";
import { withImages, type ImageInput } from "./images.ts";
import { id, type Start } from "./schema.ts";
import { bounded, type Host, policy, sha, within } from "./transport.ts";

export const grant = z.union([
	z.strictObject({
		state: z.literal("granted"),
		lease: id,
		expires: z.iso.datetime(),
		// What Java froze for this call about its model.
		maxOutput: z.int().positive(),
		answerTool: z.boolean(),
		imageTokens: z.int().positive().optional(),
	}),
	z.strictObject({ state: z.literal("waiting"), retryAt: z.iso.datetime() }),
]);
const sendable = z.strictObject({
	state: z.literal("send"),
	// Java decides where a request may go, also whether plain HTTP is permitted: EgressPolicy.
	url: z.url({ protocol: /^https?$/u }),
	model: id,
	key: z
		.strictObject({ header: z.enum(["authorization", "api-key"]), value: z.string().min(1) })
		.optional(),
});
const refused = z.strictObject({
	ok: z.literal(false),
	reason: z.enum(["unbound", "denied", "stale", "paused"]),
});
const allowed = z.strictObject({ ok: z.literal(true), value: z.unknown() });
const count = z.int().nonnegative();
const completion = z.object({
	choices: z.tuple([
		z.object({
			finish_reason: z.string(),
			message: z.object({ content: z.string().nullish(), tool_calls: z.unknown().optional() }),
		}),
	]),
	usage: z.object({
		prompt_tokens: count,
		completion_tokens: count,
		prompt_tokens_details: z.object({ cached_tokens: count.optional() }).nullish(),
	}),
});
const toolCall = z.object({
	type: z.literal("function"),
	function: z.object({ name: z.enum(["respond", ...readNames]), arguments: z.string().min(1) }),
});
const oneResponse = z.tuple([toolCall]);
const someCalls = z.tuple([toolCall], toolCall);
const measured = z.strictObject({ input: count, output: count, cached: count, elapsedMs: count });
const reply = z.union([
	z.strictObject({ state: z.literal("usable"), answer: z.string(), usage: measured }),
	z.strictObject({ state: z.literal("truncated"), partial: z.string(), usage: measured }),
	z.strictObject({ state: z.literal("throttled"), cooldownMs: z.int().positive() }),
	z.strictObject({
		state: z.enum(["uncertain", "refused", "failed"]),
		reason: z.enum(["UNCERTAIN", "PROVIDER_FAILED", "MODEL_UNBOUND", "STOPPED"]),
		usage: measured.optional(),
	}),
]);

// A provider that is over its rate refuses the request before it does work. It made no
// answer and no charge. The pool pauses and the same call asks again.
export function providerFailure(response: Response) {
	if (![429, 503, 529].includes(response.status)) {
		return { end: "uncertain", reason: "UNCERTAIN" } as const;
	}
	const retry = response.headers.get("retry-after")?.trim() ?? "";
	const ms = /^\d+$/u.test(retry) ? Number(retry) * 1000 : Date.parse(retry) - Date.now();
	const cooldownMs = Number.isNaN(ms) ? 5000 : Math.max(1, Math.min(ms, 2_147_483_647));
	return { end: "failed", reason: "PROVIDER_FAILED", cooldownMs } as const;
}

/**
 * The permission to send one request, with the address and the key of its provider. Use it for that request only: no
 * step, storage, receipt, error or log may contain it.
 */
export type Permission = z.infer<typeof sendable>;
export function permitted(answer: unknown): Permission {
	const parsed = sendable.safeParse(answer);
	if (!parsed.success) {
		// The fault can quote the answer, so it does not leave this function.
		throw new Error("Invalid response");
	}
	return parsed.data;
}
// The engine must not follow a redirect: Java checked only this address.
export function providerRequest({ key }: Permission, body: object, signal?: AbortSignal) {
	return {
		method: "POST",
		redirect: "manual",
		...(signal === undefined ? {} : { signal }),
		headers: {
			"content-type": "application/json",
			...(key === undefined
				? {}
				: { [key.header]: key.header === "authorization" ? `Bearer ${key.value}` : key.value }),
		},
		body: JSON.stringify(body),
	} satisfies RequestInit;
}

// What the images of a review can cost, for the plan of its prompt. Java counts again when it reserves.
export const imageBudget = (images: readonly ImageInput[], imageTokens = 0) =>
	images.length * (imageTokens + 256);

export async function purchase(
	res: Pick<
		Extract<z.infer<typeof grant>, { state: "granted" }>,
		"maxOutput" | "answerTool" | "imageTokens"
	>,
	messages: readonly Message[],
	authorize: () => Promise<unknown>,
	send: (url: string, init: RequestInit) => Promise<Response>,
	replaying = false,
	tool?: ResponseTool,
	images: readonly ImageInput[] = [],
): Promise<z.infer<typeof reply>> {
	// A repeated dispatch must reconcile, even if the first reply was lost.
	try {
		const prompt = await withImages(messages, images, res.imageTokens);
		const dispatch = await authorize();
		const refusal = refused.safeParse(dispatch);
		if (refusal.success) {
			if (replaying) {
				return { state: "uncertain", reason: "UNCERTAIN" };
			}
			// An admin stopped the instance between the grant and this call, so nothing was sent.
			return {
				state: "refused",
				reason: refusal.data.reason === "paused" ? "STOPPED" : "MODEL_UNBOUND",
			};
		}
		const permission = permitted(allowed.parse(dispatch).value);
		const started = Date.now();
		const request = res.answerTool ? tool : undefined;
		const r = await send(
			permission.url,
			providerRequest(permission, {
				model: permission.model,
				messages: prompt,
				...(request === undefined ? {} : { ...request, temperature: 0.2 }),
				max_tokens: res.maxOutput,
				stream: false,
			}),
		);
		if (!r.ok) {
			const { cooldownMs } = providerFailure(r);
			return cooldownMs === undefined
				? { state: "uncertain", reason: "UNCERTAIN" }
				: { state: "throttled", cooldownMs };
		}
		return await providerResult(r, started, request);
	} catch {
		return { state: "uncertain", reason: "UNCERTAIN" };
	}
}
// A connection that sends nothing more must end. A complete answer at the output maximum
// of a slow model takes many minutes.
export const providerTimeoutMs = 1_500_000;
const purchasePolicy = { ...policy, timeout: "30 minutes" } as const;

export async function invocation(
	owner: { workspace: string; run: string; mode: Start["mode"] },
	path: string[],
) {
	return sha(JSON.stringify([owner.workspace, owner.run, owner.mode, path]));
}
// The server can be busy for a moment, for example when another writer holds the review. The provider has no request
// yet, so asking again until the reservation ends cannot buy an answer twice.
async function permit(host: Host, key: string, info: Java["dispatch"]["request"], expires: string) {
	for (;;) {
		try {
			return await host.request("dispatch", key, info);
		} catch (error) {
			if (Date.now() + 1000 >= Date.parse(expires)) {
				throw error;
			}
			await scheduler.wait(1000);
		}
	}
}
export async function model(
	host: Host,
	path: string[],
	role: string,
	messages: readonly Message[],
	version?: string,
	onCall?: (call: string) => void,
	tool?: ResponseTool,
	images: readonly ImageInput[] = [],
): Promise<Reply> {
	const inputDigest = await sha(JSON.stringify([version, role, messages, tool]));
	const call = await invocation({ ...host.binding, mode: host.mode }, path);
	onCall?.(call);
	const original = await host.step.do(`input-${call}`, policy, async () => inputDigest);
	if (original !== inputDigest) {
		throw new WorkflowError("WORKFLOW_FAILED");
	}
	let number = 1;
	let failed = false;
	let lost = 0;
	const maxInput = inputBound(messages, tool);
	if (maxInput > 512_000) {
		throw new WorkflowError("RESOURCE_LIMIT");
	}

	for (let i = 0; ; i += 1) {
		await host.active();
		if (Date.now() >= host.deadline) {
			throw new WorkflowError("TIME_LIMIT");
		}
		const attempt = { owner: host.owner, call, attempt: number, inputDigest };
		const key = `${call}-${number}`;
		const res = await host.java(
			"reserve",
			`${key}-${i}`,
			{
				...attempt,
				...(version === undefined ? {} : { version }),
				role,
				maxInput,
				...(images.length === 0 ? {} : { images: images.length }),
			},
			grant,
		);
		if (res.state === "waiting") {
			// The reservation can wait on a lock longer than the requested delay.
			const remaining = Date.parse(res.retryAt) - Date.now();
			const left = host.deadline - Date.now();
			await host.step.sleep(`capacity-${call}-${i}`, Math.max(1, Math.min(remaining, left)));
			continue;
		}
		const { lease } = res;
		const info = { ...attempt, lease };
		const raw = await host.step.do(`provider-${key}`, purchasePolicy, async (ctx) => {
			await host.active();
			const limit = Math.max(1, Math.min(providerTimeoutMs, host.deadline - Date.now()));
			return JSON.stringify(
				await within(limit, async (signal) =>
					purchase(
						res,
						messages,
						async () => permit(host, key, info, res.expires),
						async (url, init) => host.env.PROVIDER.fetch(url, { ...init, signal }),
						ctx.attempt > 1,
						tool,
						images,
					),
				),
			);
		});
		const result = reply.parse(JSON.parse(raw));
		const recorded = z.strictObject({ recorded: z.literal(true) });
		if (result.state === "throttled") {
			const { cooldownMs } = result;
			await host.java(
				"settle",
				key,
				{ ...info, end: "failed", reason: "PROVIDER_FAILED", cooldownMs },
				recorded,
			);
			// The reservation waits while the pool pauses. A rate limit never ends a check.
			number += 1;
			continue;
		}
		if (result.state === "truncated") {
			const { usage, partial } = result;
			await host.java(
				"settle",
				key,
				{ ...info, end: "failed", reason: "ANSWER_TOO_LONG", usage },
				recorded,
			);
			return { partial };
		}
		if (result.state !== "usable") {
			const { state: end, reason, usage } = result;
			await host.java(
				"settle",
				key,
				end === "uncertain" ? { ...info, end, reason } : { ...info, end, reason, usage },
				recorded,
			);
			// The same input failed twice with a measurement. A third request cannot differ.
			if (!failed && end === "failed" && reason === "PROVIDER_FAILED") {
				failed = true;
				number += 1;
				continue;
			}
			// A lost connection says nothing about the next request. After three in a row the
			// provider is down, and the check ends with that reason.
			if (end === "uncertain" && lost < 2) {
				lost += 1;
				await host.step.sleep(`lost-${call}-${number}`, lost === 1 ? 1000 : 60_000);
				number += 1;
				continue;
			}
			throw new WorkflowError(reason);
		}
		await host.java(
			"settle",
			key,
			{
				...info,
				end: "usable",
				usage: result.usage,
				response: { id: call, digest: await sha(result.answer) },
			},
			recorded,
		);
		return { answer: result.answer };
	}
}

function toolAnswer(calls: unknown, structured: ResponseTool) {
	const parsed = someCalls.safeParse(calls);
	if (parsed.success) {
		const [first, ...others] = parsed.data;
		// A model can ask for several reads at once. It gets the first, and can ask for the others again.
		if (others.length > 0 && parsed.data.some((call) => call.function.name === "respond")) {
			return;
		}
		const { name, arguments: args } = first.function;
		if (name === "respond") {
			return args;
		}
		if (structured.tools.some((tool) => tool.function.name === name)) {
			let input: unknown;
			try {
				input = JSON.parse(args);
			} catch {
				input = undefined;
			}
			const fields = z.record(z.string(), z.unknown()).safeParse(input);
			const request =
				fields.success && !("op" in fields.data) ? { op: name, ...fields.data } : { op: name };
			return JSON.stringify(request);
		}
	}
}
async function providerResult(
	r: Response,
	started: number,
	structured?: ResponseTool,
): Promise<z.infer<typeof reply>> {
	const {
		choices: [choice],
		usage,
	} = completion.parse(await bounded(r));
	const cached = usage.prompt_tokens_details?.cached_tokens ?? 0;
	if (cached > usage.prompt_tokens || !usage.completion_tokens) {
		throw new Error("Invalid response");
	}
	const totals = {
		input: usage.prompt_tokens,
		output: usage.completion_tokens,
		cached,
		elapsedMs: Date.now() - started,
	};
	const { content, tool_calls } = choice.message;
	if (
		structured &&
		(content == null || content === "") &&
		["stop", "tool_calls"].includes(choice.finish_reason)
	) {
		const answer = toolAnswer(tool_calls, structured);
		if (answer !== undefined) {
			return { state: "usable", answer, usage: totals };
		}
	}
	if (choice.finish_reason === "length") {
		const call = oneResponse.safeParse(tool_calls);
		const partial =
			call.success && call.data[0].function.name === "respond"
				? call.data[0].function.arguments
				: (content ?? "");
		return { state: "truncated", partial, usage: totals };
	}
	if (
		structured ||
		choice.finish_reason !== "stop" ||
		content == null ||
		content === "" ||
		tool_calls != null
	) {
		return {
			state: choice.finish_reason === "error" ? "failed" : "refused",
			reason: "PROVIDER_FAILED",
			usage: totals,
		};
	}
	return { state: "usable", answer: content, usage: totals };
}
