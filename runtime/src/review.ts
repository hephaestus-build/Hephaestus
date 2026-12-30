import { z } from "zod";
import type { Progress, RunEvent } from "#src/contract/graph.ts";
import type { Coverage, Read, Reason, Version, Query, Answer } from "#src/contract/kit.ts";
import { execute, WorkflowError, code } from "./channel.ts";
import { investigate, tools } from "./investigate.ts";
import { model } from "./models.ts";
import { answers, id, query, read, reason, version, quote, equal, type Start } from "./schema.ts";
import { type Host, sha, policy } from "./transport.ts";

const source = z.strictObject({
	state: z.literal("available"),
	value: z.strictObject({
		id,
		digest: id,
		source: z.string().min(1).max(1_048_576),
		nodes: z.array(id),
		roles: z.array(id),
	}),
});
const path = z.array(id).min(2).max(64);
const role = id.optional();
const command = z.discriminatedUnion("op", [
	z.strictObject({ op: z.literal("read"), path, query }),
	z.strictObject({
		op: z.literal("agent"),
		path,
		role: id,
		prompt: z.string().max(65_536),
		target: id.optional(),
		evidence: z.array(id),
		focus: z.array(quote).optional(),
		schema: z.record(z.string(), z.unknown()),
		round: z.int().min(1).max(2),
		correction: z.string().max(4096).optional(),
		format: z.enum(["answer", "quotes", "custom"]),
		tools: tools.optional(),
	}),
	z.strictObject({
		op: z.literal("expected"),
		path,
		ids: z
			.array(id)
			.max(512)
			.refine((a) => a.length === new Set(a).size),
	}),
	z.strictObject({
		op: z.literal("group"),
		path,
		finished: z.int().nonnegative(),
		failed: z.int().nonnegative(),
	}),
	z.strictObject({ op: z.literal("begin"), path, role }),
	z.strictObject({ op: z.literal("finish"), path }),
	z.strictObject({ op: z.literal("fail"), path, reason }),
	z.strictObject({ op: z.literal("log"), path, text: z.string().max(4096) }),
	z.strictObject({ op: z.literal("child"), path, version, input: z.unknown() }),
]);
type EventBody<T> = T extends RunEvent ? Omit<T, "position" | "run"> : never;
const span = ({ source: sourceId, revision, from, to }: Read["pages"][number]) => ({
	source: sourceId,
	revision,
	from,
	to,
});
export async function runReview(host: Host, a: Start) {
	const { run, pin, review, targets } = a;
	const ids = targets.map((t) => t.id);
	const reads = new Map<string, Read>();
	const coverage: Coverage[] = [];
	let position = 0;
	let serial = Promise.resolve();
	async function record(body: EventBody<RunEvent>) {
		position += 1;
		const n = position;
		const previous = serial;
		const send = (async () => {
			await previous;
			const event = await host.step.do(`event-${n}`, policy, async () => ({
				...body,
				position: n,
				run,
			}));

			await host.java("record", String(n), event, z.strictObject({ position: z.literal(n) }));
		})();
		serial = send;
		return send;
	}
	async function collect(where: string[], q: Query) {
		const r = await host.java(
			"read",
			JSON.stringify(where),
			{ owner: host.owner, pin, audience: host.binding.audience, query: q },
			read,
		);
		if (!equal(r.receipt.pin, pin) || !equal(r.receipt.query, q)) {
			throw new WorkflowError("UNAVAILABLE");
		}
		reads.set(r.receipt.id, r);
		coverage.push({
			step: JSON.stringify(where),
			receipts: [r.receipt],
			read: r.pages.map(span),
			presented: [],
			omitted: r.receipt.omitted,
		});
		return r;
	}
	async function load(v: Version) {
		const { value } = await host.java(
			"context",
			v.id,
			{ owner: host.owner, id: v.id, op: "workflow" },
			source,
		);
		if (value.id !== v.id || value.digest !== v.digest || (await sha(value.source)) !== v.digest) {
			throw new WorkflowError("UNAVAILABLE");
		}
		return value;
	}
	const progress = async (p: Progress) => record({ kind: "progress", progress: p });
	async function agent(c: Extract<z.infer<typeof command>, { op: "agent" }>, where: string[]) {
		const target = targets.find((t) => t.id === c.target);
		if (c.target !== undefined && !target) {
			throw new WorkflowError("BAD_TARGET");
		}
		const evidence = c.evidence.map((key) => {
			const r = reads.get(key);
			if (!r) {
				throw new WorkflowError("UNAVAILABLE");
			}
			return r;
		});
		const group = [...where, String(c.round)];
		const decision = await investigate(
			c,
			evidence,
			async (q, i) => collect([...group, "read", String(i)], q),
			async (prompt, i) => model(host, [...group, "model", String(i)], c.role, prompt),
			target,
		);
		coverage.push({
			step: JSON.stringify(where),
			receipts: [],
			read: [],
			presented: decision.presented,
			observations: decision.observations,
			omitted: [],
		});
		if (decision.issue) {
			throw new WorkflowError(decision.issue);
		}
		return decision.value;
	}
	const packages = new Map<string, z.infer<typeof source>["value"]>();
	async function invoke(v: Version, prefix: string[], input?: unknown): Promise<unknown> {
		const pkg = packages.get(v.id);
		if (!pkg || prefix.length > 48) {
			throw new WorkflowError("RESOURCE_LIMIT");
		}
		return execute(host.env.EXECUTOR, pkg.source, { pin, targets, input }, async (raw) => {
			await host.active();
			const c = command.parse(raw);
			const node = c.path.at(-2);
			if (node === undefined || !pkg.nodes.includes(node)) {
				throw new WorkflowError("WORKFLOW_FAILED");
			}
			if ("role" in c && c.role !== undefined && !pkg.roles.includes(c.role)) {
				throw new WorkflowError("MODEL_UNBOUND");
			}
			const where = [...prefix, ...c.path];
			const base = {
				path: where,
				node,
				attempt: c.op === "agent" ? c.round : 1,
				at: new Date().toISOString(),
			};

			if (c.op === "fail") {
				return progress({ ...base, state: "failed", reason: c.reason });
			}
			if (c.op === "finish") {
				return progress({ ...base, state: "finished" });
			}
			if (c.op === "group") {
				return progress({
					...base,
					state: "finished",
					counts: {
						finished: c.finished,
						failed: c.failed,
						expected: c.finished + c.failed,
						blocked: 0,
						canceled: 0,
					},
				});
			}
			if (c.op === "expected") {
				await record({ kind: "expected", path: where, ids: c.ids });
			}
			await progress({ ...base, state: "running" });
			if (c.op === "begin" || c.op === "expected") {
				return;
			}
			try {
				let value: unknown;
				if (c.op === "read") {
					value = await collect(where, c.query);
				}
				if (c.op === "agent") {
					value = await agent(c, where);
				}
				if (c.op === "child") {
					if (!a.dependencies.some((d) => equal(d, c.version))) {
						throw new WorkflowError("UNAVAILABLE");
					}
					value = await invoke(c.version, where, c.input);
				}
				await progress({ ...base, state: "finished", at: new Date().toISOString() });
				return value;
			} catch (error) {
				await progress({
					...base,
					state: "failed",
					reason: code(error),
					at: new Date().toISOString(),
				});
				throw error;
			}
		});
	}
	let failure: Reason | undefined;
	let results: Answer[] = [];
	try {
		await host.active();
		await record({ kind: "expected", path: [], ids });
		for (const v of [a.version, ...a.dependencies]) {
			packages.set(v.id, await load(v));
		}
		results = answers(ids, await invoke(a.version, []), [...reads.values()]);
	} catch (error) {
		failure = code(error);
	}
	await serial;
	const first = coverage[0] ?? { step: "root", receipts: [], read: [], presented: [], omitted: [] };
	for (const [index, target] of ids.entries()) {
		const common = {
			run,
			review,
			pin,
			version: a.version,
			target,
			coverage: [first, ...coverage.slice(1)] as const,
		};
		const result = results[index] ?? { kind: "unchecked", reason: failure ?? "NO_RESULT" };
		const accepted = z.object({ kind: z.literal(a.mode) });
		try {
			await host.java("close", target, { ...common, ...result }, accepted);
		} catch (error) {
			if (result.kind === "unchecked") {
				throw error;
			}
			await host.java(
				"close",
				`gap-${target}`,
				{ ...common, kind: "unchecked", reason: code(error) },
				accepted,
			);
		}
	}
	let state: "canceled" | "failed" | "finished" = failure ? "failed" : "finished";
	if (failure === "STOPPED") {
		state = "canceled";
	}
	await record({ kind: "end", state, reason: failure });
	return state;
}
