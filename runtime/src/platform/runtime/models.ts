import { z } from "zod";
import type { Java } from "#src/reviews/workflows/contract/boundary.ts";
import { readNames } from "../../context/queries/reads.ts";
import {
	inputBound,
	type Message,
	type Reply,
	type ResponseTool,
} from "../../reviews/runs/investigate.ts";
import { WorkflowError } from "./channel.ts";
import { withImages, type ImageInput } from "./images.ts";
import { id, type Start } from "./schema.ts";
import { bounded, type Host, policy, sha, within } from "./transport.ts";

const binding = z.strictObject({ id, digest: id });
export const grant = z.union([
	z.strictObject({
		state: z.literal("granted"),
		lease: id,
		expires: z.iso.datetime(),
		binding,
		// The output maximum of the model that Java froze for this call.
		maxOutput: z.int().positive(),
	}),
	z.strictObject({ state: z.literal("waiting"), retryAt: z.iso.datetime() }),
]);
const config = z.record(
	id,
	z.strictObject({
		model: id,
		url: z.url(),
		key: z.string().optional(),
		answerTool: z.boolean().optional(),
		imageTokens: z.int().positive().max(512_000).optional(),
	}),
);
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
const oneResponse = z.tuple([
	z.object({
		type: z.literal("function"),
		function: z.object({ name: z.enum(["respond", ...readNames]), arguments: z.string().min(1) }),
	}),
]);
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

function configured(bindings: string): z.infer<typeof config> {
	try {
		return config.parse(JSON.parse(bindings));
	} catch {
		return {};
	}
}
// Java selects the binding only after we reserve. Cover any eligible provider and the image label or gap.
export function imageBudget(bindings: string, workspace: string, images: readonly ImageInput[]) {
	if (images.length === 0) {
		return 0;
	}
	let maximum = 0;
	for (const [name, entry] of Object.entries(configured(bindings))) {
		if (!name.includes("/") || name.startsWith(`${workspace}/workspace:`)) {
			maximum = Math.max(maximum, entry.imageTokens ?? 0);
		}
	}
	return images.length * (maximum + 256);
}
export async function resolveModel(
	bindings: string,
	workspace: string,
	ref: z.infer<typeof binding>,
) {
	if (ref.id.includes("/")) {
		return;
	}
	const list = configured(bindings);
	const name = ref.id.startsWith("workspace:") ? `${workspace}/${ref.id}` : ref.id;
	const m = Object.hasOwn(list, name) ? list[name] : undefined;
	if (!m || (await sha(m.model)) !== ref.digest || new URL(m.url).protocol !== "https:") {
		return;
	}
	return m;
}
export async function purchase(
	bindings: string,
	workspace: string,
	res: { binding: z.infer<typeof binding>; expires: string; maxOutput: number },
	messages: readonly Message[],
	authorize: () => Promise<unknown>,
	send: (url: string, init: RequestInit) => Promise<Response>,
	replaying = false,
	tool?: ResponseTool,
	images: readonly ImageInput[] = [],
): Promise<z.infer<typeof reply>> {
	const denied = replaying
		? ({ state: "uncertain", reason: "UNCERTAIN" } as const)
		: ({ state: "refused", reason: "MODEL_UNBOUND" } as const);
	const m = await resolveModel(bindings, workspace, res.binding);
	if (!m) {
		return denied;
	}
	// A repeated dispatch must reconcile, even if the first reply was lost.
	try {
		const prompt = await withImages(messages, images, m.imageTokens);
		const dispatch = await authorize();
		const refusal = z
			.strictObject({
				ok: z.literal(false),
				reason: z.enum(["unbound", "denied", "stale", "paused"]),
			})
			.safeParse(dispatch);
		if (refusal.success) {
			// An admin stopped the instance between the grant and this call, so nothing was sent.
			return refusal.data.reason === "paused" && !replaying
				? { state: "refused", reason: "STOPPED" }
				: denied;
		}
		if (
			!z
				.strictObject({ ok: z.literal(true), value: z.strictObject({ state: z.literal("send") }) })
				.safeParse(dispatch).success
		) {
			throw new Error("Invalid response");
		}
		const started = Date.now();
		const request = m.answerTool === true ? tool : undefined;
		const r = await send(m.url, {
			method: "POST",
			redirect: "manual",
			headers: {
				"content-type": "application/json",
				...(m.key === undefined ? {} : { authorization: `Bearer ${m.key}` }),
			},
			body: JSON.stringify({
				model: m.model,
				messages: prompt,
				...(request === undefined ? {} : { ...request, temperature: 0.2 }),
				max_tokens: res.maxOutput,
				stream: false,
			}),
		});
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
async function permission(
	host: Host,
	key: string,
	info: Java["dispatch"]["request"],
	expires: string,
) {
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
	const maxInput =
		inputBound(messages, tool) + imageBudget(host.env.MODELS, host.binding.workspace, images);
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
			{ ...attempt, ...(version === undefined ? {} : { version }), role, maxInput },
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
						host.env.MODELS,
						host.binding.workspace,
						res,
						messages,
						async () => permission(host, key, info, res.expires),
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
	const parsed = oneResponse.safeParse(calls);
	if (parsed.success) {
		const { name, arguments: args } = parsed.data[0].function;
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
