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
import { bindReview } from "./lib/save-runtime.ts";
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
interface Invocation {
	session?: string;
	branch?: string;
	group: { next: number };
	cost: { value: number };
	open: { active: boolean };
	meta?: z.infer<typeof metaSchema>;
	agents: Set<Promise<unknown>>;
}
const invocation = new AsyncLocalStorage<Invocation>();
const initial: Invocation = {
	group: { next: 0 },
	cost: { value: 0 },
	open: { active: false },
	agents: new Set(),
};
let notRead: Error | undefined;
const current = () => invocation.getStore() ?? initial;
const asJson = (value: unknown) => json.parse(JSON.parse(serialize(value ?? null)));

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

function enter(context: Invocation) {
	if (context.open.active) {
		throw new Error("Two calls are open in the same branch. Put them into parallel().");
	}
	context.open.active = true;
}

async function request<T>(
	value: Request,
	validate?: (value: Json, normalized: boolean) => Promise<AnswerCheck>,
): Promise<T> {
	forbidReadInCheck();
	nextId += 1;
	const id = nextId;
	const reply = Promise.withResolvers<HostMessage>();
	const { at } = workflowFailure(new Error("Workflow call"));
	const { session, branch, meta } = current();
	return queue(running, async () => {
		pending.set(id, reply.resolve);
		if (validate !== undefined) {
			checks.set(id, validate);
		}
		try {
			post({ kind: "request", id, request: value, at, session, branch, meta });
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
	markListed: () => post({ kind: "change-listed" }),
	assertSource: (source) => {
		if (job.practice?.sources.some(({ kind }) => kind === source) !== true) {
			throw new Error(`The practice does not declare the source ${source}.`);
		}
	},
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
const work = createWork(job.kind, job.name, job.person, port, job.identities);

async function invoke(file: string, args: Json, context: Invocation, root = false) {
	return invocation.run(context, async () => {
		const module: unknown = await import(workflowFile(file));
		const exported = z
			.object({
				meta: metaSchema,
				default: z.custom<(args: unknown) => unknown>((value) => typeof value === "function"),
			})
			.parse(module);
		context.meta = exported.meta;
		if (root) {
			post({ kind: "started", meta: exported.meta });
		}
		const value = await exported.default(job.run === true ? { work } : args);
		if (notRead !== undefined) {
			throw notRead;
		}
		if (context.agents.size > 0) {
			const failure = workflowFailure(
				new Error("agent() was called without await."),
				`${file}:1:1`,
			);
			post({ kind: "failed", failure });
			throw errorWith(failure);
		}
		return asJson(value);
	});
}

try {
	guardWorkflowImports(job.code, job.root, job.file, job.run);
	bindWorkflow({
		work,
		budget: {
			total: job.budget,
			spent: () => current().cost.value,
			remaining: () =>
				job.budget === null ? Infinity : Math.max(0, job.budget - current().cost.value),
		},
		notRead: (error) => {
			notRead = error;
			post({ kind: "failed", failure: workflowFailure(error) });
		},
		dataBytes: job.dataBytes,
		workBytes: (part) => parts.get(part)?.bytes ?? part.characters,
		branch: () => {
			const parent = current();
			parent.group.next += 1;
			const group = parent.group.next;
			const before = parent.cost.value;
			const costs: { value: number }[] = [];
			return {
				run: async (index, run) => {
					const cost = { value: before };
					costs.push(cost);
					return invocation.run(
						{
							...parent,
							branch: [parent.branch, `${group}.${index + 1}`].filter(Boolean).join("/"),
							group: { next: 0 },
							cost,
							open: { active: false },
						},
						run,
					);
				},
				joinBranches() {
					parent.cost.value += costs.reduce((sum, branch) => sum + branch.value - before, 0);
				},
			};
		},
		log: (text) => post({ kind: "log", text, session: current().session }),
		workflow: async <S extends z.ZodType = typeof result>(
			name: string,
			args?: Json,
			options?: { label?: string; phase?: string; schema?: S },
		) => {
			const parent = current();
			if (job.root || job.run === true || parent.session !== undefined) {
				throw new Error("A practice may call a workflow one level deep.");
			}
			if (!/^[\w-]+$/u.test(name)) {
				throw new Error(`Invalid workflow name ${name}.`);
			}
			const file = `workflows/${name}/workflow.ts`;
			if (!Object.hasOwn(job.code, file)) {
				throw new Error(`The package has no workflow ${name}.`);
			}
			enter(parent);
			const before = parent.cost.value;
			const cost = { value: before };
			try {
				const session = await request<string>({
					op: "workflow",
					name,
					args: args === undefined ? undefined : asJson(args),
					label: options?.label,
					phase: options?.phase,
				});
				try {
					const value = await invoke(file, asJson({ practice: job.practice, args }), {
						session,
						group: { next: 0 },
						cost,
						open: { active: false },
						agents: new Set(),
					});
					// oxlint-disable-next-line typescript/no-unsafe-type-assertion -- The default overload uses the result schema.
					const answer = (options?.schema ?? result).parse(value) as z.output<S>;
					await request({ op: "workflow-end", session, result: asJson(value) });
					return answer;
				} catch (error) {
					await request({ op: "workflow-end", session, failure: workflowFailure(error) });
					throw error;
				}
			} finally {
				parent.cost.value += cost.value - before;
				parent.open.active = false;
			}
		},
		agent: async (prompt, options) => {
			const context = current();
			if (
				job.run === true ||
				initial.meta?.models !== undefined ||
				context.meta?.models !== undefined
			) {
				throw new Error("This workflow cannot call an agent.");
			}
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
			enter(context);
			const pendingAnswer = request<{ value: Json; tokens: number }>(
				{
					op: "agent",
					decides: options?.decides,
					prompt,
					label: options?.label,
					phase: options?.phase,
					model: options?.model,
					effort: options?.effort,
					parts: handles,
					data: options?.data === undefined ? undefined : asJson(options.data),
					schema:
						schema === undefined ? undefined : asJson(z.toJSONSchema(schema, { io: "input" })),
					tools: options?.tools ?? true,
				},
				async (value, normalized) => {
					const parsed = shape.safeParse(value);
					if (!parsed.success) {
						return {
							malformed: parsed.error.issues
								.map((issue) => `${issue.path.join(".")}: ${issue.message}`)
								.join("\n")
								.slice(0, 8000),
						};
					}
					if (!normalized || check === undefined) {
						return {};
					}
					// oxlint-disable-next-line typescript/no-unsafe-type-assertion -- The overload pairs the check with the schema output.
					return { refused: check(parsed.data as never)?.slice(0, 8000) };
				},
			);
			context.agents.add(pendingAnswer);
			try {
				const answer = await pendingAnswer;
				context.cost.value += answer.tokens;
				return shape.parse(answer.value);
			} finally {
				context.agents.delete(pendingAnswer);
				context.open.active = false;
			}
		},
	});
	if (job.root) {
		bindReview({
			review: async (practice, options) =>
				request({ op: "review", practice: practice.key, ...options }),
			save: async (practice, value) =>
				request({
					op: "save",
					practice: practice.key,
					...(value instanceof Error
						? { failure: workflowFailure(value) }
						: { result: asJson(value) }),
				}),
		});
	}
	restrictGlobals();
	const resultValue = await invoke(job.file, job.args, initial, true);
	const final = { kind: "result", value: resultValue } as const;
	const limit = job.run === true ? 32_768 : MAX_IPC_MESSAGE_BYTES;
	if (bytes(serialize(final)) > limit) {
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
