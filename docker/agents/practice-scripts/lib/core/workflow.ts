/**
 * The program's side of a workflow package: what `ctx` offers, and the requests it makes of the host.
 * The host decides what counts: it keeps the order, the failures and the results.
 */

import { foldedReviewOptions } from "./bounded-text.ts";
import type { Candidate, ReviewOptions, SessionCandidate } from "./contract.ts";
import {
	MAX_LOG_CHARS,
	type Assignment,
	type ChildAnswer,
	type WorkflowJob,
	type WorkflowMessage,
} from "./ipc.ts";
import { isJsonObject } from "./json.ts";
import {
	captureFailureDetails,
	reasonOf,
	type ReadingContext,
	type UnratedReason,
} from "./practice-script.ts";
import { readingContext, type ProgramPort } from "./program-context.ts";

type Work = Pick<WorkflowJob, "scope" | "origin" | "event">;
export interface WorkflowContext extends Work {
	/** The practices that this run answers. Some practices of the package can be missing. */
	readonly assignments: readonly Assignment[];
	/**
	 * A named step that reads the captured work. `from` is what the kits take, and it is closed when `read` returns.
	 * A caught file error stays in the record. A failed or incomplete search fails the step.
	 */
	read: <T>(step: string, read: (from: ReadingContext & Work) => Promise<T>) => Promise<T>;
	/** A named step in which an agent checks the practice of the assignment. Its candidate is the result of the practice. */
	review: (
		step: string,
		assignment: Assignment,
		options?: ReviewOptions & { prompt?: string },
	) => Promise<Candidate>;
	/** The host measures coverage and checks the result, including an edited review. It then takes the place of the review. */
	decide: (
		step: string,
		assignment: Assignment,
		value: SessionCandidate | Candidate,
	) => Promise<Candidate>;
	/** What `workflow.ts` gave this child workflow. */
	readonly input?: unknown;
	/**
	 * Runs another file of the package in a process of its own, and returns what its program returned. `workflow.json`
	 * names the file of the step. `input` and the returned value are JSON. A result of a practice comes only from the
	 * steps of the child. Only `workflow.ts` can start one.
	 */
	workflow: <T = unknown>(step: string, file: string, input?: unknown) => Promise<T>;
	/**
	 * Works on the assignments one after the other. If the work on one fails, it gets no further step and no result, and
	 * the next one starts.
	 */
	each: (
		assignments: readonly Assignment[],
		work: (assignment: Assignment) => Promise<void>,
	) => Promise<void>;
	log: (text: string) => void;
}

export type WorkflowProgram = (ctx: WorkflowContext) => Promise<unknown>;

/** What `defineWorkflow` returns. */
export interface WorkflowDefinition {
	workflow: WorkflowProgram;
}

export const UNFINISHED_READ = "the read step ended before its reads did";

export const NOT_A_WORKFLOW_ERROR =
	"The default export of the file is not a workflow. Write it with defineWorkflow.";

export function isWorkflowDefinition(value: unknown): value is WorkflowDefinition {
	return isJsonObject(value) && typeof value.workflow === "function";
}

type Without<T, K extends PropertyKey> = T extends unknown ? Omit<T, K> : never;
/** A request that the host answers once. The port gives it its id. */
export type WorkflowRequest = Without<
	Extract<
		WorkflowMessage,
		{
			kind: "workflow" | "read-step" | "read-done" | "review" | "each" | "each-done" | "decide";
		}
	>,
	"id"
>;

export interface WorkflowPort {
	/** Resolves when the host did what was asked, and rejects with `UnratedError` when it did not. */
	ask: (request: WorkflowRequest) => Promise<Candidate | ChildAnswer | undefined>;
	read: ProgramPort["read"];
	tell: (message: Extract<WorkflowMessage, { kind: "log" }>) => void;
}

const failureOf = (error: unknown): { reason: UnratedReason; message: string } => ({
	reason: reasonOf(error),
	message: error instanceof Error ? error.message : String(error),
});

export function workflowContext(job: WorkflowJob, port: WorkflowPort): WorkflowContext {
	const inputs = { scope: job.scope, origin: job.origin, event: job.event };
	const work = { kind: job.kind, item: job.item, ...inputs };
	const ctx: WorkflowContext = {
		...inputs,
		input: job.child?.input,
		assignments: Object.freeze(job.assignments.map((assignment) => Object.freeze(assignment))),
		read: async (step, read) => {
			await port.ask({ kind: "read-step", step });
			const distrusted = captureFailureDetails().length;
			const pending = new Set<Promise<unknown>>();
			const request: ProgramPort["read"] = async (input) => {
				const reply = port.read(input);
				pending.add(reply);
				try {
					return await reply;
				} finally {
					pending.delete(reply);
				}
			};
			let result: { value: Awaited<ReturnType<typeof read>> } | { error: unknown };
			try {
				result = { value: await read(readingContext(work, job.files, { read: request })) };
			} catch (error) {
				result = { error };
			}
			// Promise.all can reject while other reads still run. A capture failure
			// takes precedence even if the callback caught it or threw another error.
			const unfinished = pending.size > 0;
			while (pending.size > 0) {
				await Promise.allSettled(pending);
			}
			const caught = captureFailureDetails()[distrusted];
			let failure: ReturnType<typeof failureOf>;
			if (caught !== undefined) {
				failure = caught;
			} else if ("error" in result) {
				failure = failureOf(result.error);
			} else if (unfinished) {
				failure = { reason: "error", message: UNFINISHED_READ };
			} else {
				await port.ask({ kind: "read-done" });
				return result.value;
			}
			await port.ask({ kind: "read-done", failure });
			throw new Error("the host accepted a read that failed");
		},
		review: async (step, assignment, options) => {
			const { prompt, ...rest } = options ?? {};
			const candidate = await port.ask({
				prompt,
				kind: "review",
				step,
				key: assignment.key,
				options: foldedReviewOptions(rest) ?? {},
			});
			if (candidate === undefined || "answer" in candidate) {
				throw new Error("the host returned no review");
			}
			return candidate;
		},
		decide: async (step, assignment, value) => {
			const answer = await port.ask({ kind: "decide", step, key: assignment.key, value });
			if (answer === undefined || "answer" in answer) {
				throw new Error("the host returned no decision");
			}
			return answer;
		},
		workflow: async <T>(step: string, file: string, input?: unknown) => {
			const reply = await port.ask({ kind: "workflow", step, file, input });
			if (reply === undefined || !("answer" in reply)) {
				throw new Error("the host returned no answer");
			}
			// oxlint-disable-next-line typescript/no-unsafe-type-assertion -- the author names what the other file returns
			return reply.answer as T;
		},
		each: async (assignments, workOn) => {
			for (const assignment of assignments) {
				await port.ask({ kind: "each", key: assignment.key });
				let failure: ReturnType<typeof failureOf> | undefined;
				try {
					await workOn(assignment);
				} catch (error) {
					failure = failureOf(error);
				}
				await port.ask({ kind: "each-done", failure });
			}
		},
		log: (text) => port.tell({ kind: "log", text: text.slice(0, MAX_LOG_CHARS) }),
	};
	return ctx;
}
