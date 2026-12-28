/**
 * The host's side of one run of a workflow package. The program asks for one step at a time. The host runs
 * the step, keeps what failed, and holds each result until the program ends.
 */
import { setTimeout as sleep } from "node:timers/promises";

import {
	parseReviewOptions,
	REASONS,
	type Candidate,
	type ReviewOptions,
	type StopReason,
} from "./contract.ts";
import type { EvidenceReader } from "./evidence-reader.ts";
import {
	messageValue,
	workflowMessageSchema,
	type Assignment,
	type ChildAnswer,
	type HostMessage,
	type ReadRequest,
	type WorkflowJob,
	type WorkflowMessage,
} from "./ipc.ts";
import { reasonOf, UnratedError, type UnratedReason } from "./practice-script.ts";
import {
	CLOSE_FAILURE,
	cut,
	logOutput,
	MAX_IN_FLIGHT,
	messageOf,
	programFlags,
	readableRoots,
	RETURN_MS,
	stopReasonOf,
	stopProgram,
	type ProcessClose,
	type ProgramProcess,
	type ProgramStart,
} from "./script-run.ts";
import { WorkflowAnswers, type WorkflowFailure, type WorkflowOutcome } from "./workflow-answers.ts";
import { UNFINISHED_READ } from "./workflow.ts";

export interface WorkflowStep {
	name: string;
	/** The practice named by the step or its round, or null for a shared step. */
	assignment: Assignment | null;
}

type AssignedStep = WorkflowStep & { assignment: Assignment };

/** The run that waits for a child workflow. Both add to the same results, and only the caller finishes its round. */
export interface WorkflowCaller {
	answers: WorkflowAnswers;
	/** The practice of the round in which the child runs. */
	assignment: Assignment | null;
	signal: AbortSignal;
}

export interface WorkflowServices {
	/** Starts the program's process. */
	start: (start: ProgramStart) => ProgramProcess;
	signal: AbortSignal;
	log: (line: string) => void;
	decide: (step: AssignedStep, value: unknown) => Promise<Candidate>;
	/** Runs the program of a child workflow with `runWorkflow` and this caller. Returns what the program returned. */
	workflow: (
		step: WorkflowStep & { file: string },
		input: unknown,
		caller: WorkflowCaller,
	) => Promise<unknown>;
	/** Runs one read step. `work` ends when the program has read what it wants through the given reader. */
	read: (
		step: WorkflowStep,
		work: (reader: Pick<EvidenceReader, "answer">) => Promise<void>,
		signal: AbortSignal,
	) => Promise<void>;
	/** Runs one review of the practice, and returns its candidate as the program and the host both use it. */
	review: (
		step: AssignedStep & { prompt?: string },
		options: ReviewOptions,
		signal: AbortSignal,
	) => Promise<Candidate>;
}

/** A service throws it when the whole run must end, such as after a refused step or without a gateway. */
export class WorkflowStopError extends Error {
	override name = "WorkflowStopError";
	readonly reason: StopReason;

	constructor(reason: StopReason, message: string, options?: ErrorOptions) {
		super(message, options);
		this.reason = reason;
	}
}

const stoppedByHost = (stopReason: StopReason): WorkflowFailure => ({
	// "unavailable" is a read that failed. A run that the host stopped has another attempt.
	stopReason: stopReason === "unavailable" ? "error" : stopReason,
	error: `the host stopped this program: ${stopReason}`,
});

/** The program threw it itself, so another attempt on the same copy of the work meets it again. */
const OWN_ERROR = Symbol("own error");
const ownError = (message: string) => new Error(message, { cause: OWN_ERROR });

/** The failure of a child workflow as an error of its step. Its caller then ends for the same reason. */
export function errorOf({ stopReason, error, stops }: WorkflowFailure): Error {
	if (stops) {
		return new WorkflowStopError(stopReason, error);
	}
	const reason = REASONS.find((each) => each === stopReason);
	return stopReason === "invalid-program"
		? ownError(error)
		: new UnratedError(reason ?? "error", error);
}

interface OpenRead {
	reader: Pick<EvidenceReader, "answer">;
	signal: AbortSignal;
	inFlight: number;
	/** Why single reads failed. They can explain this step only. */
	failedReads: Set<UnratedReason>;
	failure?: unknown;
	/** Ends the step. The host answers the request with this id when the step is settled. */
	end: (id: number, failure?: unknown) => void;
}

interface OpenStep {
	call: AbortController;
	settled: Promise<unknown>;
}

/** Only the signal of the host cancels a run, and that ends it before any step does. */
const reasonOfStep = (error: unknown): UnratedReason => {
	const reason = reasonOf(error);
	return reason === "cancelled" ? "error" : reason;
};

/** Why a program or a practice failed. "error" alone is a technical failure, which can pass. */
const failureReason = (error: unknown): StopReason =>
	error instanceof Error && error.cause === OWN_ERROR ? "invalid-program" : reasonOfStep(error);

/** What a program or a kit can say about the captured work. Other reasons must come from the host. */
const PROGRAM_REASONS: ReadonlySet<StopReason> = new Set<StopReason>([
	"no-access",
	"too-large",
	"unavailable",
]);

const reasonOfRead = (step: OpenRead, reason: UnratedReason): UnratedReason =>
	PROGRAM_REASONS.has(reason) || (reason === "refused" && step.failedReads.has(reason))
		? reason
		: "error";

/** Runs the program of one package until it ends, fails or reaches its deadline. */
export async function runWorkflow(
	job: WorkflowJob,
	services: WorkflowServices,
	caller?: WorkflowCaller,
): Promise<WorkflowOutcome> {
	const answers = caller?.answers ?? new WorkflowAnswers(job.assignments);
	const within = caller?.assignment ?? null;
	const assignments = within === null ? job.assignments : [within];
	const assignmentOf = (key: string) => assignments.find((each) => each.key === key);
	const late = () => Date.now() >= job.deadline;
	if (services.signal.aborted || late()) {
		return answers.outcome(
			stoppedByHost(services.signal.aborted ? stopReasonOf(services.signal) : "deadline"),
		);
	}
	const child = services.start({
		execArgv: programFlags(readableRoots([])),
		timeoutMs: Math.max(0, job.deadline - Date.now()) + RETURN_MS,
	});
	logOutput(child, "workflow", services.log);

	const processClosed = Promise.withResolvers<ProcessClose>();
	const processDone = Promise.withResolvers<ProcessClose | null>();
	const stopped = new AbortController();
	const outstanding = new Set<Promise<void>>();
	let ended: { failure?: WorkflowFailure } | undefined;
	let started = false;
	let lastRequestId = -1;
	let current = within;
	let inRound = false;
	let returned: unknown;
	let open: OpenStep | null = null;
	let reading: OpenRead | null = null;

	const track = (work: Promise<void>) => {
		outstanding.add(work);
		void (async () => {
			await work;
			outstanding.delete(work);
		})();
	};
	/** Ends the run. The first reason counts. */
	const end = (failure?: WorkflowFailure) => {
		if (ended !== undefined) {
			return;
		}
		ended = failure === undefined ? {} : { failure: { ...failure, error: cut(failure.error) } };
		stopped.abort(new UnratedError("cancelled", "the program ended"));
		void (async () => {
			processDone.resolve(await stopProgram(child, processClosed.promise));
		})();
	};
	const reply = (message: HostMessage) => {
		if (ended === undefined && child.connected) {
			child.send(message);
		}
	};
	/** In the round of its caller, a child can pass on only a failure of that practice. */
	const hadFailure = (reason?: StopReason) =>
		within === null ? answers.hasFailure(reason) : answers.failure(within.key) !== undefined;
	// A failure that the program can rethrow from one practice proves nothing about the others.
	const reasonOfProgram = (reason?: StopReason) =>
		reason === "invalid-program" ||
		(reason !== undefined && PROGRAM_REASONS.has(reason) && !hadFailure(reason))
			? reason
			: "error";

	// Only a round of ctx.each can continue past a failed step, and only on the next assignment.
	const fail = (error: unknown, named: Assignment | null = current) => {
		if (ended !== undefined) {
			return;
		}
		if (error instanceof WorkflowStopError) {
			end({ stopReason: error.reason, error: error.message, stops: true });
			return;
		}
		const failure = { stopReason: failureReason(error), error: cut(messageOf(error)) };
		if (named === null) {
			end({ ...failure, stopReason: reasonOfProgram(failure.stopReason) });
			return;
		}
		answers.fail(named.key, failure);
		if (current === null) {
			end({ ...failure, stopReason: "error" });
			return;
		}
		open?.call.abort(new UnratedError("cancelled", "the work on this practice failed"));
	};
	/**
	 * The captured copy is the same in each attempt, so "error", which asks for another one, is no end of a read. A
	 * read that the host denied is evidence that nobody read. Another refusal is about the step.
	 */
	const failRead = (error: unknown, denied: boolean) => {
		if (ended !== undefined || error instanceof WorkflowStopError) {
			return;
		}
		const reason = failureReason(error);
		const told = current === null ? reasonOfProgram(reason) : reason;
		const failure = {
			stopReason:
				told === "error" || (told === "refused" && denied) ? ("unavailable" as const) : told,
			error: cut(messageOf(error)),
		};
		if (current === null) {
			end(failure);
		} else {
			answers.fail(current.key, failure);
		}
	};
	const refuse = (id: number, error: unknown, named?: Assignment) => {
		fail(error, named);
		const reason = reasonOfStep(error);
		reply({ kind: "step-failed", id, reason, message: cut(messageOf(error)) });
	};

	/** Why no step can start now. It is a failure of the program, so that no program goes on as if it had the step. */
	const notNow = (key: string | undefined): Error | null => {
		if (open !== null) {
			return ownError("a step still runs: wait for each step before the next one");
		}
		if (key !== undefined && answers.failure(key) !== undefined) {
			return new Error("the work on this practice failed before");
		}
		return null;
	};

	const runStep = (
		id: number,
		work: (
			signal: AbortSignal,
			answerTo: (id: number) => void,
		) => Promise<Candidate | ChildAnswer | null>,
		named?: Assignment,
	) => {
		const call = new AbortController();
		const signal = AbortSignal.any([services.signal, stopped.signal, call.signal]);
		let request = id;
		const settled = Promise.withResolvers<undefined>();
		open = { call, settled: settled.promise };
		track(
			(async () => {
				try {
					const value = await work(signal, (next) => {
						request = next;
					});
					signal.throwIfAborted();
					open = null;
					reply({ kind: "step-done", id: request, ...(value === null ? {} : { value }) });
				} catch (error) {
					open = null;
					refuse(request, error, named);
				} finally {
					settled.resolve(undefined);
				}
			})(),
		);
	};

	const readStep = ({ id, step }: Extract<WorkflowMessage, { kind: "read-step" }>) => {
		runStep(id, async (signal, answerTo) => {
			const failedReads: OpenRead["failedReads"] = new Set();
			const read = services.read(
				{ name: step, assignment: current },
				async (reader) => {
					const done = Promise.withResolvers<undefined>();
					const aborted = () => done.reject(signal.reason);
					signal.addEventListener("abort", aborted, { once: true });
					if (signal.aborted) {
						aborted();
					}
					reading = {
						reader,
						signal,
						inFlight: 0,
						failedReads,
						end: (request, failure) => {
							reading = null;
							answerTo(request);
							if (failure === undefined) {
								done.resolve(undefined);
							} else {
								done.reject(failure);
							}
						},
					};
					reply({ kind: "step-ready", id });
					try {
						await done.promise;
					} finally {
						reading = null;
						signal.removeEventListener("abort", aborted);
					}
				},
				signal,
			);
			await read.catch((error: unknown) => {
				failRead(error, failedReads.has("refused"));
				throw error;
			});
			return null;
		});
	};

	const answerRead = async (step: OpenRead, id: number, request: ReadRequest) => {
		step.inFlight += 1;
		try {
			if (step.inFlight > MAX_IN_FLIGHT) {
				step.failure = new UnratedError("error", `more than ${MAX_IN_FLIGHT} reads at once`);
				throw step.failure;
			}
			const value = await step.reader.answer(request, step.signal);
			reply({ kind: "read-result", id, value });
		} catch (error) {
			// A program can continue without an optional file. An incomplete search cannot prove an absence.
			if (request.op === "grep" || request.op === "list") {
				step.failure ??= error;
			}
			const reason = reasonOfStep(error);
			step.failedReads.add(reason);
			reply({ kind: "read-failed", id, reason, message: cut(messageOf(error)) });
		} finally {
			step.inFlight -= 1;
		}
	};

	const endRead = ({ id, failure }: Extract<WorkflowMessage, { kind: "read-done" }>) => {
		if (reading === null) {
			refuse(id, new Error("no read step is open"));
			return;
		}
		const reason = failure && reasonOfRead(reading, failure.reason);
		const reported =
			failure &&
			(reason === "error" && !reading.failedReads.has(reason)
				? ownError(failure.message)
				: new UnratedError(reason ?? "error", failure.message));
		// A program can send read-done directly and bypass the callback guard.
		const unfinished = reading.inFlight > 0 ? ownError(UNFINISHED_READ) : undefined;
		reading.end(id, reading.failure ?? reported ?? unfinished);
	};

	const childStep = ({ id, step, file, input }: Extract<WorkflowMessage, { kind: "workflow" }>) => {
		if (caller !== undefined) {
			refuse(id, ownError("a child workflow cannot start another one"));
			return;
		}
		const assignment = current;
		runStep(id, async (signal) => ({
			answer: await services.workflow({ name: step, assignment, file }, input, {
				answers,
				assignment,
				signal,
			}),
		}));
	};

	const assigned = (message: Extract<WorkflowMessage, { kind: "review" | "decide" }>) => {
		const { id, step, key } = message;
		const assignment = assignmentOf(key);
		if (assignment === undefined) {
			refuse(id, ownError("this run has no such assignment"));
			return;
		}
		if (current !== null && current.key !== key) {
			refuse(id, ownError("inside ctx.each, a step is for the assignment of the round"));
			return;
		}
		answers.begin(key);
		if (message.kind === "decide") {
			runStep(
				id,
				async (signal) => {
					const candidate = await services.decide({ name: step, assignment }, message.value);
					signal.throwIfAborted();
					answers.decided(key, candidate);
					return candidate;
				},
				assignment,
			);
			return;
		}
		const parsed = parseReviewOptions(message.options);
		if ("error" in parsed) {
			refuse(id, ownError(parsed.error), assignment);
			return;
		}
		runStep(
			id,
			async (signal) => {
				const candidate = await services.review(
					{ name: step, assignment, prompt: message.prompt },
					parsed.options,
					signal,
				);
				signal.throwIfAborted();
				answers.reviewed(key, candidate);
				return candidate;
			},
			assignment,
		);
	};

	const beginRound = ({ id, key }: Extract<WorkflowMessage, { kind: "each" }>) => {
		const assignment = assignmentOf(key);
		if (assignment === undefined || inRound) {
			refuse(
				id,
				ownError(
					inRound ? "ctx.each cannot run inside ctx.each" : "this run has no such assignment",
				),
			);
			return;
		}
		current = assignment;
		inRound = true;
		answers.begin(key);
		reply({ kind: "step-done", id });
	};

	const endRound = async ({ id, failure }: Extract<WorkflowMessage, { kind: "each-done" }>) => {
		if (current === null || !inRound) {
			refuse(id, new Error("no round of ctx.each is open"));
			return;
		}
		if (failure !== undefined && PROGRAM_REASONS.has(failure.reason)) {
			fail(new UnratedError(failure.reason, failure.message));
		} else if (failure !== undefined || open !== null) {
			fail(ownError(failure?.message ?? "the round ended before its step did"));
		}
		await open?.settled;
		// A child cannot finish the practice of a round that its caller still works on.
		if (within === null) {
			answers.finish(current.key);
		}
		current = within;
		inRound = false;
		reply({ kind: "step-done", id });
	};

	const accept = (message: WorkflowMessage) => {
		if ("id" in message) {
			// Only rising ids pass: a program's process counts its requests.
			if (message.id <= lastRequestId) {
				end({ stopReason: "error", error: `the program reused the id of request ${message.id}` });
				return;
			}
			lastRequestId = message.id;
		}
		if ("step" in message || message.kind === "each") {
			const why = notNow("key" in message ? message.key : current?.key);
			if (why !== null) {
				refuse(message.id, why);
				return;
			}
		}
		switch (message.kind) {
			case "started": {
				started = true;
				return;
			}
			case "workflow": {
				childStep(message);
				return;
			}
			case "read-step": {
				readStep(message);
				return;
			}
			case "read": {
				if (reading === null) {
					const error = ownError("the work can be read only inside ctx.read");
					fail(error);
					reply({ kind: "read-failed", id: message.id, reason: "error", message: error.message });
					return;
				}
				track(answerRead(reading, message.id, message.request));
				return;
			}
			case "read-done": {
				endRead(message);
				return;
			}
			case "decide":
			case "review": {
				assigned(message);
				return;
			}
			case "each": {
				beginRound(message);
				return;
			}
			case "each-done": {
				track(endRound(message));
				return;
			}
			case "log": {
				services.log(`  [workflow] ${message.text}`);
				return;
			}
			case "result": {
				returned = message.value;
				end(
					open === null && !inRound
						? undefined
						: { stopReason: "invalid-program", error: "the program ended before its steps did" },
				);
				return;
			}
			case "failed": {
				const reason = reasonOfProgram(message.reason);
				end({
					// After a failed step, the program can only have passed that failure on.
					stopReason:
						!started || (reason === "error" && !hadFailure()) ? "invalid-program" : reason,
					error: message.message,
				});
			}
		}
	};

	child.onMessage((raw) => {
		if (ended === undefined && late()) {
			end(stoppedByHost("deadline"));
		}
		if (ended !== undefined) {
			return;
		}
		const read = messageValue(raw);
		if ("error" in read) {
			end({ stopReason: "error", error: read.error });
			return;
		}
		const parsed = workflowMessageSchema.safeParse(read.value);
		if (!parsed.success) {
			end({
				stopReason: "error",
				error: "the program's process sent a message the host does not accept",
			});
			return;
		}
		accept(parsed.data);
	});
	child.onError((failure) => end({ stopReason: "error", error: messageOf(failure) }));
	child.onClose((signal) => {
		processClosed.resolve({ signal });
		end({
			stopReason: "error",
			error:
				signal === null
					? "the program's process ended without a result"
					: `the program's process was killed by ${signal}`,
		});
	});
	const aborted = () => end(stoppedByHost(stopReasonOf(services.signal)));
	services.signal.addEventListener("abort", aborted, { once: true });
	const deadline = setTimeout(
		() => end(stoppedByHost("deadline")),
		Math.max(0, job.deadline - Date.now()),
	);
	try {
		child.send({
			kind: "workflow",
			job: {
				code: job.code,
				child: job.child,
				scope: job.scope,
				origin: job.origin,
				event: job.event,
				kind: job.kind,
				item: job.item,
				files: job.files,
				assignments: assignments.map(({ key, practice }) => ({ key, practice })),
				deadline: job.deadline,
			},
		});
		if ((await processDone.promise) === null) {
			ended = { failure: ended?.failure ?? { stopReason: "error", error: CLOSE_FAILURE } };
		}
	} finally {
		clearTimeout(deadline);
		services.signal.removeEventListener("abort", aborted);
	}
	const timer = new AbortController();
	try {
		const drained = await Promise.race([
			Promise.allSettled(outstanding),
			sleep(RETURN_MS, null, { signal: timer.signal }),
		]);
		if (drained === null) {
			// A finished practice still counts. The practice of the step that did not stop has no result.
			ended = {
				failure: {
					stopReason: ended?.failure?.stopReason ?? "error",
					error: "the program's steps did not stop after cancellation",
					stops: true,
				},
			};
		}
	} finally {
		timer.abort();
	}
	// A child that goes on after a failed step has still failed for the practice of its caller.
	const failure = ended?.failure ?? (within === null ? undefined : answers.failure(within.key));
	return { ...answers.outcome(failure), value: returned };
}
