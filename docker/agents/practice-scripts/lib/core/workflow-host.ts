/**
 * The host's side of one run of a workflow package. The program asks for one step at a time. The host runs
 * the step, keeps what failed, and holds each answer until the program ends.
 */
import { setTimeout as sleep } from "node:timers/promises";

import {
	parseReviewOptions,
	type Candidate,
	type ReviewOptions,
	type StopReason,
} from "./contract.ts";
import type { EvidenceReader } from "./evidence-reader.ts";
import {
	messageValue,
	workflowMessageSchema,
	type Assignment,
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
	stopScript,
	type ProcessClose,
	type ProgramServices,
} from "./script-run.ts";
import { WorkflowAnswers, type WorkflowFailure, type WorkflowOutcome } from "./workflow-answers.ts";

export interface WorkflowStep {
	name: string;
	/** The practice that the step works for; null for a step outside `ctx.each`. */
	assignment: Assignment | null;
}

export interface WorkflowServices extends Pick<ProgramServices, "start" | "signal" | "log"> {
	/** Runs one read step. `work` ends when the program has read what it wants through the given reader. */
	read: (
		step: WorkflowStep,
		work: (reader: Pick<EvidenceReader, "answer">) => Promise<void>,
		signal: AbortSignal,
	) => Promise<void>;
	/** Runs one review of the practice, and returns its candidate as the program and the host both use it. */
	review: (
		step: WorkflowStep & { assignment: Assignment },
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
	stopReason,
	error: `the host stopped this program: ${stopReason}`,
});

interface OpenRead {
	reader: Pick<EvidenceReader, "answer">;
	signal: AbortSignal;
	inFlight: number;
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

/**
 * A program cannot give a reason of its own or pass one on: that would end practices that the host never tried. Only
 * `too-large` counts, because the kits give it for a file that the host read in part.
 */
const reasonOfProgram = (reason: UnratedReason | undefined): UnratedReason =>
	reason === "too-large" ? reason : "error";

/** Runs the program of one package until it ends, fails or reaches its deadline. */
export async function runWorkflow(
	job: WorkflowJob,
	services: WorkflowServices,
): Promise<WorkflowOutcome> {
	const answers = new WorkflowAnswers(job.assignments);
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
	/** The practices that the program asked a review for. */
	const reviewed = new Set<string>();
	let ended: { failure?: WorkflowFailure } | undefined;
	let started = false;
	let lastRequestId = -1;
	let current: Assignment | null = null;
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
			processDone.resolve(await stopScript(child, processClosed.promise));
		})();
	};
	const reply = (message: HostMessage) => {
		if (ended === undefined && child.connected) {
			child.send(message);
		}
	};
	/**
	 * A failure ends the practice that its step names, or else the practice of the round. Outside `ctx.each` it also ends
	 * the run. The other practices then get no reason of a practice that is not theirs, so they stay open.
	 */
	const fail = (error: unknown, named: Assignment | null = current) => {
		if (ended !== undefined) {
			return;
		}
		if (error instanceof WorkflowStopError) {
			end({ stopReason: error.reason, error: error.message });
			return;
		}
		const failure = { stopReason: reasonOfStep(error), error: cut(messageOf(error)) };
		if (named === null) {
			end(failure);
			return;
		}
		answers.fail(named.key, failure);
		if (current === null) {
			end({ ...failure, stopReason: "error" });
			return;
		}
		open?.call.abort(new UnratedError("cancelled", "the work on this practice failed"));
	};
	const refuse = (id: number, error: unknown, named?: Assignment) => {
		fail(error, named);
		const reason = reasonOfStep(error);
		reply({ kind: "step-failed", id, reason, message: cut(messageOf(error)) });
	};

	/** Why no step can start now. It is a failure of the program, so that no program goes on as if it had the step. */
	const notNow = (key: string | undefined): string | null => {
		if (open !== null) {
			return "a step still runs: wait for each step before the next one";
		}
		if (key !== undefined && answers.failed(key)) {
			return "the work on this practice failed before";
		}
		return null;
	};

	const runStep = (
		id: number,
		work: (signal: AbortSignal, answerTo: (id: number) => void) => Promise<Candidate | null>,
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
			await services.read(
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
			return null;
		});
	};

	const answerRead = async (step: OpenRead, id: number, request: ReadRequest) => {
		step.inFlight += 1;
		try {
			if (step.inFlight > MAX_IN_FLIGHT) {
				throw new UnratedError("error", `more than ${MAX_IN_FLIGHT} reads at once`);
			}
			const value = await step.reader.answer(request, step.signal);
			reply({ kind: "read-result", id, value });
		} catch (error) {
			step.failure ??= error;
			const reason = reasonOfStep(error);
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
		const unfinished =
			reading.inFlight > 0 ? new Error("the read step ended before its reads did") : undefined;
		const reported =
			failure === undefined
				? undefined
				: new UnratedError(reasonOfProgram(failure.reason), failure.message);
		reading.end(id, reading.failure ?? reported ?? unfinished);
	};

	const review = ({ id, step, key, options }: Extract<WorkflowMessage, { kind: "review" }>) => {
		const assignment = answers.assignment(key);
		if (assignment === undefined) {
			refuse(id, new Error("this run has no such assignment"));
			return;
		}
		if (current !== null && current.key !== key) {
			refuse(id, new Error("inside ctx.each, a review is for the assignment of the round"));
			return;
		}
		const parsed = parseReviewOptions(options);
		if ("error" in parsed) {
			refuse(id, new Error(parsed.error), assignment);
			return;
		}
		if (reviewed.has(key)) {
			refuse(id, new UnratedError("refused", "a run reviews each practice only once"), assignment);
			return;
		}
		reviewed.add(key);
		runStep(
			id,
			async (signal) => {
				const candidate = await services.review({ name: step, assignment }, parsed.options, signal);
				signal.throwIfAborted();
				answers.reviewed(key, candidate);
				return candidate;
			},
			assignment,
		);
	};

	const beginRound = ({ id, key }: Extract<WorkflowMessage, { kind: "each" }>) => {
		const assignment = answers.assignment(key);
		if (assignment === undefined || current !== null) {
			refuse(
				id,
				new Error(
					current === null
						? "this run has no such assignment"
						: "ctx.each cannot run inside ctx.each",
				),
			);
			return;
		}
		current = assignment;
		reply({ kind: "step-done", id });
	};

	const endRound = async ({ id, error }: Extract<WorkflowMessage, { kind: "each-done" }>) => {
		if (current === null) {
			refuse(id, new Error("no round of ctx.each is open"));
			return;
		}
		if (error !== undefined || open !== null) {
			fail(new Error(error ?? "the round ended before its step did"));
		}
		await open?.settled;
		current = null;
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
		if (message.kind === "read-step" || message.kind === "review" || message.kind === "each") {
			const why = notNow(message.kind === "read-step" ? current?.key : message.key);
			if (why !== null) {
				refuse(message.id, new Error(why));
				return;
			}
		}
		switch (message.kind) {
			case "started": {
				started = true;
				return;
			}
			case "read-step": {
				readStep(message);
				return;
			}
			case "read": {
				if (reading === null) {
					const error = new Error("the work can be read only inside ctx.read");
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
			case "review": {
				review(message);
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
			case "answer": {
				// After a failure the round has nothing more to say, also not about another practice.
				if (current === null || !answers.failed(current.key)) {
					answers.give(message.key, message.value);
				}
				return;
			}
			case "log": {
				services.log(`  [workflow] ${message.text}`);
				return;
			}
			case "result": {
				end(
					open === null && current === null
						? undefined
						: { stopReason: "error", error: "the program ended before its steps did" },
				);
				return;
			}
			case "failed": {
				end({
					stopReason: started ? reasonOfProgram(message.reason) : "invalid-program",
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
				kind: job.kind,
				item: job.item,
				files: job.files,
				assignments: job.assignments.map(({ key, practice }) => ({ key, practice })),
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
			// What was handed over still counts. The practice of the step that did not stop has no answer.
			ended = {
				failure: {
					stopReason: ended?.failure?.stopReason ?? "error",
					error: "the program's steps did not stop after cancellation",
				},
			};
		}
	} finally {
		timer.abort();
	}
	return answers.outcome(ended?.failure);
}
