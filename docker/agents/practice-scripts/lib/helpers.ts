import { z } from "zod";
import { agent } from "./index.ts";
import { runtime } from "./runtime.ts";
import type { AgentOptions, Json } from "./workflow.ts";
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

export const batches = <T extends Json>(
	items: readonly T[],
	beside: Parameters<typeof dataRoom>[0],
) => pack(items, dataRoom(beside));

export const decideEach = async <T extends Json, S extends z.ZodType>(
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
	return (await Promise.all(groups.map(run))).flat();
};
