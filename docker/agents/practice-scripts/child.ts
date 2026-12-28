// The host owns the capture, the journal, and every model call.
import { AsyncLocalStorage } from "node:async_hooks";
import { promisify } from "node:util";

import { z } from "zod";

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
import { result } from "./lib/result.ts";
import { bindWorkflow } from "./lib/runtime.ts";
import { bindSave } from "./lib/save-runtime.ts";
import { createWork, type WorkPort } from "./lib/work.ts";
import type { Json } from "./lib/workflow.ts";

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
const checks = new Map<number, (value: Json) => Promise<AnswerCheck>>();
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
		throw errorWith({
			reason: "LIMIT",
			message: `The workflow sent a message larger than ${MAX_IPC_MESSAGE_BYTES} bytes.`,
		});
	}
	send?.(wire);
}

let spent = 0;
let nextId = 0;
let activePhase: string | undefined;
child.once("message", first.resolve);
child.once("disconnect", () => exit(0));
child.on("message", (message: HostMessage) => {
	switch (message.kind) {
		case "workflow": {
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
							: await checking.run(true, validate, message.value);
				} catch (error) {
					response = { refused: workflowFailure(error).message };
				}
				post({ kind: "check", id: message.id, check: response });
			})();
			return;
		}
		case "reply": {
			spent = message.spent;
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
	validate?: (value: Json) => Promise<AnswerCheck>,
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
}

const message = await first.promise;
if (message.kind !== "workflow") {
	throw new Error("The host did not send a workflow.");
}
const { job } = message;
spent = job.spent;
try {
	guardWorkflowImports(job.code, job.root, job.file);
	const port: WorkPort = {
		primary: job.primary,
		item: job.item,
		itemEvidence: job.itemEvidence,
		diff: job.diff,
		mark: (path) => post({ kind: "mark", path }),
		record: async (name) => request({ op: "record", name }),
		file: async (path) => request({ op: "file", path }),
		grep: async (pattern, flags) => request({ op: "grep", pattern, flags }),
		parts: async (options) =>
			request({ op: "parts", ...options, sources: options.sources && [...options.sources] }),
	};
	bindWorkflow({
		work: createWork(job.kind, job.name, job.about, port),
		budget: {
			total: job.budget,
			spent: () => spent,
			remaining: () => (job.budget === null ? Infinity : Math.max(0, job.budget - spent)),
		},
		phase: (title) => {
			post({ kind: "phase", title });
			activePhase = title;
		},
		log: (text) => post({ kind: "log", text }),
		workflow: async (name, args) =>
			request({
				op: "workflow",
				name,
				args: args === undefined ? undefined : json.parse(args),
				phase: activePhase,
			}),
		agent: async (prompt, options) => {
			const schema = options?.schema;
			const check = options?.check;
			const shape = schema ?? z.string();
			const work = options?.work ?? [];
			const parts = "id" in work ? [work] : work;
			const accepted = await request<Json>(
				{
					op: "agent",
					prompt,
					label: options?.label,
					phase: options?.phase ?? activePhase,
					model: options?.model,
					effort: options?.effort,
					parts: parts.map(({ id }) => id),
					data: options?.data === undefined ? undefined : json.parse(options.data),
					schema:
						schema === undefined ? undefined : json.parse(z.toJSONSchema(schema, { io: "input" })),
					result: schema === result,
					tools: options?.tools ?? true,
				},
				async (value) => {
					const parsed = await shape.safeParseAsync(value);
					if (!parsed.success) {
						return {
							malformed: parsed.error.issues
								.map((issue) => `${issue.path.join(".")}: ${issue.message}`)
								.join("\n")
								.slice(0, 8000),
						};
					}
					// oxlint-disable-next-line typescript/no-unsafe-type-assertion -- The overload pairs the check with the schema output.
					const refused = await check?.(parsed.data as never);
					return { refused: refused?.slice(0, 8000) };
				},
			);
			return shape.parseAsync(accepted);
		},
	});
	if (job.root) {
		bindSave(async (practice, value) =>
			request({
				op: "save",
				practice: practice.key,
				...(value instanceof Error
					? { failure: workflowFailure(value) }
					: { result: json.parse(value) }),
			}),
		);
	}
	restrictGlobals();
	const module: unknown = await import(workflowFile(job.file));
	const exported = z
		.object({
			meta: metaSchema,
			default: z.custom<(args: Json) => unknown>((value) => typeof value === "function"),
		})
		.parse(module);
	post({ kind: "started", meta: exported.meta });
	const value = await exported.default(job.args);
	const final = { kind: "result", value: json.parse(value ?? null) } as const;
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
