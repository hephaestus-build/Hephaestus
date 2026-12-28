/* oxlint-disable import/no-relative-parent-imports -- The compiled toolkit keeps the same relative module layout. */
import { addAbortListener } from "node:events";

import {
	MAX_IPC_MESSAGE_BYTES,
	MAX_LOG_CHARS,
	messageValue,
	workflowMessageSchema,
	type AnswerCheck,
	type Request,
	type WorkflowJob,
} from "../lib/core/ipc.ts";
import {
	CLOSE_FAILURE,
	MAX_IN_FLIGHT,
	forkedProgram,
	logOutput,
	programFlags,
	readableRoots,
	stopProgram,
	type ProcessClose,
} from "../lib/core/script-run.ts";
import { errorWith, workflowFailure } from "../lib/core/workflow-failure.ts";
import type { Json, Meta } from "../lib/workflow.ts";
import { AttemptEndedError, AwayError } from "./contract.ts";

export const endsAttempt = (error: unknown) =>
	error instanceof AttemptEndedError || error instanceof AwayError;

const IDLE_MS = 60_000;
const RSS_SAMPLE_MS = 250;
export const PROGRAM_MEMORY = 768 * 1024 * 1024;

export interface ProgramRequest {
	id: number;
	request: Request;
	at?: string;
	meta: Meta;
	practiceMeta: Meta;
	check: (answer: Json, normalized?: boolean) => Promise<AnswerCheck>;
	session?: string;
	branch?: string;
	signal: AbortSignal;
}

interface ProgramActions {
	signal: AbortSignal;
	mark: (path: string) => void;
	log: (line: string, session?: string) => void;
	markListed: () => void;
	markChange: (paths: readonly string[]) => void;
	request: (request: ProgramRequest) => Promise<unknown>;
	stop: (error: AttemptEndedError | AwayError) => void;
}

export async function runProgram(job: WorkflowJob, actions: ProgramActions): Promise<Json> {
	actions.signal.throwIfAborted();
	const process = forkedProgram({
		execArgv: programFlags(readableRoots([]), job.run === true),
		timeoutMs: 0,
	});
	const closed = Promise.withResolvers<ProcessClose>();
	const done = Promise.withResolvers<Json>();
	const local = new AbortController();
	const signal = AbortSignal.any([actions.signal, local.signal]);
	const checks = new Map<number, (value: AnswerCheck) => void>();
	const active = new Set<number>();
	const pending = new Set<Promise<void>>();
	let checkId = 0;
	let meta: Meta | undefined;
	let ended = false;
	const at = `${job.file}:1:1`;
	const fail = (error: unknown) => {
		if (endsAttempt(error)) {
			actions.stop(error);
		}
		done.reject(error);
	};
	let idle: ReturnType<typeof setTimeout> | undefined;
	const watchIdle = () => {
		clearTimeout(idle);
		if (!signal.aborted && active.size === 0) {
			idle = setTimeout(
				() =>
					fail(
						errorWith({
							reason: "TIME",
							message: "The workflow ran for one minute without a call.",
							at,
						}),
					),
				IDLE_MS,
			);
		}
	};
	watchIdle();
	const memoryLimit = job.run === true ? 256 * 1024 * 1024 : PROGRAM_MEMORY;
	let sample: ReturnType<typeof setTimeout> | undefined;
	async function watchMemory() {
		const resident = await process.residentBytes();
		if (resident === null || signal.aborted) {
			return;
		}
		if (resident > memoryLimit) {
			fail(errorWith({ reason: "LIMIT", message: "The program reached its memory limit.", at }));
			return;
		}
		sample = setTimeout(() => {
			void watchMemory();
		}, RSS_SAMPLE_MS);
	}
	sample = setTimeout(() => {
		void watchMemory();
	}, RSS_SAMPLE_MS);
	const bad = (message: string) => fail(errorWith({ reason: "WORKFLOW_FAILED", message, at }));
	logOutput(process, job.file, (line) => {
		if (!signal.aborted) {
			actions.log(line.slice(0, MAX_LOG_CHARS));
		}
	});
	process.onClose((event) => {
		closed.resolve({ signal: event });
		if (!ended) {
			bad(`The workflow exited without returning a result${event === null ? "" : ` (${event})`}.`);
		}
	});
	process.onError(fail);

	async function ask(
		message: Extract<ReturnType<typeof workflowMessageSchema.parse>, { kind: "request" }>,
		declared: Meta,
	) {
		const { id, request, at: place, session, branch } = message;
		active.add(id);
		watchIdle();
		try {
			const value = await actions.request({
				id,
				request,
				at: place,
				meta: message.meta ?? declared,
				practiceMeta: declared,
				session,
				branch,
				signal,
				check: async (answer, normalized = false) => {
					signal.throwIfAborted();
					checkId += 1;
					const check = checkId;
					const reply = Promise.withResolvers<AnswerCheck>();
					checks.set(check, reply.resolve);
					process.send({ kind: "check", id: check, request: id, value: answer, normalized });
					return reply.promise;
				},
			});
			signal.throwIfAborted();
			if (Buffer.byteLength(JSON.stringify(value ?? null)) > MAX_IPC_MESSAGE_BYTES) {
				throw errorWith({
					reason: "LIMIT",
					message: "The host response exceeds the workflow message limit.",
				});
			}
			process.send({ kind: "reply", id, value });
		} catch (error) {
			const failure = workflowFailure(error, place);
			if (endsAttempt(error) || (job.root && request.op === "save")) {
				fail(error);
			} else if (!job.root && failure.reason === "LIMIT") {
				fail(errorWith(failure));
			} else if (!signal.aborted) {
				process.send({ kind: "rejected", id, failure });
			}
		} finally {
			active.delete(id);
			watchIdle();
		}
	}

	process.onMessage((raw) => {
		if (signal.aborted || ended) {
			return;
		}
		try {
			const parsed = messageValue(raw);
			if ("error" in parsed) {
				bad(parsed.error);
				return;
			}
			const decoded = workflowMessageSchema.safeParse(parsed.value);
			if (!decoded.success) {
				bad(`Invalid workflow message: ${decoded.error.issues[0]?.message ?? "unknown message"}.`);
				return;
			}
			const message = decoded.data;
			switch (message.kind) {
				case "started": {
					if (meta !== undefined) {
						bad("The workflow started twice.");
						return;
					}
					meta = message.meta;
					break;
				}
				case "request": {
					if (meta === undefined || active.has(message.id) || active.size >= MAX_IN_FLIGHT) {
						bad("The workflow sent too many requests or sent one before it started.");
						return;
					}
					const task = ask(message, meta);
					pending.add(task);
					void (async () => {
						try {
							await task;
						} catch (error) {
							fail(error);
						} finally {
							pending.delete(task);
						}
					})();
					break;
				}
				case "check": {
					checks.get(message.id)?.(message.check);
					checks.delete(message.id);
					break;
				}
				case "mark": {
					actions.mark(message.path);
					break;
				}
				case "change-listed": {
					actions.markListed();
					break;
				}
				case "change-read": {
					actions.markChange(message.paths);
					break;
				}
				case "log": {
					actions.log(message.text, message.session);
					break;
				}
				case "result": {
					if (active.size > 0) {
						bad("The workflow returned before its requests ended.");
						return;
					}
					ended = true;
					done.resolve(message.value);
					break;
				}
				case "failed": {
					ended = true;
					fail(errorWith(message.failure));
					break;
				}
			}
		} catch (error) {
			fail(error);
		}
	});
	const abort = addAbortListener(signal, () => fail(signal.reason));
	try {
		process.send({ kind: "workflow", job });
	} catch (error) {
		fail(error);
	}
	const [outcome] = await Promise.allSettled([done.promise] as const);
	abort[Symbol.dispose]();
	clearTimeout(idle);
	clearTimeout(sample);
	local.abort();
	for (const resolve of checks.values()) {
		resolve({ refused: "The workflow ended." });
	}
	const [status] = await Promise.all([
		stopProgram(process, closed.promise),
		Promise.allSettled(pending),
	]);
	actions.signal.throwIfAborted();
	if (status === null) {
		throw new Error(CLOSE_FAILURE);
	}
	if (outcome.status === "rejected") {
		throw outcome.reason;
	}
	return outcome.value;
}
