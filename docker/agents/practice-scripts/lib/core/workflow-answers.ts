/**
 * The results of one run of a workflow package. The result of a practice is what its last code decision returned, or else
 * its last review: the program cannot supply its own coverage. It counts only when the program finished the practice.
 */
import type { Candidate, StopReason } from "./contract.ts";
import type { Assignment } from "./ipc.ts";

export interface WorkflowFailure {
	stopReason: StopReason;
	error: string;
	/** It ends the whole run, also when it comes from a child workflow. */
	stops?: true;
}

export type AssignmentOutcome =
	| { status: "answered"; candidate: Candidate }
	| { status: "failed"; failure: WorkflowFailure };

export interface WorkflowOutcome {
	/** One outcome for each assignment, by its key. */
	outcomes: ReadonlyMap<string, AssignmentOutcome>;
	/** Why the program did not reach its end. The practices that it finished before still count, except after a cancel. */
	failure?: WorkflowFailure;
	/** What the program of a child workflow returned. */
	value?: unknown;
}

const NO_RESULT: WorkflowFailure = {
	stopReason: "invalid-program",
	error: "the program ended without a result for this practice",
};

export class WorkflowAnswers {
	readonly #assignments: readonly Assignment[];
	readonly #reviews = new Map<string, Candidate>();
	readonly #decisions = new Map<string, Candidate>();
	/** The practices whose last round of `ctx.each` ended normally. */
	readonly #finished = new Set<string>();
	readonly #failures = new Map<string, WorkflowFailure>();

	constructor(assignments: readonly Assignment[]) {
		this.#assignments = assignments;
	}

	reviewed(key: string, candidate: Candidate): void {
		this.#reviews.set(key, candidate);
	}

	decided(key: string, candidate: Candidate): void {
		this.#decisions.set(key, candidate);
	}

	/** The program works on the practice, also again after a round of it had ended. */
	begin(key: string): void {
		this.#finished.delete(key);
	}

	finish(key: string): void {
		this.#finished.add(key);
	}

	/** Only the first failure counts: the ones after it are its consequences. */
	fail(key: string, failure: WorkflowFailure): void {
		if (!this.#failures.has(key)) {
			this.#failures.set(key, failure);
		}
	}

	failure(key: string): WorkflowFailure | undefined {
		return this.#failures.get(key);
	}

	hasFailure(reason?: StopReason): boolean {
		return [...this.#failures.values()].some(
			({ stopReason }) => reason === undefined || stopReason === reason,
		);
	}

	outcome(failure?: WorkflowFailure): WorkflowOutcome {
		return {
			outcomes: new Map(this.#assignments.map(({ key }) => [key, this.#outcomeOf(key, failure)])),
			...(failure === undefined ? {} : { failure }),
		};
	}

	#outcomeOf(key: string, ended?: WorkflowFailure): AssignmentOutcome {
		if (ended?.stopReason === "cancelled") {
			return { status: "failed", failure: ended };
		}
		const failure = this.#failures.get(key) ?? (this.#finished.has(key) ? undefined : ended);
		const candidate = this.#decisions.get(key) ?? this.#reviews.get(key);
		return failure === undefined && candidate !== undefined
			? { status: "answered", candidate }
			: { status: "failed", failure: failure ?? NO_RESULT };
	}
}
