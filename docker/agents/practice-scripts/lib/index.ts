import { z } from "zod";

import { runtime } from "./runtime.ts";
import type {
	AgentOptions,
	Budget,
	CallWorkflow,
	Check,
	Parallel,
	Practice,
	Work,
} from "./workflow.ts";

export { z } from "zod";
export { evidence, problem, result, SEVERITIES } from "./result.ts";
export type { Evidence, Problem, Result } from "./result.ts";
// oxlint-disable-next-line oxc/no-barrel-file -- Authored workflows use one package import.
export type * from "./workflow.ts";
export type { WorkFile, WorkLine, WorkMatch, WorkViews, WithEvidence } from "./work.ts";

export function agent(prompt: string, options?: AgentOptions): Promise<string>;
export function agent<S extends z.ZodType>(
	prompt: string,
	options: AgentOptions & { schema: S; check?: Check<z.output<S>> },
): Promise<z.output<S>>;
export async function agent(
	prompt: string,
	options?: AgentOptions & { schema?: z.ZodType; check?: Check<never> },
) {
	return runtime().agent(prompt, options);
}
export const workflow: CallWorkflow = async (name, args) => runtime().workflow(name, args);
export const phase = (title: string) => runtime().phase(title);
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

export const parallel: Parallel = async (thunks) => {
	const outcomes = await Promise.allSettled(thunks.map(async (run) => run()));
	return outcomes.map((outcome) => {
		if (outcome.status === "rejected") {
			throw outcome.reason;
		}
		return outcome.value;
	});
};

export function pipeline<I, A>(
	items: readonly I[],
	a: (item: I, original: I, index: number) => Promise<A>,
): Promise<A[]>;
export function pipeline<I, A, B>(
	items: readonly I[],
	a: (item: I, original: I, index: number) => Promise<A>,
	b: (previous: A, original: I, index: number) => Promise<B>,
): Promise<B[]>;
export function pipeline<I, A, B, C>(
	items: readonly I[],
	a: (item: I, original: I, index: number) => Promise<A>,
	b: (previous: A, original: I, index: number) => Promise<B>,
	c: (previous: B, original: I, index: number) => Promise<C>,
): Promise<C[]>;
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

export function judge(practice: Practice): string {
	const person =
		practice.about === null
			? ""
			: `\nPerson of the review (${JSON.stringify(practice.about.role)}): ${JSON.stringify(practice.about.name)}`;
	const limits =
		practice.limits.length === 0
			? ""
			: `\nLimits:\n${practice.limits.map((limit) => `- ${limit}`).join("\n")}`;
	return `Judge this practice: ${practice.name}${person}\n\n${practice.criteria}${limits}`;
}

/** Convert record and answer values to agent data. JSON omits absent optional fields. */
export function data(value: unknown) {
	const text = JSON.stringify(value ?? null);
	return z.json().parse(JSON.parse(text));
}
