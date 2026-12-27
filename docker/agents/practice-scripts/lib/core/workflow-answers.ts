/**
 * What one run of a workflow package answered. An answer counts only if it is what `ctx.review` returned for the
 * same practice: the program cannot write or change a result.
 */
import type { Candidate, StopReason } from "./contract.ts";
import type { Assignment } from "./ipc.ts";
import { canonicalJson } from "./json.ts";

export interface WorkflowFailure {
	stopReason: StopReason;
	error: string;
}

/** Why an answer does not count. `ReviewStopReason` of the server has the same names. */
export type AnswerRefusal = "ANSWER_CONFLICT" | "ANSWER_MISSING" | "ANSWER_INVALID";

export type AssignmentOutcome =
	| { status: "answered"; candidate: Candidate }
	/** The program ran, and its answer to this practice does not count. */
	| { status: "refused"; reason: AnswerRefusal }
	| { status: "failed"; failure: WorkflowFailure };

export interface WorkflowOutcome {
	/** One outcome for each assignment, by its key. */
	outcomes: ReadonlyMap<string, AssignmentOutcome>;
	/** Answers to a key that this run does not have. */
	unknownAnswers: number;
	/** Why the program did not reach its end. The answers that it gave before still count, except after a cancel. */
	failure?: WorkflowFailure;
}

/** What the program was given and what it answered, for each practice. Values are compared by their canonical text. */
export class WorkflowAnswers {
	readonly #assignments: ReadonlyMap<string, Assignment>;
	readonly #reviewed = new Map<string, Map<string, Candidate>>();
	readonly #given = new Map<string, Set<string>>();
	readonly #failures = new Map<string, WorkflowFailure>();
	#unknown = 0;

	constructor(assignments: readonly Assignment[]) {
		this.#assignments = new Map(assignments.map((assignment) => [assignment.key, assignment]));
	}

	assignment(key: string): Assignment | undefined {
		return this.#assignments.get(key);
	}

	reviewed(key: string, candidate: Candidate): void {
		const texts = this.#reviewed.get(key) ?? new Map<string, Candidate>();
		this.#reviewed.set(key, texts.set(canonicalJson(candidate), candidate));
	}

	give(key: string, value: unknown): void {
		if (!this.#assignments.has(key)) {
			this.#unknown += 1;
			return;
		}
		const texts = this.#given.get(key) ?? new Set();
		// Two different answers are already a conflict, so the host does not keep a third one.
		if (!this.#failures.has(key) && texts.size < 2) {
			this.#given.set(key, texts.add(canonicalJson(value)));
		}
	}

	/** Only the first failure counts: the ones after it are its consequences. */
	fail(key: string, failure: WorkflowFailure): void {
		if (!this.#failures.has(key)) {
			this.#failures.set(key, failure);
		}
	}

	failed(key: string): boolean {
		return this.#failures.has(key);
	}

	outcome(failure?: WorkflowFailure): WorkflowOutcome {
		return {
			outcomes: new Map(
				[...this.#assignments.keys()].map((key) => [key, this.#outcomeOf(key, failure)]),
			),
			unknownAnswers: this.#unknown,
			...(failure === undefined ? {} : { failure }),
		};
	}

	#outcomeOf(key: string, ended?: WorkflowFailure): AssignmentOutcome {
		if (ended?.stopReason === "cancelled") {
			return { status: "failed", failure: ended };
		}
		const [text, ...others] = this.#given.get(key) ?? [];
		if (others.length > 0) {
			return { status: "refused", reason: "ANSWER_CONFLICT" };
		}
		if (text !== undefined) {
			const candidate = this.#reviewed.get(key)?.get(text);
			return candidate === undefined
				? { status: "refused", reason: "ANSWER_INVALID" }
				: { status: "answered", candidate };
		}
		const failure = this.#failures.get(key) ?? ended;
		return failure === undefined
			? { status: "refused", reason: "ANSWER_MISSING" }
			: { status: "failed", failure };
	}
}
