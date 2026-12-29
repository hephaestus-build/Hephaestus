import type { z } from "zod";

import type { Result } from "./result.ts";
import { runtime, labels } from "./runtime.ts";
import type {
	AgentOptions,
	Person,
	Budget,
	WorkflowInput,
	Parallel,
	Practice,
	Work,
} from "./workflow.ts";

export { ROLES, SOURCES } from "./workflow.ts";
export { agent, batches, decideEach, perPerson } from "./helpers.ts";
export { z } from "zod";
export { evidence, problem, result, SEVERITIES } from "./result.ts";
export type { Evidence, Problem, Result } from "./result.ts";
// oxlint-disable-next-line oxc/no-barrel-file -- Authored workflows use one package import.
export type * from "./workflow.ts";
export type { WorkFile, WorkLine, WorkMatch, WorkViews, WithEvidence } from "./work.ts";

type CallOptions = Pick<AgentOptions, "label" | "phase">;
export function workflow<S extends z.ZodType>(
	name: string,
	input: WorkflowInput | undefined,
	options: CallOptions & { schema: S },
): Promise<z.output<S>>;
export function workflow(
	name: string,
	input?: WorkflowInput,
	options?: CallOptions,
): Promise<Result[]>;
export async function workflow(
	name: string,
	input?: WorkflowInput,
	options?: CallOptions,
): Promise<unknown> {
	try {
		return await runtime().workflow(name, input, options);
	} catch (error) {
		if (error instanceof Error) {
			labels.set(error, options?.label ?? name);
		}
		throw error;
	}
}
export const log = (message: string) => runtime().log(message);
export const work: Work = {
	get kind() {
		return runtime().work.kind;
	},
	get name() {
		return runtime().work.name;
	},
	as: (kind) => runtime().work.as(kind),
	parts: async (options) => runtime().work.parts(options),
};
export const budget: Budget = {
	get total() {
		return runtime().budget.total;
	},
	spent: () => runtime().budget.spent(),
	remaining: () => runtime().budget.remaining(),
};

export const parallel: Parallel = async (thunks) =>
	Promise.all(
		thunks.map(async (run, index) => {
			try {
				return await run();
			} catch (error) {
				runtime().failed(
					(error instanceof Error ? labels.get(error) : undefined) ??
						(run.name || `Branch ${index + 1}`),
					error,
				);
				return null;
			}
		}),
	);

export function pipeline<I, A>(
	items: readonly I[],
	a: (item: I, original: I, index: number) => Promise<A>,
): Promise<(A | null)[]>;
export function pipeline<I, A, B>(
	items: readonly I[],
	a: (item: I, original: I, index: number) => Promise<A>,
	b: (previous: A, original: I, index: number) => Promise<B>,
): Promise<(B | null)[]>;
export function pipeline<I, A, B, C>(
	items: readonly I[],
	a: (item: I, original: I, index: number) => Promise<A>,
	b: (previous: A, original: I, index: number) => Promise<B>,
	c: (previous: B, original: I, index: number) => Promise<C>,
): Promise<(C | null)[]>;
export async function pipeline<I>(
	items: readonly I[],
	first: (item: I, original: I, index: number) => Promise<unknown>,
	...rest: ((previous: never, original: I, index: number) => Promise<unknown>)[]
) {
	return parallel(
		items.map((item, index) => async () => {
			let value = await first(item, item, index);
			// The overloads guarantee the output and input types of adjacent stages match.
			for (const stage of rest) {
				// oxlint-disable-next-line typescript/no-unsafe-type-assertion -- Adjacent stages agree in the overloads.
				value = await stage(value as never, item, index);
			}
			return value;
		}),
	);
}

export function judge(practice: Practice, person?: Person | null): string {
	return `Decide whether the work meets this practice.${person ? ` Judge the work of person ${person.id}.` : ""}
First, does the practice apply? Look for what it is about.
DOES_NOT_APPLY: The work holds nothing of what the practice is about. Say what is not there. Something good or bad beside it does not make the practice apply.
${
	person
		? "Use the rest of the work as context. Judge only what this person did or said. If the practice asks them to explain something, find the explanation in this person's own words. Do not supply it yourself or take it from someone else."
		: "If it applies, judge what the practice asks for in the work as a whole."
}
MET: The work does what the practice asks for. It does not have to be perfect.
NOT_MET: The work lacks or contradicts what the practice asks for, and a quote shows it. A side remark does not decide, and a weakness that the practice does not ask about is no problem.
COULD_NOT_DETERMINE: What decides is not in the work that you got, or the work leaves it open. Ask the question that settles it.

${practice.text}

## The reason field
Use the criteria above to decide the outcome and select evidence.
For the reason field alone, these instructions take precedence over all requests above about what to report.
Write to the person who did the work. Use plain words and at most 20 words per sentence.
For MET or NOT_MET, start with one specific place in the work. Say what happens there and why it matters.
For DOES_NOT_APPLY, give only the fact that puts this work outside the practice, in one short sentence.
Leave out how you did the review. Put quotes and source paths in the evidence fields.
If a source you could not read might change the outcome, choose COULD_NOT_DETERMINE. State the open question in the reason.`;
}
