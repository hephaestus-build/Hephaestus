import { z } from "zod";

import { runtime } from "./runtime.ts";
import type {
	AgentOptions,
	Batches,
	DecideEach,
	Json,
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

export function agent<S extends z.ZodType>(
	prompt: string,
	options: AgentOptions & { schema: S; check?: Check<z.output<S>> },
): Promise<z.output<S>>;
export function agent(prompt: string, options?: AgentOptions): Promise<string>;
export async function agent(
	prompt: string,
	options?: AgentOptions & { schema?: z.ZodType; check?: Check<never> },
) {
	return runtime().agent(prompt, options);
}
export const workflow: CallWorkflow = async (name, args, options) =>
	runtime().workflow(name, args, options);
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
	const branch = runtime().branch();
	const outcomes = await Promise.allSettled(
		thunks.map(async (run, index) => branch.run(index, run)),
	);
	branch.joinBranches();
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
	return `Decide whether the work meets this practice.
First, does the practice apply? Look for what it is about.
DOES_NOT_APPLY: The work holds nothing of what the practice is about. Say what is not there. Something good or bad beside it does not make the practice apply.
If it applies, judge what the practice asks for in the work as a whole.
MET: The work does what the practice asks for. It does not have to be perfect.
NOT_MET: The work lacks or contradicts what the practice asks for, and a quote shows it. A side remark does not decide, and a weakness that the practice does not ask about is no problem.
COULD_NOT_DETERMINE: What decides is not in the work that you got, or the work leaves it open. Ask the question that settles it.

${practice.text}`;
}

export function notRead(why: string): never {
	const error = new Error(why, { cause: { reason: "NOT_READ", message: why } });
	runtime().notRead(error);
	throw error;
}

const characters = new TextEncoder();
const jsonBytes = (value: Json) => characters.encode(JSON.stringify(value)).length;

function pack<T extends Json>(items: readonly T[], max: number): T[][] {
	const groups: T[][] = [];
	let group: T[] = [];
	let size = 2;
	for (const item of items) {
		const sizeOfItem = jsonBytes(item) + 24;
		if (sizeOfItem + 2 > max) {
			throw new Error(`One item needs ${sizeOfItem} bytes, above the data limit of ${max} bytes.`);
		}
		if (size + sizeOfItem > max) {
			groups.push(group);
			group = [];
			size = 2;
		}
		group.push(item);
		size += sizeOfItem;
	}
	if (group.length > 0) {
		groups.push(group);
	}
	return groups;
}

function dataRoom(beside: { prompt: string; schema?: z.ZodType; work?: AgentOptions["work"] }) {
	const { prompt, schema } = beside;
	const selected = beside.work ?? [];
	const parts = "title" in selected ? [selected] : selected;
	const schemaBytes =
		schema === undefined
			? 0
			: characters.encode(JSON.stringify(z.toJSONSchema(schema, { io: "input" }))).length;
	return (
		runtime().dataBytes -
		characters.encode(prompt).length -
		schemaBytes -
		parts.reduce((sum, part) => sum + runtime().workBytes(part), 0)
	);
}

export const batches: Batches = (items, beside) => pack(items, dataRoom(beside));

export const decideEach: DecideEach = async <T extends Json, S extends z.ZodType>(
	prompt: string,
	items: readonly T[],
	options: AgentOptions & { schema: S },
) => {
	if (items.length === 0) {
		return [];
	}
	const { schema, data, work: material } = options;
	const numbered = items.map((item, index) => ({ number: index + 1, item }));
	interface Verdicts {
		verdicts: { number: number; verdict: z.output<S> }[];
	}
	const shape: unknown = z.object({
		verdicts: z.array(z.object({ number: z.int().positive(), verdict: schema })),
	});
	// oxlint-disable-next-line typescript/no-unsafe-type-assertion -- Each verdict is parsed by the supplied schema.
	const answer = shape as z.ZodType<Verdicts>;
	const instruction = `${prompt}\nGive one verdict for each numbered item. Keep the numbers as given.`;
	const groups = pack(
		numbered,
		dataRoom({ prompt: instruction, schema: answer, work: material }) - jsonBytes(data ?? null),
	);
	const run = async (group: (typeof numbered)[number][]) => {
		const requested = new Set(group.map(({ number }) => number));
		const request = {
			...options,
			schema: answer,
			data: data === undefined ? group : { items: group, context: data },
			decides: true as const,
			check: (value: Verdicts) => {
				const seen = new Set(value.verdicts.map(({ number }) => number));
				const wrong =
					value.verdicts.length !== requested.size ||
					seen.size !== requested.size ||
					[...seen].some((number) => !requested.has(number));
				return wrong
					? `Give exactly one verdict for each of these numbers: ${[...requested].join(", ")}.`
					: undefined;
			},
		};
		const { verdicts } = await agent(instruction, request);
		const byNumber = new Map(verdicts.map(({ number, verdict }) => [number, verdict]));
		return group.map(({ item, number }) => {
			// Each requested number was checked before the answer was accepted.
			const verdict = byNumber.get(number);
			if (verdict === undefined) {
				throw new Error(`No verdict for item ${number}.`);
			}
			return { item, verdict };
		});
	};
	if (groups.length === 1 && groups[0] !== undefined) {
		return run(groups[0]);
	}
	const verdicts = await parallel(groups.map((group) => async () => run(group)));
	return verdicts.flat();
};
