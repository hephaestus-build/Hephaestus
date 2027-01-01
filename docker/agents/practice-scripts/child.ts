// The host owns the capture, the journal, and every model call.
import { AsyncLocalStorage } from "node:async_hooks";
import { promisify } from "node:util";

import { z } from "zod";

import { shapeRefusal } from "./host/answer-shape.ts";
import { agentQueue } from "./host/queue.ts";
import {
	json,
	MAX_IPC_MESSAGE_BYTES,
	metaSchema,
	type AnswerCheck,
	type HostMessage,
	type Request,
	type WorkflowMessage,
} from "./lib/core/ipc.ts";
import { guardWorkflowImports, workflowFile } from "./lib/core/script-imports.ts";
import { MAX_IN_FLIGHT } from "./lib/core/script-run.ts";
import { errorWith, workflowFailure } from "./lib/core/workflow-failure.ts";
import { bindWorkflow } from "./lib/runtime.ts";
import { createWork, type WorkPort } from "./lib/work.ts";
import type { Json, Part } from "./lib/workflow.ts";

const child = process;
const send = child.send?.bind(child);
const exit = child.exit.bind(child);
if (send === undefined) {
	throw new Error("The workflow child requires an IPC channel.");
}
const serialize = JSON.stringify;
const bytes = (value: string) => Buffer.byteLength(value);
const first = Promise.withResolvers<HostMessage>();
const pending = new Map<number, (message: HostMessage) => void>();
const checks = new Map<number, (value: Json, normalized: boolean) => Promise<AnswerCheck>>();
const sendLast = promisify((message: WorkflowMessage, sent: (error: Error | null) => void) => {
	send(serialize(message), undefined, undefined, sent);
});
const checking = new AsyncLocalStorage<boolean>();
const queue = agentQueue(MAX_IN_FLIGHT);
const running = new AbortController().signal;

function forbidReadInCheck() {
	if (checking.getStore() === true) {
		throw new Error("An answer check cannot read work, log, or make another call.");
	}
}

function post(message: WorkflowMessage) {
	forbidReadInCheck();
	const wire = serialize(message);
	if (bytes(wire) > MAX_IPC_MESSAGE_BYTES) {
		const failure = {
			reason: "LIMIT",
			message: `The workflow sent a message larger than ${MAX_IPC_MESSAGE_BYTES} bytes.`,
		} as const;
		const error = errorWith(failure);
		send?.(
			serialize({ kind: "failed", failure: workflowFailure(error) } satisfies WorkflowMessage),
		);
		throw error;
	}
	send?.(wire);
}

let nextId = 0;
let spent = 0;
const asJson = (value: unknown) => json.parse(JSON.parse(serialize(value ?? null)));

child.once("message", first.resolve);
child.once("disconnect", () => exit(0));
child.on("message", (message: HostMessage) => {
	switch (message.kind) {
		case "workflow": {
			return;
		}
		case "spent": {
			spent = message.tokens;
			return;
		}
		case "exit": {
			return exit(0);
		}
		case "check": {
			void (async () => {
				const validate = checks.get(message.request);
				let response: AnswerCheck;
				try {
					response =
						validate === undefined
							? { malformed: "The workflow has no check for this answer." }
							: await checking.run(true, validate, message.value, message.normalized);
				} catch (error) {
					post({ kind: "failed", failure: workflowFailure(error) });
					return;
				}
				post({ kind: "check", id: message.id, check: response });
			})();
			return;
		}
		case "reply": {
			break;
		}
		case "rejected": {
			break;
		}
	}
	const waiter = pending.get(message.id);
	pending.delete(message.id);
	waiter?.(message);
});

async function request<T>(
	value: Request,
	validate?: (value: Json, normalized: boolean) => Promise<AnswerCheck>,
): Promise<T> {
	forbidReadInCheck();
	nextId += 1;
	const id = nextId;
	const reply = Promise.withResolvers<HostMessage>();
	const { at } = workflowFailure(new Error("Workflow call"));

	return queue(running, async () => {
		pending.set(id, reply.resolve);
		if (validate !== undefined) {
			checks.set(id, validate);
		}
		try {
			post({ kind: "request", id, request: value, at });
			const message = await reply.promise;
			if (message.kind === "rejected") {
				throw errorWith(message.failure);
			}
			if (message.kind !== "reply") {
				throw new Error("The host did not answer the request.");
			}
			// The host and the SDK share the request protocol. The author cannot post replies.
			// oxlint-disable-next-line typescript/no-unsafe-type-assertion -- Replies come only from the host that implements the request.
			return message.value as T;
		} finally {
			pending.delete(id);
			checks.delete(id);
		}
	});
}

const unavailable = (name: string) => () => {
	throw new Error(`${name} is unavailable in a workflow.`);
};
function restrictGlobals() {
	Object.defineProperty(globalThis, "process", {
		value: undefined,
		configurable: false,
		writable: false,
	});
	Object.defineProperty(globalThis, "fetch", {
		value: unavailable("Network access"),
		configurable: false,
		writable: false,
	});

	const date = new Proxy(Date, {
		apply: unavailable("Date()"),
		construct(target, args, newTarget) {
			if (args.length === 0) {
				return unavailable("new Date()")();
			}
			// oxlint-disable-next-line typescript/no-unsafe-return -- That target is the native Date constructor.
			return Reflect.construct(target, args, newTarget);
		},
	});
	// oxlint-disable-next-line eslint/no-extend-native -- The prototype also links to the guarded Date constructor.
	Object.defineProperty(Date.prototype, "constructor", {
		value: date,
		configurable: false,
		writable: false,
	});
	Object.defineProperty(Date, "now", {
		value: unavailable("Date.now()"),
		configurable: false,
		writable: false,
	});
	Object.defineProperty(globalThis, "Date", { value: date, configurable: false, writable: false });
	Object.defineProperty(Math, "random", {
		value: unavailable("Math.random()"),
		configurable: false,
		writable: false,
	});
	const blocked = [
		"setTimeout",
		"setInterval",
		"setImmediate",
		"clearTimeout",
		"clearInterval",
		"clearImmediate",
		"WebSocket",
		"EventSource",
	];
	for (const name of blocked) {
		Object.defineProperty(globalThis, name, {
			value: unavailable(name),
			configurable: false,
			writable: false,
		});
	}
	if (typeof performance !== "undefined") {
		const performancePrototype = Reflect.getPrototypeOf(performance);
		if (performancePrototype !== null) {
			Object.defineProperty(performancePrototype, "now", {
				value: unavailable("performance.now()"),
				configurable: false,
				writable: false,
			});
		}
		Object.defineProperty(performance, "timeOrigin", {
			get: unavailable("performance.timeOrigin"),
			configurable: false,
		});
	}
	const temporal: unknown = Reflect.get(globalThis, "Temporal");
	if (typeof temporal === "object" && temporal !== null) {
		const now: unknown = Reflect.get(temporal, "Now");
		if (typeof now === "object" && now !== null) {
			for (const name of Object.getOwnPropertyNames(now)) {
				Object.defineProperty(now, name, {
					value: unavailable(`Temporal.Now.${name}`),
					configurable: false,
					writable: false,
				});
			}
		}
	}
	if (typeof crypto !== "undefined") {
		const prototype = Reflect.getPrototypeOf(crypto);
		if (prototype !== null) {
			for (const name of ["getRandomValues", "randomUUID"]) {
				Object.defineProperty(prototype, name, {
					value: unavailable(`crypto.${name}`),
					configurable: false,
					writable: false,
				});
			}
		}
	}
}

const message = await first.promise;
if (message.kind !== "workflow") {
	throw new Error("The host did not send a workflow.");
}
const { job } = message;
const parts = new WeakMap<Part, { id: string; bytes: number }>();
const port: WorkPort = {
	primary: job.primary,
	item: job.item,
	itemEvidence: job.itemEvidence,
	diff: job.diff,
	listedPaths: job.listedPaths,
	mark: (path) => post({ kind: "mark", path }),
	markChange: (paths) => post({ kind: "change-read", paths: [...paths] }),
	record: async (name) => request({ op: "record", name }),
	file: async (path) => request({ op: "file", path }),
	grep: async (pattern, flags) => request({ op: "grep", pattern, flags }),
	parts: async (options) => {
		const sources = options.sources === undefined ? undefined : [...options.sources];
		const rule = options.files;
		let paths: string[] | undefined;
		if (rule !== undefined) {
			const candidates = await request<string[]>({ op: "paths", sources });
			paths = candidates.filter((path) => rule(path));
		}
		const found = await request<(Part & { id: string; bytes: number })[]>({
			op: "parts",
			sources,
			files: paths,
		});
		return found.map(({ id, bytes: size, ...part }) => {
			const value = Object.freeze(part);
			parts.set(value, { id, bytes: size });
			return value;
		});
	},
};
const work = createWork(job.kind, job.name, job.by, port);
spent = job.spent;
try {
	guardWorkflowImports(job.code, job.root, job.file);
	bindWorkflow({
		work,
		budget: {
			total: job.budget,
			spent: () => spent,
			remaining: () => (job.budget === null ? Infinity : Math.max(0, job.budget - spent)),
		},
		dataBytes: job.dataBytes,
		workBytes: (part) => parts.get(part)?.bytes ?? part.characters,
		log: (text) => post({ kind: "log", text: text.slice(0, 2000) }),
		failed: (label, error) => {
			const failure = workflowFailure(error);
			post({ kind: "log", text: `${label}: ${failure.message}`.slice(0, 2000), failure });
		},
		save: async (reviewChecks) => {
			await request({ op: "save", reviewChecks: asJson(reviewChecks) });
		},
		workflow: async (name, input, options) => {
			const schema = options?.schema;
			const answer = await request<unknown>(
				{
					op: "workflow",
					name,
					practices: input?.practices?.map((p) => p.key),
					people: input?.people?.map((p) => p.id),
					args: input?.args === undefined ? undefined : asJson(input.args),
					phase: options?.phase,
					label: options?.label,
					schema: schema && asJson(z.toJSONSchema(schema, { io: "input" })),
				},
				async (value) => {
					const checked = schema?.safeParse(value);
					return checked && !checked.success
						? { malformed: shapeRefusal(checked.error, value) }
						: {};
				},
			);
			return schema ? schema.parse(answer) : answer;
		},
		agent: async (prompt, options) => {
			const schema = options?.schema;
			const check = options?.check;
			const shape = schema ?? z.string();
			const selected = options?.work ?? [];
			const handles = ("title" in selected ? [selected] : selected).map((part) => {
				const id = parts.get(part)?.id;
				if (id === undefined) {
					throw new Error("Use a part returned by work.parts().");
				}
				return id;
			});

			const answer = await request<Json>(
				{
					op: "agent",
					prompt,
					label: options?.label,
					phase: options?.phase,
					model: options?.model,
					effort: options?.effort,
					parts: options?.work === undefined ? undefined : handles,
					reader: options?.reader,
					data: options?.data,
					schema:
						schema === undefined ? undefined : asJson(z.toJSONSchema(schema, { io: "input" })),
					tools: options?.tools ?? options?.reader === undefined,
				},
				async (value, normalized) => {
					const parsed = shape.safeParse(value);
					if (!parsed.success) {
						return {
							malformed: shapeRefusal(parsed.error, value),
						};
					}
					if (!normalized || check === undefined) {
						return {};
					}
					// oxlint-disable-next-line typescript/no-unsafe-type-assertion -- The overload pairs the check with the schema output.
					return { refused: check(parsed.data as never)?.slice(0, 8000) };
				},
			);
			return options?.reader === undefined ? shape.parse(answer) : null;
		},
	});
	restrictGlobals();
	const module: unknown = await import(workflowFile(job.file));
	const exported = z
		.object({
			meta: metaSchema,
			default: z.custom<(args: Json) => unknown>((v) => typeof v === "function"),
		})
		.parse(module);
	post({ kind: "started", meta: exported.meta });
	const value = await exported.default(job.args);
	const resultValue = asJson(job.file === "feedback.ts" ? null : value);
	const final = { kind: "reviewCheck", value: resultValue } as const;
	if (bytes(serialize(final)) > MAX_IPC_MESSAGE_BYTES) {
		throw errorWith({ reason: "LIMIT", message: "The workflow return value is too large." });
	}
	await sendLast(final);
} catch (error) {
	await sendLast({ kind: "failed", failure: workflowFailure(error, `${job.file}:1:1`) });
} finally {
	if (child.connected) {
		child.disconnect?.();
	}
}
