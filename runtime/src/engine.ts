import { WorkflowEntrypoint, type WorkflowEvent, type WorkflowStep } from "cloudflare:workers";
import { z } from "zod";
import { refused } from "./registry.ts";
import { runReview } from "./review.ts";
import { id, start } from "./schema.ts";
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
	op: z.enum(["start", "control"]),
	body: z.unknown(),
});
const identity = z.strictObject({
	workspace: z.string().regex(/^[1-9]\d*$/u),
	generation: z.int().positive(),
	principal: z.string().regex(/^(?:system|account:[1-9]\d*)$/u),
	run: id,
	audience: z.enum(["PERSONAL", "BOARD", "OPERATIONAL"]),
});
const api = {
	async fetch(r: Request, env: Env) {
		if (
			!env.TOKEN ||
			env.TOKEN.length < 32 ||
			(await sha(r.headers.get("authorization") ?? "")) !== (await sha(`Bearer ${env.TOKEN}`))
		) {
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
		const parsed = op === "start" ? start.safeParse(body) : control.safeParse(body);
		if (!parsed.success) {
			return Response.json(refused("invalid"));
		}
		const { data } = parsed;
		const run = "run" in data ? data.run : data.owner.id;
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
			("generation" in data && data.generation !== auth.data.generation)
		) {
			return Response.json(refused("denied"));
		}
		if (op === "start" && key !== run) {
			return Response.json(refused("invalid"));
		}
		const instance = await ownerKey(auth.data);
		try {
			return Response.json(
				await env.RUN.getByName(instance).accept(
					instance,
					auth.data,
					"op" in data ? data.op : "start",
					JSON.stringify(data),
				),
			);
		} catch {
			return new Response(null, { status: 503 });
		}
	},
};

export class Review extends WorkflowEntrypoint<Env, Assignment> {
	async run(event: WorkflowEvent<Assignment>, step: WorkflowStep) {
		const { binding, body } = event.payload;
		const host = new Host(this.env, step, binding, event.instanceId, body.mode);
		const result = await runReview(host, body);
		await host.registry.finish(result);
		return result;
	}
}

export default api;

export { Run } from "./registry.ts";
