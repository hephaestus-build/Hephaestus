import { WorkflowEntrypoint, type WorkflowEvent, type WorkflowStep } from "cloudflare:workers";
import { z } from "zod";
import { receiveCalibration } from "../../evaluation/runs/calibration/index.ts";
import { forget } from "./erasable.ts";
import { draft } from "../../reviews/workflows/graph/draft.ts";
import { refused } from "./registry.ts";
import { runReview } from "../../reviews/runs/review.ts";
import { id, start } from "./schema.ts";
import { receiveSession } from "../../mentoring/sessions/session/session.ts";
import { event as runEvent, reached } from "../../reviews/runs/signals.ts";
import { permission, startDigest } from "./start.ts";
import { runText } from "./text.ts";
import { bounded, Host, ownerKey, sha, type Env, type Assignment } from "./transport.ts";

const runOwner = z.strictObject({ kind: z.literal("run"), id });
const control = z.strictObject({
	owner: runOwner,
	generation: z.int().positive(),
	op: z.enum(["status", "stop", "erase", "revoke"]),
});
const message = z.strictObject({
	workspace: id,
	key: id,
	op: z.enum(["start", "control", "event", "inspect", "compile", "stream"]),
	body: z.unknown(),
});
const identity = z.strictObject({
	workspace: z.string().regex(/^(?:instance|[1-9]\d*)$/u),
	generation: z.int().positive(),
	principal: z.string().regex(/^(?:system|account:[1-9]\d*)$/u),
	run: id,
	audience: z.enum(["PERSONAL", "BOARD", "OPERATIONAL"]),
});
function parse(op: string, body: unknown) {
	if (op === "event") {
		return z.union([runEvent, reached]).safeParse(body);
	}
	return op === "start" ? start.safeParse(body) : control.safeParse(body);
}
function authenticate(
	headers: Headers,
	data: z.infer<typeof runEvent | typeof reached | typeof control | typeof start>,
	workspace: string,
) {
	let run: string;
	if ("run" in data) {
		run = data.run;
	} else {
		run = "to" in data ? data.to.id : data.owner.id;
	}
	const auth = identity.safeParse({
		workspace: headers.get("x-runtime-workspace"),
		run,
		principal: headers.get("x-runtime-principal"),
		generation: Number(headers.get("x-runtime-generation")),
		audience: headers.get("x-runtime-audience"),
	});
	if (
		!auth.success ||
		workspace !== auth.data.workspace ||
		headers.get("x-runtime-owner") !== `run:${run}` ||
		("generation" in data && data.generation !== auth.data.generation) ||
		!scoped(data, auth.data)
	) {
		return;
	}
	return auth.data;
}
/** Only a text run has the scope of the instance. A control can name a run whose start is still in transit. */
function scoped(
	data: z.infer<typeof runEvent | typeof reached | typeof control | typeof start>,
	{ workspace, principal }: z.infer<typeof identity>,
) {
	if (workspace !== "instance") {
		return !("mode" in data) || data.mode !== "text";
	}
	return principal === "system" && ("op" in data || ("mode" in data && data.mode === "text"));
}
async function authorized(r: Request, env: Env) {
	if (!env.TOKEN || env.TOKEN.length < 32) {
		return false;
	}
	return (await sha(r.headers.get("authorization") ?? "")) === (await sha(`Bearer ${env.TOKEN}`));
}
async function compile(
	env: Env,
	headers: Headers,
	{ key, body, workspace }: z.infer<typeof message>,
) {
	const input = draft.safeParse(body);
	if (!input.success || key !== input.data.workflow) {
		return Response.json(refused("invalid"));
	}
	if (
		!/^[1-9]\d*$/u.test(workspace) ||
		headers.get("x-runtime-workspace") !== workspace ||
		headers.get("x-runtime-owner") !== `workflow:${key}` ||
		!/^account:[1-9]\d*$/u.test(headers.get("x-runtime-principal") ?? "") ||
		headers.get("x-runtime-generation") !== "1" ||
		headers.get("x-runtime-audience") !== "PERSONAL"
	) {
		return Response.json(refused("denied"));
	}
	return env.EXECUTOR.fetch("http://executor/compile", {
		method: "POST",
		body: JSON.stringify(input.data),
		redirect: "manual",
		signal: AbortSignal.timeout(15_000),
	});
}
const api = {
	async fetch(r: Request, env: Env) {
		if (!(await authorized(r, env))) {
			return Response.json(refused("denied"));
		}
		if (r.method !== "POST") {
			return Response.json(refused("invalid"));
		}
		const m = message.safeParse(await bounded(r).catch(() => null));
		if (!m.success || new URL(r.url).pathname !== `/internal/runtime/${m.data.op}`) {
			return Response.json(refused("invalid"));
		}
		const { workspace, key, body, op } = m.data;
		const { headers } = r;
		if (op === "compile") {
			return compile(env, headers, m.data);
		}
		if (op !== "start" && headers.get("x-runtime-owner")?.startsWith("session:") === true) {
			return receiveSession(env, headers, workspace, key, body, op);
		}
		if (op !== "start" && headers.get("x-runtime-owner")?.startsWith("calibration:") === true) {
			return receiveCalibration(env, headers, workspace, key, body, op);
		}
		if (op === "stream" || op === "inspect") {
			return Response.json(refused("invalid"));
		}
		return operate(env, headers, m.data);
	},
};
async function operate(
	env: Env,
	headers: Headers,
	{ key, body, workspace, op: kind }: z.infer<typeof message>,
) {
	const parsed = parse(kind, body);
	if (!parsed.success) {
		return Response.json(refused("invalid"));
	}
	const { data } = parsed;
	const auth = authenticate(headers, data, workspace);
	if (!auth) {
		return Response.json(refused("denied"));
	}
	const { run } = auth;
	if (kind === "start" && key !== run) {
		return Response.json(refused("invalid"));
	}
	const instance = await ownerKey(auth);
	try {
		if ("to" in data) {
			if ((data.event.kind === "reached" ? data.event.step : data.cause.id) !== key) {
				return Response.json(refused("invalid"));
			}
			if (data.event.kind === "reached") {
				return Response.json(await env.RUN.getByName(instance).reached(instance, auth, data.event));
			}
			const binding =
				data.event.kind === "reply"
					? {
							thread: id.parse(headers.get("x-runtime-thread")),
							author: id.parse(headers.get("x-runtime-author")),
						}
					: {};
			return Response.json(
				await env.RUN.getByName(instance).signal(auth, {
					...data,
					event: data.event,
					...binding,
				}),
			);
		}
		const op = "op" in data ? data.op : "start";
		const answer = await env.RUN.getByName(instance).accept(
			instance,
			auth,
			op,
			JSON.stringify(data),
		);
		if (op === "erase" && answer.ok) {
			await forget(() => env.RUN.getByName(instance));
		}
		return Response.json(answer);
	} catch (error) {
		if (error instanceof z.ZodError) {
			return Response.json(refused("invalid"));
		}
		return new Response(null, { status: 503 });
	}
}

export class Review extends WorkflowEntrypoint<Env, Assignment> {
	async run(event: WorkflowEvent<Assignment>, step: WorkflowStep) {
		const { binding, body } = event.payload;
		const host = new Host(this.env, step, binding, event.instanceId, body.mode);
		let result;
		if (body.mode === "text") {
			result = await runText(host, body);
		} else {
			const digest = await startDigest(body);
			const decision = await host.java("start", digest, { owner: host.owner, digest }, permission);
			result = decision.accepted ? await runReview(host, body) : (decision.outcome ?? "canceled");
		}
		await host.registry.finish(result);
		return result;
	}
}

export default api;

export { Calibration } from "../../evaluation/runs/calibration/index.ts";
export { Run } from "./registry.ts";
export { Session } from "../../mentoring/sessions/session/session.ts";
