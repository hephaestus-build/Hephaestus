import { AsyncLocalStorage } from "node:async_hooks";
import { WorkerEntrypoint } from "cloudflare:workers";
import { z } from "zod";
import {
	pin,
	target as targetSchema,
	cause,
	question,
	reason,
	modelAnswer,
	parseAnswer,
	quote,
	pinnedRead,
	questions,
} from "#src/platform/runtime/schema.ts";
import { design } from "#src/reviews/runs/design.ts";
import type { Kit, ReadName, Branch, Reason } from "#src/reviews/workflows/contract/kit.ts";
import { checksOf, refs } from "./author-checks.ts";
import workflow from "./workflow.js";

const fallback = (value: unknown) => reason.safeParse(value).data ?? "WORKFLOW_FAILED";

const payload = z.strictObject({
	targets: z.array(targetSchema),
	questions: questions.optional(),
	pin,
	cause,
	question: question.optional(),
	input: z.unknown().optional(),
	root: z.boolean(),
});
const reply = z.union([
	z.strictObject({ ok: z.literal(true), value: z.unknown() }),
	z.strictObject({ ok: z.literal(false), reason }),
]);
const failure = (error: unknown): Reason => fallback(error instanceof Error ? error.message : null);
const signal = z.union([
	z.strictObject({ kind: z.enum(["reply", "revision"]), pin }),
	z.strictObject({ kind: z.literal("timeout") }),
]);

export class Author extends WorkerEntrypoint {
	readonly path = new AsyncLocalStorage<string[]>();
	async execute(data: string, bridge: { call: (body: string) => Promise<string> }) {
		const context = payload.parse(JSON.parse(data));
		const { path } = this;
		const used = new Map<string, number>();
		const logs: Promise<unknown>[] = [];
		// Nested parallel checks share one bridge. Wait here before the loader refuses a full window.
		const waiting: (() => void)[] = [];
		let available = 32;
		async function request(body: string) {
			if (available > 0) {
				available -= 1;
			} else {
				const { promise, resolve } = Promise.withResolvers<null>();
				waiting.push(() => resolve(null));
				await promise;
			}
			try {
				return await bridge.call(body);
			} finally {
				const resume = waiting.shift();
				if (resume) {
					resume();
				} else {
					available += 1;
				}
			}
		}
		async function call(op: string, fields: object = {}) {
			const result = reply.parse(
				JSON.parse(await request(JSON.stringify({ op, path: path.getStore(), ...fields }))),
			);
			if (!result.ok) {
				throw new Error(result.reason);
			}
			return result.value;
		}
		async function named<T>(name: string, run: () => Promise<T>) {
			const base = [...(path.getStore() ?? []), name];
			const key = JSON.stringify(base);
			const n = (used.get(key) ?? 0) + 1;
			used.set(key, n);
			return path.run([...base, String(n)], run);
		}
		async function each<I extends { id: string }, T>(
			name: string,
			items: readonly I[],
			body: (item: I) => Promise<T>,
		) {
			return named(name, async () => {
				const ids = items.map((x) => x.id);
				const selected = context.root && Object.is(items, context.targets);
				await call("expected", { ids, selected });
				const prefix = path.getStore() ?? [];
				// Keep the bridge open for other checks even if one publication fails.
				const settled = await Promise.allSettled(
					items.map(async (item) =>
						path.run([...prefix, item.id], async (): Promise<Branch<T>> => {
							let branch: Branch<T>;
							try {
								branch = { id: item.id, ok: true, value: await body(item) };
							} catch (error) {
								branch = { id: item.id, ok: false, reason: failure(error) };
							}
							if (selected) {
								await call("publish", { branch });
							}
							return branch;
						}),
					),
				);
				const result = settled.map((entry) => {
					if (entry.status === "rejected") {
						throw new Error(failure(entry.reason));
					}
					return entry.value;
				});
				await call("group", {
					finished: result.filter((r) => r.ok).length,
					failed: result.filter((r) => !r.ok).length,
				});
				return result;
			});
		}
		function reader<K extends ReadName>(op: K) {
			return async (input: object, site?: string) => {
				if (site === undefined) {
					throw new Error("Missing read location");
				}
				return named(site, async () =>
					pinnedRead(op).parse(await call(op, { query: { ...input, op } })),
				);
			};
		}
		const kit: Kit = {
			...context,
			design,
			answer: {
				jsonSchema: z.toJSONSchema(modelAnswer, { reused: "ref", io: "input" }),
				parse: (value) => parseAnswer(value),
			},
			quotes: {
				jsonSchema: z.toJSONSchema(z.array(quote)),
				parse: (value) => z.array(quote).parse(value),
			},
			each,
			parallel: each,
			pipeline: async (name, items, first, next) =>
				each(name, items, async (item) => next(await first(item), item)),
			step: async (name, options, run) =>
				named(name, async () => {
					await call("begin", { role: options.role });
					try {
						const value = await run();
						await call("finish");
						return value;
					} catch (error) {
						await call("fail", { reason: failure(error) });
						throw error;
					}
				}),
			find: reader("find"),
			open: reader("open"),
			search: reader("search"),
			follow: reader("follow"),
			history: reader("history"),
			agent: async (name, prompt, options) =>
				named(name, async () => {
					const { schema, check, target, evidence, focus, tools, role, continues } = options;
					let format = "custom";
					if (schema === kit.answer) {
						format = "answer";
					} else if (schema === kit.quotes) {
						format = "quotes";
					}
					let correction: string | undefined;
					for (let round = 1; ; round += 1) {
						const value = await call("agent", {
							role,
							prompt,
							schema: schema.jsonSchema,
							target: target?.id,
							evidence: refs(evidence),
							focus,
							tools,
							continues,
							round,
							correction,
							format,
						});
						const previous = correction;
						try {
							const result = schema.parse(value);
							correction = check?.(result);
							if (correction === undefined || correction === "") {
								await call("release");
								return result;
							}
						} catch {
							correction = "The draft did not match the schema.";
						}
						// The same correction twice means that the answer no longer improves.
						if (correction === previous) {
							throw new Error("INVALID_ANSWER");
						}
					}
				}),
			child: async (name, version, input, schema) =>
				named(name, async () => schema.parse(await call("child", { version, input }))),
			log: (name, text) => {
				logs.push(named(name, async () => call("log", { text })));
			},
			waitFor: async (name, event) =>
				named(name, async () => signal.parse(await call("wait", { event }))),
		};
		const checks = checksOf({
			criteria: context.questions?.criteria ?? [],
			reads: context.questions?.reads ?? [],
			earlier: context.questions?.earlier ?? [],
			item: context.pin.work,
			call,
			named,
		});
		try {
			const result = await workflow({ ...kit, ...checks }, context.input);
			await Promise.all(logs);
			// A method that only answers criteria returns nothing, and a frame needs an output.
			return { output: JSON.stringify(result ?? null) };
		} catch (error) {
			return { failure: failure(error) };
		}
	}
}
