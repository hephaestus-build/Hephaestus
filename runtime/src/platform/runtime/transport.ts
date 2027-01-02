import type { WorkflowStep } from "cloudflare:workers";
import { z } from "zod";
import type { Calibration } from "#src/evaluation/runs/calibration/index.ts";
import type { Session } from "#src/mentoring/sessions/session/session.ts";
import type { Java } from "#src/reviews/workflows/contract/boundary.ts";
import type { Reason } from "#src/reviews/workflows/contract/kit.ts";
import { WorkflowError } from "./channel.ts";
import type { Run } from "./engine.ts";
import { stripImage, type ImageInput, type ImageRef } from "./images.ts";
import { id, type Start } from "./schema.ts";

export interface Binding {
	workspace: string;
	principal: string;
	generation: number;
	audience: string;
	run: string;
}
export interface Assignment {
	binding: Binding;
	body: Start;
}
export interface Env {
	RUN: DurableObjectNamespace<Run>;
	SESSION: DurableObjectNamespace<Session>;
	CALIBRATION: DurableObjectNamespace<Calibration>;
	FLOW: Workflow<Assignment>;
	/** The objects behind FLOW, whose class is part of workerd. */
	INSTANCES: { getByName: (name: string) => { abort: () => Promise<void> } };
	TOKEN: string;
	JAVA: Fetcher;
	PROVIDER: Fetcher;
	EXECUTOR: Fetcher;
}
export const sha = async (text: string) =>
	new Uint8Array(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(text))).toHex();
export const ownerKey = async (b: Binding) => sha(JSON.stringify([b.workspace, b.run]));
// Ends the work after this time. `AbortSignal.timeout` cannot be cleared, and workerd waits for each
// pending timer when it stops, also when the work ended long ago.
export async function within<T>(ms: number, work: (signal: AbortSignal) => Promise<T>) {
	const limit = new AbortController();
	const timer = setTimeout(() => {
		limit.abort();
	}, ms);
	try {
		return await work(limit.signal);
	} finally {
		clearTimeout(timer);
	}
}
export async function boundedText(message: Request | Response, max = 1_048_576) {
	const stream = message.body;
	if (!stream) {
		throw new WorkflowError("INVALID_ANSWER");
	}
	const reader = stream.getReader();
	const decoder = new TextDecoder("utf-8", { fatal: true });
	let size = 0;
	let raw = "";
	for (;;) {
		const chunk = await reader.read();
		const { done } = chunk;
		const value: unknown = chunk.value;
		if (done) {
			break;
		}
		if (!(value instanceof Uint8Array)) {
			throw new WorkflowError("INVALID_ANSWER");
		}
		size += value.length;
		if (size > max) {
			await reader.cancel();
			throw new WorkflowError("RESOURCE_LIMIT");
		}
		raw += decoder.decode(value, { stream: true });
	}
	return raw + decoder.decode();
}
export async function bounded(message: Request | Response, max = 1_048_576) {
	const body: unknown = JSON.parse(await boundedText(message, max));
	return body;
}

const envelope = z.union([
	z.strictObject({ ok: z.literal(true), value: z.unknown() }),
	z.strictObject({ ok: z.literal(false), reason: id }),
]);
export const policy = {
	retries: { limit: 4, delay: 1000 },
	timeout: "4 minutes",
	sensitive: "output",
} as const;
export type SessionBinding = Omit<Binding, "run"> & {
	owner: string;
	review?: string;
	result?: string;
};
export async function javaRequest(
	env: Env,
	binding: SessionBinding,
	op: keyof Java,
	key: string,
	body: object,
	receive?: Parameters<typeof stripImage>[1],
) {
	const { workspace, principal, generation, audience, owner } = binding;
	const headers = {
		authorization: `Bearer ${env.TOKEN}`,
		"content-type": "application/json",
		"x-runtime-workspace": workspace,
		"x-runtime-principal": principal,
		"x-runtime-generation": String(generation),
		"x-runtime-audience": audience,
		"x-runtime-owner": owner,
		...(binding.result === undefined ? {} : { "x-runtime-result": binding.result }),
		...(binding.review === undefined ? {} : { "x-runtime-review": binding.review }),
	};
	const signal = AbortSignal.timeout(15_000);
	const payload = JSON.stringify({ op, key, body, workspace });
	const send = async () =>
		env.JAVA.fetch(`http://java/internal/runtime/${op}`, {
			method: "POST",
			headers,
			redirect: "manual",
			signal,
			body: payload,
		});
	let r = await send();
	// The server skips a locked access row. The same key and deadline cover each try.
	if (owner.startsWith("session:")) {
		for (let attempt = 0; r.status === 503 && attempt < 4; attempt += 1) {
			await r.body?.cancel();
			await scheduler.wait(50 * 2 ** attempt);
			r = await send();
		}
	}
	if (r.status >= 500 || r.status === 429) {
		throw new Error("unavailable");
	}
	if (r.status === 409) {
		return { ok: false, reason: "conflict" } as const;
	}
	if (!r.ok) {
		return { ok: false, reason: "denied" } as const;
	}
	let answer;
	try {
		answer = await bounded(r, op === "open" ? 12_582_912 : 4_194_304);
	} catch (error) {
		// The fault of a cut answer quotes it, and an answer can carry the key of a provider.
		throw error instanceof SyntaxError ? new Error("unavailable") : error;
	}
	const response = envelope.parse(answer);
	if (op === "open" && response.ok) {
		stripImage(response.value, receive);
	}
	if (!response.ok && response.reason === "outOfOrder") {
		throw new Error("retry");
	}
	return response;
}
export function imageInput(
	env: Env,
	binding: SessionBinding,
	ref: ImageRef,
	key: string,
	body: object,
): ImageInput {
	return {
		ref,
		load: async () => {
			let copy: Awaited<ReturnType<ImageInput["load"]>>;
			const result = await javaRequest(env, binding, "open", key, body, (image) => {
				copy = image;
			});
			return result.ok ? copy : undefined;
		},
	};
}
export class Host {
	// Reserves lock the same review. Queue here so waiting branches do not hold
	// database connections. The provider requests run outside this queue.
	#previous = Promise.resolve(null);
	readonly #instance: string;
	env: Env;
	step: WorkflowStep;
	binding: Binding;
	mode: Start["mode"];
	owner: { kind: "run"; id: string };
	/** When the run must have its answer. A review has its own limits. */
	deadline = Number.POSITIVE_INFINITY;
	registry: DurableObjectStub<Run>;
	constructor(env: Env, step: WorkflowStep, b: Binding, instance: string, mode: Start["mode"]) {
		this.mode = mode;
		this.env = env;
		this.step = step;
		this.binding = b;
		this.owner = { kind: "run", id: b.run };
		this.registry = env.RUN.getByName(instance);
		this.#instance = instance;
	}
	async active() {
		if (await this.stopped()) {
			throw new WorkflowError("STOPPED");
		}
	}
	/**
	 * The run object is out of reach while this engine stops, or while another engine takes the object over.
	 * An error or an answer from here would end the workflow for good, and the next engine could not continue it.
	 * So this waits without a limit: it ends with the process at the latest.
	 */
	private async stopped() {
		for (;;) {
			try {
				return await this.env.RUN.getByName(this.#instance).stopped();
			} catch {
				await scheduler.wait(1000);
			}
		}
	}
	async request<K extends keyof Java>(op: K, key: string, body: Java[K]["request"]) {
		const send = async () =>
			javaRequest(this.env, { ...this.binding, owner: `run:${this.binding.run}` }, op, key, body);
		if (op !== "reserve") {
			return send();
		}
		const previous = this.#previous;
		const { promise, resolve } = Promise.withResolvers<null>();
		this.#previous = promise;
		await previous;
		try {
			return await send();
		} finally {
			resolve(null);
		}
	}
	async java<K extends keyof Java, T>(
		op: K,
		key: string,
		body: Java[K]["request"],
		schema: z.ZodType<T>,
	) {
		const stable = await sha(JSON.stringify([op, key]));
		const ask = async (name: string) =>
			envelope.parse(
				JSON.parse(
					await this.step.do(name, policy, async () =>
						JSON.stringify(await this.request(op, stable, body)),
					),
				),
			);
		let r = await ask(`${op}-${stable}`);
		// The tool reads again who can open the work. That takes a request for each document.
		for (let i = 1; !r.ok && r.reason === "later" && i <= 20; i += 1) {
			await this.step.sleep(`later-${stable}-${i}`, Math.min(500 * 2 ** i, 60_000));
			await this.active();
			r = await ask(`${op}-${stable}-${i}`);
		}
		if (!r.ok) {
			const reasons = new Map<string, Reason>([
				["budget", "BUDGET_REACHED"],
				["paused", "STOPPED"],
				["unbound", "MODEL_UNBOUND"],
				["denied", "WITHHELD"],
				["conflict", "WORKFLOW_FAILED"],
				["stale", "SUPERSEDED"],
				["tooLarge", "RESOURCE_LIMIT"],
				["gone", "UNAVAILABLE"],
				["later", "UNAVAILABLE"],
			] as const);
			throw new WorkflowError(reasons.get(r.reason) ?? "INVALID_ANSWER", { cause: r.reason });
		}
		const parsed = schema.safeParse(r.value);
		if (!parsed.success) {
			throw new WorkflowError("INVALID_ANSWER");
		}
		return parsed.data;
	}
}
