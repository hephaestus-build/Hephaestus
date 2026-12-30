import { z } from "zod";
import { WorkflowError } from "./channel.ts";
import { inputBound, type Message, type ResponseTool } from "./investigate.ts";
import { id } from "./schema.ts";
import { bounded, type Host, policy, sha } from "./transport.ts";

const binding = z.strictObject({ id, digest: id });
export const grant = z.union([
	z.strictObject({ state: z.literal("granted"), lease: id, expires: z.iso.datetime(), binding }),
	z.strictObject({ state: z.literal("waiting"), retryAt: z.iso.datetime() }),
]);
const config = z.record(
	id,
	z.strictObject({
		model: id,
		url: z.url(),
		key: z.string().optional(),
		answerTool: z.boolean().optional(),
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
		function: z.object({ name: z.literal("respond"), arguments: z.string().min(1) }),
	}),
]);
const measured = z.strictObject({ input: count, output: count, cached: count, elapsedMs: count });
const reply = z.union([
	z.strictObject({ state: z.literal("usable"), answer: z.string(), usage: measured }),
	z.strictObject({
		state: z.enum(["uncertain", "refused", "failed"]),
		reason: z.enum(["UNCERTAIN", "PROVIDER_FAILED", "ANSWER_TOO_LONG", "MODEL_UNBOUND"]),
		usage: measured.optional(),
		cooldownMs: z.int().positive().optional(),
	}),
]);

// A provider can ask the pool to pause without proving whether it charged for this call.
export function providerFailure(response: Response) {
	const uncertain = { end: "uncertain", reason: "UNCERTAIN" } as const;
	if (![429, 503, 529].includes(response.status)) {
		return uncertain;
	}
	const retry = response.headers.get("retry-after")?.trim() ?? "";
	const ms = /^\d+$/u.test(retry) ? Number(retry) * 1000 : Date.parse(retry) - Date.now();
	const cooldownMs = Number.isNaN(ms) ? 5000 : Math.max(1, Math.min(ms, 2_147_483_647));
	return { ...uncertain, cooldownMs };
}

export async function resolveModel(
	bindings: string,
	workspace: string,
	ref: z.infer<typeof binding>,
) {
	let raw: unknown;
	try {
		raw = JSON.parse(bindings);
	} catch {
		return;
	}
	const list = config.safeParse(raw);
	const name = ref.id.startsWith("workspace:") ? `${workspace}/${ref.id}` : ref.id;
	const m = list.success && Object.hasOwn(list.data, name) ? list.data[name] : undefined;
	if (!m || (await sha(m.model)) !== ref.digest || new URL(m.url).protocol !== "https:") {
		return;
	}
	return m;
}
export async function purchase(
	bindings: string,
	workspace: string,
	res: { binding: z.infer<typeof binding>; expires: string },
	messages: readonly Message[],
	authorize: () => Promise<unknown>,
	send: (url: string, init: RequestInit) => Promise<Response>,
	replaying = false,
	tool?: ResponseTool,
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
		const dispatch = await authorize();
		if (
			z
				.strictObject({ ok: z.literal(false), reason: z.enum(["unbound", "denied", "stale"]) })
				.safeParse(dispatch).success
		) {
			return denied;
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
			signal: AbortSignal.timeout(150_000),
			headers: {
				"content-type": "application/json",
				...(m.key === undefined ? {} : { authorization: `Bearer ${m.key}` }),
			},
			body: JSON.stringify({
				model: m.model,
				messages,
				...(request === undefined ? {} : { ...request, temperature: 0.2 }),
				max_tokens: maxOutput,
				stream: false,
			}),
		});
		if (!r.ok) {
			const { end, ...reason } = providerFailure(r);
			return { state: end, ...reason };
		}
		return await providerResult(r, started, request !== undefined);
	} catch {
		return { state: "uncertain", reason: "UNCERTAIN" };
	}
}
const maxOutput = 8192;

export async function invocation(
	owner: { workspace: string; run: string; mode: "official" | "trial" },
	path: string[],
) {
	return sha(JSON.stringify([owner.workspace, owner.run, owner.mode, path]));
}
export async function model(
	host: Host,
	path: string[],
	role: string,
	messages: readonly Message[],
	countRetry: () => void,
	version?: string,
	onCall?: (call: string) => void,
	tool?: ResponseTool,
) {
	const inputDigest = await sha(JSON.stringify([version, role, messages, tool]));
	const call = await invocation({ ...host.binding, mode: host.mode }, path);
	onCall?.(call);
	const original = await host.step.do(`input-${call}`, policy, async () => inputDigest);
	if (original !== inputDigest) {
		throw new WorkflowError("WORKFLOW_FAILED");
	}
	let number = 1;
	const maxInput = inputBound(messages, tool);

	if (maxInput > 512_000) {
		throw new WorkflowError("RESOURCE_LIMIT");
	}
	for (let i = 0; ; i += 1) {
		await host.active();
		const attempt = { owner: host.owner, call, attempt: number, inputDigest };
		const key = `${call}-${number}`;
		const res = await host.java(
			"reserve",
			`${key}-${i}`,
			{ ...attempt, ...(version === undefined ? {} : { version }), role, maxInput, maxOutput },
			grant,
		);
		if (res.state === "waiting") {
			// The reservation can wait on a lock longer than the requested delay.
			const remaining = Date.parse(res.retryAt) - Date.now();
			await host.step.sleep(`capacity-${call}-${i}`, Math.max(1, remaining));
			continue;
		}
		const { lease } = res;
		const info = { ...attempt, lease };
		const raw = await host.step.do(`provider-${key}`, policy, async (ctx) => {
			await host.active();
			return JSON.stringify(
				await purchase(
					host.env.MODELS,
					host.binding.workspace,
					res,
					messages,
					async () => host.request("dispatch", key, info),
					async (url, init) => host.env.PROVIDER.fetch(url, init),
					ctx.attempt > 1,
					tool,
				),
			);
		});
		const result = reply.parse(JSON.parse(raw));
		const recorded = z.strictObject({ recorded: z.literal(true) });
		if (result.state !== "usable") {
			await host.java(
				"settle",
				key,
				{
					...info,
					end: result.state,
					reason: result.reason,
					usage: result.usage,
					cooldownMs: result.cooldownMs,
				},
				recorded,
			);
			if (number === 1 && result.state === "failed" && result.reason === "PROVIDER_FAILED") {
				countRetry();
				number += 1;
				continue;
			}
			throw new WorkflowError(result.reason);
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
		return result.answer;
	}
}

async function providerResult(
	r: Response,
	started: number,
	structured: boolean,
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
		const parsed = oneResponse.safeParse(tool_calls);
		if (parsed.success) {
			return { state: "usable", answer: parsed.data[0].function.arguments, usage: totals };
		}
	}
	if (
		structured ||
		choice.finish_reason !== "stop" ||
		content == null ||
		content === "" ||
		tool_calls != null
	) {
		return {
			state: ["error", "length"].includes(choice.finish_reason) ? "failed" : "refused",
			reason: choice.finish_reason === "length" ? "ANSWER_TOO_LONG" : "PROVIDER_FAILED",
			usage: totals,
		};
	}
	return { state: "usable", answer: content, usage: totals };
}
