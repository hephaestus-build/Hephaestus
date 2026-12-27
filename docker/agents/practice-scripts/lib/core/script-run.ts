/**
 * The host's side of one custom program's process: its grants, its requests, its deadline and its
 * final value. The host answers each request once, and ends the process at its review or at the
 * practice's deadline.
 */
import { fork } from "node:child_process";
import { existsSync } from "node:fs";
import path from "node:path";
import { setTimeout as sleep } from "node:timers/promises";

import {
	metaSchema,
	parseReviewOptions,
	type Candidate,
	type ReviewOptions,
	type StopReason,
} from "./contract.ts";
import type { EvidenceReader } from "./evidence-reader.ts";
import {
	childMessageSchema,
	messageValue,
	type AbortReason,
	type ChildMessage,
	type HostMessage,
	type ProgramJob,
} from "./ipc.ts";
import { isJsonObject } from "./json.ts";
import { reasonOf, UnratedError } from "./practice-script.ts";
import { declaredInputs } from "./program-context.ts";

const CHILD_HEAP_MB = 256;
/** Time reserved to settle a program and its requests. */
export const RETURN_MS = 5000;
const STOP_STEP_MS = 1000;
/** The most memory that one script process can hold on its heap. */
export const SCRIPT_HEAP_BYTES = CHILD_HEAP_MB * 1024 * 1024;

export class ProgramSettlementError extends Error {
	override name = "ProgramSettlementError";
}
/** The most requests that one program can have open. */
export const MAX_IN_FLIGHT = 32;
export const MAX_ERROR_CHARS = 2000;
const MAX_OUTPUT_CHARS = 64 * 1024;

/** What starts a program's process: its Node flags, and how long it may run. */
export interface ProgramStart {
	execArgv: readonly string[];
	timeoutMs: number;
}

/** A program's process. It may run on another side of a trust boundary, so what it says is untrusted. */
export interface ProgramProcess {
	readonly connected: boolean;
	send: (message: HostMessage) => void;
	disconnect: () => void;
	kill: (signal?: "SIGTERM" | "SIGKILL") => void;
	onOutput: (listener: (chunk: Buffer) => void) => void;
	onMessage: (listener: (raw: unknown) => void) => void;
	/** `signal` names what killed the process, if a signal did. */
	onClose: (listener: (signal: string | null) => void) => void;
	onError: (listener: (failure: Error) => void) => void;
}

/** The program's process as a child of this one. */
export function forkedProgram(start: ProgramStart): ProgramProcess {
	const child = fork(
		path.join(import.meta.dirname, "../..", `child${path.extname(import.meta.filename)}`),
		[],
		{
			env: {},
			execArgv: [...start.execArgv],
			stdio: ["ignore", "pipe", "pipe", "ipc"],
			serialization: "advanced",
		},
	);
	const closed = Promise.withResolvers<string | null>();
	child.once("close", (_code, signal) => closed.resolve(signal));
	const exited = Promise.withResolvers<string | null>();
	child.once("exit", (_code, signal) => exited.resolve(signal));
	const outputClosed = Promise.all(
		[child.stdout, child.stderr].map(async (stream) => {
			if (stream !== null && !stream.closed) {
				const end = Promise.withResolvers<undefined>();
				stream.once("close", () => end.resolve(undefined));
				await end.promise;
			}
		}),
	);
	return {
		get connected() {
			return child.connected;
		},
		send: (message) => {
			child.send(message);
		},
		disconnect: () => {
			if (child.connected) {
				const disconnected = Promise.withResolvers<undefined>();
				child.once("disconnect", () => disconnected.resolve(undefined));
				child.disconnect();
				// Node can omit the child's close event after a parent-initiated IPC disconnect.
				void (async () => {
					const [signal] = await Promise.all([exited.promise, disconnected.promise, outputClosed]);
					closed.resolve(signal);
				})();
			}
		},
		kill: (signal = "SIGKILL") => {
			child.kill(signal);
		},
		onOutput: (listener) => {
			child.stdout?.on("data", listener);
			child.stderr?.on("data", listener);
		},
		onMessage: (listener) => {
			child.on("message", listener);
		},
		onClose: (listener) => {
			void (async () => listener(await closed.promise))();
		},
		onError: (listener) => {
			child.on("error", listener);
		},
	};
}

export interface ProcessClose {
	signal: string | null;
}

export const CLOSE_FAILURE =
	"the program did not close after IPC exit, IPC disconnect, SIGTERM, and SIGKILL";

/** The Node flags of a program's process: it reads the given folders, writes nothing and has a bounded heap. */
export const programFlags = (readable: readonly string[]): string[] => [
	"--permission",
	...readable.map((dir) => `--allow-fs-read=${dir}`),
	`--max-old-space-size=${CHILD_HEAP_MB}`,
];

/** Logs what the process prints, line by line and up to a bound. */
export function logOutput(child: ProgramProcess, name: string, log: (line: string) => void): void {
	let output = 0;
	child.onOutput((chunk) => {
		if (output >= MAX_OUTPUT_CHARS) {
			return;
		}
		const text = chunk.toString().slice(0, MAX_OUTPUT_CHARS - output);
		output += text.length;
		for (const line of text.split("\n")) {
			if (line !== "") {
				log(`  [${name}] ${line}`);
			}
		}
		if (output >= MAX_OUTPUT_CHARS) {
			log(`  [${name}] (more output is not logged)`);
		}
	});
}

/** The container can deny signals. Try the two child-owned exits before sending a signal. */
export async function stopScript(
	child: ProgramProcess,
	closed: Promise<ProcessClose>,
): Promise<ProcessClose | null> {
	for (const step of [
		() => {
			if (child.connected) {
				child.send({ kind: "exit" });
			}
		},
		() => child.disconnect(),
		() => child.kill("SIGTERM"),
		() => child.kill("SIGKILL"),
	]) {
		try {
			step();
		} catch {
			// A failed stop can race with close. Observe close before trying the next step.
		}
		const timer = new AbortController();
		try {
			const result = await Promise.race([
				closed,
				sleep(STOP_STEP_MS, null, { signal: timer.signal }),
			]);
			if (result !== null) {
				return result;
			}
		} finally {
			timer.abort();
		}
	}
	return null;
}

/** The host's last transition for one program. These codes contain no program data. */
export type ProgramStep =
	| "start_child"
	| "await_meta"
	| "run_child"
	| "answer_read"
	| "hand_off_review"
	| "stop_child"
	| "drain_requests";

/** What the host gives one practice's program. */
export interface ProgramServices {
	/** Starts the program's process. */
	start: (start: ProgramStart) => ProgramProcess;
	reader: EvidenceReader;
	/** Run one review of this practice. It rejects with `UnratedError` when the session gives no result. */
	review: (options: ReviewOptions, signal: AbortSignal) => Promise<Candidate>;
	signal: AbortSignal;
	log: (line: string) => void;
	step?: (step: ProgramStep) => void;
}

export interface ProgramExecution {
	value?: unknown;
	/** What the kits could not trust in the capture while the program ran. */
	captureFailures?: readonly string[];
	failure?: { stopReason: StopReason; error: string };
	calls: { review: number };
}

interface OpenRequest {
	kind: "read" | "review";
	call: AbortController;
}

export const messageOf = (error: unknown) =>
	error instanceof Error ? error.message : String(error);
export const cut = (text: string) => text.slice(0, MAX_ERROR_CHARS).toWellFormed();

export const noCalls = (): ProgramExecution["calls"] => ({ review: 0 });

/**
 * The folders a program's process may read: the toolkit install, the dependency folders that the
 * library resolves from, and the given inputs. In the image the dependencies are inside the install;
 * in a checkout they are above it.
 */
export function readableRoots(inputs: readonly string[]): string[] {
	const install = path.resolve(import.meta.dirname, "../..");
	// `@types/node` declares the permission API always present; without `--permission` it is undefined.
	const permission = process.permission as NodeJS.ProcessPermission | undefined;
	const dependencies: string[] = [];
	for (let dir = install; ; dir = path.dirname(dir)) {
		const candidate = path.join(dir, "node_modules");
		// Under the permission model a probe of an ungranted folder throws: a child gets only what the
		// host may read itself.
		if ((permission?.has("fs.read", candidate) ?? true) && existsSync(candidate)) {
			dependencies.push(candidate);
		}
		if (path.dirname(dir) === dir) {
			break;
		}
	}
	return [install, ...dependencies, ...inputs]
		.filter((dir) => dir !== "")
		.map((dir) => path.resolve(dir));
}

export function abortReasonOf(signal: AbortSignal): AbortReason {
	const reason: unknown = signal.reason;
	return reason instanceof UnratedError &&
		(reason.reason === "budget" || reason.reason === "cancelled")
		? reason.reason
		: "deadline";
}

/** Why a run that `signal` ended has no result. A program never hears `unavailable`: its abort stays a deadline. */
export function stopReasonOf(signal: AbortSignal) {
	const reason: unknown = signal.reason;
	return reason instanceof UnratedError && reason.reason === "unavailable"
		? "unavailable"
		: abortReasonOf(signal);
}

/**
 * Run one custom program in its own process, until it returns, fails, asks for its review or reaches
 * its deadline. Its value is returned unchecked: the host validates it as a candidate.
 */
export async function runCustomProgram(
	modulePath: string,
	job: ProgramJob,
	services: ProgramServices,
): Promise<ProgramExecution> {
	const { slug } = job;
	const calls = noCalls();
	if (services.signal.aborted || Date.now() >= job.deadline) {
		const stopReason = services.signal.aborted ? stopReasonOf(services.signal) : "deadline";
		return {
			failure: {
				stopReason,
				error: `the host stopped this program before it started: ${stopReason}`,
			},
			calls,
		};
	}
	// Its own file and the toolkit: another practice's program and inputs stay out of reach.
	const staged = path.dirname(path.dirname(modulePath));
	const readable = readableRoots([modulePath, path.join(staged, "lib"), path.join(staged, "kits")]);
	services.step?.("start_child");
	const child = services.start({
		execArgv: programFlags(readable),
		timeoutMs: Math.max(0, job.deadline - Date.now()) + RETURN_MS,
	});
	logOutput(child, slug, services.log);

	const stopped = new AbortController();
	let ended = false;
	// The program ends at its review (see answerReview), so its exit does not stop the session it handed to.
	const handOff = { happened: false };
	const reviewEnded = Promise.withResolvers<undefined>();
	const processClosed = Promise.withResolvers<ProcessClose>();
	const processDone = Promise.withResolvers<ProcessClose | null>();
	let stopping = false;
	const stopChild = () => {
		if (!stopping) {
			stopping = true;
			services.step?.("stop_child");
			void (async () => {
				processDone.resolve(await stopScript(child, processClosed.promise));
			})();
		}
	};
	const endProgram = () => {
		ended = true;
		stopped.abort(new UnratedError("deadline", "the program ended"));
	};
	child.onClose((exitSignal) => {
		const exit = { signal: exitSignal };
		processClosed.resolve(exit);
		processDone.resolve(exit);
		stopping = true;
		if (!handOff.happened) {
			endProgram();
		}
	});
	const signal = AbortSignal.any([stopped.signal, services.signal]);
	let aborted: AbortReason | undefined;
	/** Why the host stopped the program. The program hears only `aborted`, which has no word for a lost side. */
	let hostStop: StopReason | undefined;
	const open = new Map<number, OpenRequest>();
	let lastRequestId = -1;
	const outstanding = new Map<OpenRequest, Promise<void>>();
	let reviewDrainTimer: ReturnType<typeof setTimeout> | undefined;
	const reply = (message: Extract<HostMessage, { id: number }>) => {
		if (open.has(message.id) && child.connected && !handOff.happened) {
			child.send(message);
		}
		// Only now: a reply that could not go leaves the request open for its failure.
		open.delete(message.id);
	};
	const refuseRequest = (kind: "read" | "review", id: number, reason: AbortReason) => {
		if (child.connected) {
			child.send({ kind: `${kind}-failed`, id, reason, message: `stopped: ${reason}` });
		}
	};
	const sendAbort = (reason: AbortReason, stopReason: StopReason = reason) => {
		if (aborted !== undefined) {
			return;
		}
		aborted = reason;
		hostStop = stopReason;
		settled = {
			failure: { stopReason, error: `the host stopped this program: ${stopReason}` },
		};
		if (child.connected) {
			child.send({ kind: "abort", reason } satisfies HostMessage);
		}
		// Stop each open call before its refusal: the child can return as soon as it receives one.
		for (const [id, request] of open) {
			request.call.abort(new UnratedError(reason, `the host stopped this program: ${reason}`));
			refuseRequest(request.kind, id, reason);
		}
		open.clear();
		stopChild();
		if (handOff.happened) {
			reviewDrainTimer = setTimeout(() => reviewEnded.resolve(undefined), RETURN_MS);
		}
	};
	signal.addEventListener(
		"abort",
		() => {
			if (!ended) {
				sendAbort(abortReasonOf(signal), stopReasonOf(signal));
				return;
			}
			for (const { call } of open.values()) {
				call.abort(new UnratedError("error", "the program ended"));
			}
			open.clear();
		},
		{ once: true },
	);

	let settled: Omit<ProgramExecution, "calls"> | undefined;
	let finished = false;
	let metaAccepted = false;

	const fail = (stopReason: StopReason, error: string) => {
		settled ??= { failure: { stopReason, error: cut(error) } };
		stopChild();
	};

	/**
	 * A script returns what `ctx.review` returned, so its process has nothing left to do while the model works.
	 * The host ends it now and returns the session's candidate itself. Its other requests end with it.
	 */
	const answerReview = async (
		message: Extract<ChildMessage, { kind: "review" }>,
		call: AbortSignal,
	) => {
		const { id } = message;
		const parsed = parseReviewOptions(message.options);
		if ("error" in parsed) {
			reply({ kind: "review-failed", id, reason: "error", message: parsed.error });
			return;
		}
		handOff.happened = true;
		calls.review += 1;
		for (const [other, request] of open) {
			if (other !== id) {
				request.call.abort(new UnratedError("cancelled", "the program ended at its review"));
			}
		}
		stopChild();
		try {
			if ((await processDone.promise) === null) {
				return;
			}
			call.throwIfAborted();
			const candidate = await services.review(parsed.options, call);
			settled ??= {
				value: structuredClone(candidate),
				captureFailures: message.captureFailures,
			};
		} catch (error) {
			settled ??= { failure: { stopReason: reasonOf(error), error: cut(messageOf(error)) } };
		} finally {
			open.delete(id);
			endProgram();
			reviewEnded.resolve(undefined);
		}
	};

	const answerRead = async (
		message: Extract<ChildMessage, { kind: "read" }>,
		call: AbortSignal,
	) => {
		try {
			reply({
				kind: "read-result",
				id: message.id,
				value: await services.reader.answer(message.request, call),
			});
		} catch (error) {
			reply({
				kind: "read-failed",
				id: message.id,
				reason: reasonOf(error),
				message: cut(messageOf(error)),
			});
		}
	};

	const acceptMeta = (value: unknown) => {
		if (metaAccepted) {
			fail("invalid-program", "meta was sent twice");
			return;
		}
		if (!metaSchema.safeParse(value).success) {
			fail(
				"invalid-program",
				"A practice script must declare empty meta. Rewrite the script for this API.",
			);
			return;
		}
		metaAccepted = true;
		if (open.size === 0) {
			services.step?.("run_child");
		}
		child.send({ kind: "meta-accepted" } satisfies HostMessage);
	};

	const answerRequest = async (
		message: Extract<ChildMessage, { kind: "read" | "review" }>,
		request: OpenRequest,
		callSignal: AbortSignal,
	) => {
		try {
			if (message.kind === "read") {
				services.step?.("answer_read");
				await answerRead(message, callSignal);
			} else {
				services.step?.("hand_off_review");
				await answerReview(message, callSignal);
			}
		} catch (error) {
			fail("error", `the host could not answer a ${message.kind} request: ${messageOf(error)}`);
		} finally {
			outstanding.delete(request);
			if (message.kind === "read" && open.size === 0 && !stopping && !handOff.happened) {
				services.step?.(metaAccepted ? "run_child" : "await_meta");
			}
		}
	};

	child.onMessage((raw) => {
		if (handOff.happened) {
			return;
		}
		if (aborted === undefined && Date.now() >= job.deadline) {
			sendAbort("deadline");
		}
		if (settled !== undefined && aborted === undefined && !finished) {
			return;
		}
		const read = messageValue(raw);
		if ("error" in read) {
			fail("error", read.error);
			return;
		}
		const { value } = read;
		if (finished && isJsonObject(value) && (value.kind === "result" || value.kind === "failed")) {
			settled = {
				failure: { stopReason: "error", error: "the program sent a second final message" },
			};
			stopChild();
			return;
		}
		if (settled !== undefined && aborted === undefined) {
			return;
		}
		const parsed = childMessageSchema.safeParse(value);
		if (!parsed.success) {
			fail("error", "the program's process sent a message the host does not accept");
			return;
		}
		const message = parsed.data;
		switch (message.kind) {
			case "meta": {
				acceptMeta(message.meta);
				return;
			}
			case "log": {
				services.log(`  [${slug}] ${message.text}`);
				return;
			}
			case "result": {
				if (!metaAccepted) {
					fail("invalid-program", "the program sent its result before meta");
					return;
				}
				finished = true;
				if (aborted !== undefined) {
					return;
				}
				settled = { value: message.value, captureFailures: message.captureFailures };
				stopChild();
				return;
			}
			case "failed": {
				finished = true;
				const reason = message.reason ?? (metaAccepted ? "error" : "invalid-program");
				settled = {
					failure: {
						stopReason: hostStop ?? reason,
						error: cut(message.message),
					},
				};
				stopChild();
				return;
			}
			case "read":
			case "review": {
				if (message.kind === "review" && !metaAccepted) {
					fail("invalid-program", `the program sent a ${message.kind} request before meta`);
					return;
				}
				// Only rising ids pass, because whether the first use is still open depends on scheduling. A
				// program's process does this by counting, and no count of its requests grows the host's memory.
				if (message.id <= lastRequestId) {
					fail("error", `the program reused the id of request ${message.id}`);
					return;
				}
				lastRequestId = message.id;
				if (open.size >= MAX_IN_FLIGHT) {
					fail("error", `more than ${MAX_IN_FLIGHT} requests at once`);
					return;
				}
				if (aborted !== undefined) {
					refuseRequest(message.kind, message.id, aborted);
					return;
				}
				const call = new AbortController();
				const request: OpenRequest = { kind: message.kind, call };
				open.set(message.id, request);
				const callSignal = AbortSignal.any([signal, call.signal]);
				const answering = answerRequest(message, request, callSignal);
				outstanding.set(request, answering);
			}
		}
	});
	child.onError((failure) => {
		// IPC and signals can fail during stop. The close deadline decides that outcome.
		if (!stopping) {
			fail("error", messageOf(failure));
		}
	});
	const deadline = setTimeout(() => sendAbort("deadline"), Math.max(0, job.deadline - Date.now()));
	services.step?.("await_meta");
	const { files, now } = job;
	child.send({
		kind: "job",
		job: {
			slug,
			files,
			now,
			deadline: job.deadline,
			inputs: declaredInputs(job.inputs),
			modulePath,
		},
	} satisfies HostMessage);
	const exit = await processDone.promise;
	if (exit !== null && handOff.happened) {
		await reviewEnded.promise;
	}
	clearTimeout(deadline);
	clearTimeout(reviewDrainTimer);
	if (exit === null) {
		endProgram();
		return {
			failure: {
				stopReason: hostStop ?? settled?.failure?.stopReason ?? "error",
				error: CLOSE_FAILURE,
			},
			calls,
		};
	}
	services.step?.("drain_requests");
	const drainTimer = new AbortController();
	try {
		const drained = await Promise.race([
			Promise.allSettled(outstanding.values()),
			sleep(RETURN_MS, null, { signal: drainTimer.signal }),
		]);
		if (drained === null) {
			throw new ProgramSettlementError("the program's requests did not stop after cancellation");
		}
	} finally {
		drainTimer.abort();
	}
	const done = (outcome: Omit<ProgramExecution, "calls">): ProgramExecution => ({
		...outcome,
		calls: { ...calls },
	});
	if (settled !== undefined) {
		return done(settled);
	}
	if (aborted !== undefined) {
		return done({
			failure: {
				stopReason: hostStop ?? "deadline",
				error: "the program did not return before its deadline",
			},
		});
	}
	return done({
		failure: {
			stopReason: "error",
			error:
				exit.signal === null
					? "the program's process ended without a result"
					: `the program's process was killed by ${exit.signal}`,
		},
	});
}
