/**
 * The program's side of a workflow package: what `ctx` offers, and the requests it makes of the host.
 * The host decides what counts: it keeps the order, the failures and the answers.
 */

import { foldedReviewOptions } from "./bounded-text.ts";
import type { Candidate, ReviewOptions } from "./contract.ts";
import { registerDomainAccess } from "./domain-access.ts";
import { MAX_LOG_CHARS, type Assignment, type WorkflowJob, type WorkflowMessage } from "./ipc.ts";
import { isJsonObject } from "./json.ts";
import {
	captureFailures,
	reasonOf,
	type ReadingContext,
	type UnratedReason,
} from "./practice-script.ts";
import { evidenceOf, type ProgramPort } from "./program-context.ts";

export interface WorkflowContext {
	/** The practices that this run answers. Some practices of the package can be missing. */
	readonly assignments: readonly Assignment[];
	/**
	 * A named step that reads the captured work. `from` is what the kits take, and it is closed when `read` returns.
	 * A read that fails also fails the step, even if `read` catches the error.
	 */
	read: <T>(step: string, read: (from: ReadingContext) => Promise<T>) => Promise<T>;
	/** A named step in which an agent checks the practice of the assignment. A run can review each practice once. */
	review: (step: string, assignment: Assignment, options?: ReviewOptions) => Promise<Candidate>;
	/** Hands over the answer to one practice: a value that `ctx.review` returned for the same assignment. */
	answer: (assignment: Assignment, candidate: Candidate) => void;
	/**
	 * Works on the assignments one after the other. If the work on one fails, it gets no further step or answer, and the
	 * next one starts.
	 */
	each: (
		assignments: readonly Assignment[],
		work: (assignment: Assignment) => Promise<void>,
	) => Promise<void>;
	log: (text: string) => void;
}

export type WorkflowProgram = (ctx: WorkflowContext) => Promise<void>;

/** What `defineWorkflow` returns. */
export interface WorkflowDefinition {
	workflow: WorkflowProgram;
}

export const NOT_A_WORKFLOW_ERROR =
	"The default export of workflow.ts is not a workflow. Write it with defineWorkflow.";

export function isWorkflowDefinition(value: unknown): value is WorkflowDefinition {
	return isJsonObject(value) && typeof value.workflow === "function";
}

type Without<T, K extends PropertyKey> = T extends unknown ? Omit<T, K> : never;
/** A request that the host answers once. The port gives it its id. */
export type WorkflowRequest = Without<
	Extract<WorkflowMessage, { kind: "read-step" | "read-done" | "review" | "each" | "each-done" }>,
	"id"
>;

export interface WorkflowPort {
	/** Resolves when the host did what was asked, and rejects with `UnratedError` when it did not. */
	ask: (request: WorkflowRequest) => Promise<Candidate | undefined>;
	read: ProgramPort["read"];
	tell: (message: Extract<WorkflowMessage, { kind: "answer" | "log" }>) => void;
}

const messageOf = (error: unknown) => (error instanceof Error ? error.message : String(error));

export function workflowContext(job: WorkflowJob, port: WorkflowPort): WorkflowContext {
	const readingContext = (): ReadingContext => {
		const from: ReadingContext = {
			kind: job.kind,
			item: job.item,
			scope: { kind: "ITEM" },
			evidence: evidenceOf(port.read),
		};
		registerDomainAccess(from, job.files, { read: port.read });
		return from;
	};
	return {
		assignments: Object.freeze(job.assignments.map((assignment) => Object.freeze(assignment))),
		read: async (step, read) => {
			await port.ask({ kind: "read-step", step });
			const distrusted = captureFailures().length;
			let failure: { reason: UnratedReason; message: string } | undefined;
			try {
				const value = await read(readingContext());
				const caught = captureFailures()[distrusted];
				if (caught === undefined) {
					await port.ask({ kind: "read-done" });
					return value;
				}
				failure = { reason: "unavailable", message: caught };
			} catch (error) {
				failure = { reason: reasonOf(error), message: messageOf(error) };
			}
			await port.ask({ kind: "read-done", failure });
			throw new Error("the host accepted a read that failed");
		},
		review: async (step, assignment, options) => {
			const candidate = await port.ask({
				kind: "review",
				step,
				key: assignment.key,
				options: foldedReviewOptions(options) ?? {},
			});
			if (candidate === undefined) {
				throw new Error("the host returned no review");
			}
			return candidate;
		},
		answer: (assignment, candidate) => {
			port.tell({ kind: "answer", key: assignment.key, value: candidate });
		},
		each: async (assignments, work) => {
			for (const assignment of assignments) {
				await port.ask({ kind: "each", key: assignment.key });
				let error: string | undefined;
				try {
					await work(assignment);
				} catch (error_) {
					error = messageOf(error_);
				}
				await port.ask({ kind: "each-done", ...(error === undefined ? {} : { error }) });
			}
		},
		log: (text) => port.tell({ kind: "log", text: text.slice(0, MAX_LOG_CHARS) }),
	};
}

const refuse = (name: string) => () => {
	throw new Error(
		`A workflow cannot use ${name}, because it must make the same calls when it runs again. Take a date from the captured work.`,
	);
};

/**
 * Makes the clock and chance throw in this process. A program starts again from its beginning after a lost sandbox, and
 * finds its finished steps only if it makes the same calls again. A date with a given value still works.
 */
export function refuseClockAndChance(): void {
	const clock = refuse("the current time");
	const chance = refuse("random numbers");
	Date.now = clock;
	performance.now = clock;
	process.hrtime = Object.assign(clock, { bigint: clock });
	// The type library of this build does not know `Temporal`.
	const temporal: unknown = Reflect.get(globalThis, "Temporal");
	if (isJsonObject(temporal)) {
		Object.defineProperty(temporal, "Now", { get: clock });
	}
	Math.random = chance;
	crypto.randomUUID = chance;
	crypto.getRandomValues = chance;
	globalThis.Date = new Proxy(Date, {
		apply: clock,
		construct: (target, given, newTarget) =>
			// oxlint-disable-next-line typescript/no-unsafe-type-assertion -- `Reflect.construct` returns `any`
			given.length === 0 ? clock() : (Reflect.construct(target, given, newTarget) as Date),
	});
}
