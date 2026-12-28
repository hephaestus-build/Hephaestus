// Workflow packages run without credentials and request what they need through the host.
import { promisify } from "node:util";

import type {
	HostMessage,
	ReadRequest,
	ReadValues,
	WorkflowJob,
	WorkflowMessage,
} from "./lib/core/ipc.ts";
import { isJsonObject } from "./lib/core/json.ts";
import { reasonOf, UnratedError } from "./lib/core/practice-script.ts";
import { guardWorkflowImports, workflowFile } from "./lib/core/script-imports.ts";
import {
	isWorkflowDefinition,
	NOT_A_WORKFLOW_ERROR,
	workflowContext,
} from "./lib/core/workflow.ts";

const send = process.send?.bind(process);
const exit = process.exit.bind(process);
if (send === undefined) {
	throw new Error("The program child runs only as a process forked by the program host");
}
const post = (message: WorkflowMessage) => send(JSON.stringify(message));

// Keep IPC connected until the final message finishes sending.
const postLast = promisify((message: WorkflowMessage, sent: (error: Error | null) => void) => {
	send(JSON.stringify(message), undefined, undefined, sent);
});

const pending = new Map<number, (message: HostMessage) => void>();
let nextId = 0;
const stopped = new AbortController();

// Host messages are trusted; only the routing field needs validation.
function isHostMessage(value: unknown): value is HostMessage {
	return isJsonObject(value) && typeof value.kind === "string";
}

const jobArrived = Promise.withResolvers<unknown>();
process.once("message", jobArrived.resolve);
process.once("disconnect", () => exit(0));
process.on("message", (message: unknown) => {
	if (!isHostMessage(message) || message.kind === "workflow") {
		return;
	}
	if (message.kind === "exit") {
		return exit(0);
	}
	if (message.kind === "abort") {
		stopped.abort(
			new UnratedError(message.reason, `the host stopped this program: ${message.reason}`),
		);
		return;
	}
	const waiter = pending.get(message.id);
	pending.delete(message.id);
	waiter?.(message);
});

async function request(make: (id: number) => WorkflowMessage): Promise<HostMessage> {
	const id = nextId;
	nextId += 1;
	const reply = Promise.withResolvers<HostMessage>();
	pending.set(id, reply.resolve);
	post(make(id));
	return reply.promise;
}

async function read<R extends ReadRequest>(readRequest: R): Promise<ReadValues[R["op"]]>;
async function read(readRequest: ReadRequest): Promise<ReadValues[keyof ReadValues]> {
	stopped.signal.throwIfAborted();
	const reply = await request((id) => ({ kind: "read", id, request: readRequest }));
	if (reply.kind === "read-result") {
		return reply.value;
	}
	if (reply.kind === "read-failed") {
		throw new UnratedError(reply.reason, reply.message);
	}
	throw new Error("unexpected reply to a read");
}

async function runWorkflowPackage(job: WorkflowJob): Promise<void> {
	guardWorkflowImports(job.code);
	const mod: unknown = await import(workflowFile(job.child?.file));
	const exported: unknown = isJsonObject(mod) ? mod.default : undefined;
	if (!isWorkflowDefinition(exported)) {
		throw new Error(NOT_A_WORKFLOW_ERROR);
	}
	post({ kind: "started" });
	const ctx = workflowContext(job, {
		read,
		ask: async (asked) => {
			const reply = await request((id) => ({ ...asked, id }));
			if (reply.kind === "step-failed") {
				throw new UnratedError(reply.reason, reply.message);
			}
			return reply.kind === "step-done" ? reply.value : undefined;
		},
		tell: (message) => {
			post(message);
		},
	});
	const value = await exported.workflow(ctx);
	await postLast({ kind: "result", value: job.child && value });
}

const first = await jobArrived.promise;
try {
	if (isHostMessage(first) && first.kind === "workflow") {
		await runWorkflowPackage(first.job);
	} else {
		throw new Error("the host sends the job first");
	}
} catch (error) {
	// A package is foreign code (DB-stored data), so it can throw a non-Error value.
	await postLast({
		kind: "failed",
		message: error instanceof Error ? error.message : String(error),
		reason: reasonOf(error),
	});
} finally {
	if (process.connected) {
		process.disconnect?.();
	}
}
