import { registerHooks } from "node:module";
import { z } from "zod";

import { reviewCheck as checkSchema } from "./lib/review-check.ts";

import { bindWorkflow } from "./lib/runtime.ts";
import { createWork } from "./lib/work.ts";
import type {
	AgentOptions,
	Check,
	Json,
	Part,
	Practice,
	Person,
	Workflow,
} from "./lib/workflow.ts";

const directory = new URL(
	"../../../server/application/src/main/resources/workflows/bundled/",
	import.meta.url,
);
registerHooks({
	resolve: (specifier, context, next) =>
		next(
			specifier === "@hephaestus/workflow"
				? new URL("lib/index.ts", import.meta.url).href
				: specifier,
			context,
		),
});

type Options = AgentOptions & { schema?: z.ZodType; check?: Check<never> };
type Reply = (options: Options, prompt: string) => unknown;
export const met = {
	outcome: "MET",
	reason: "The fixture meets the practice.",
	evidence: [{ path: "context/metadata.json", quote: "Sample change" }],
};
export const before = "2026-03-01T10:00:00Z";
export const merge = "2026-03-01T10:01:00Z";
export const after = "2026-03-01T10:02:00Z";
export const sha = (letter: string) => letter.repeat(40);
export const commit = (letter: string, fields: Record<string, unknown> = {}) => ({
	sha: sha(letter),
	message: "Show invoice balance\nWith sample data",
	author: "nori",
	authoredAt: before,
	committedAt: before,
	parents: [sha("a")],
	files: [],
	...fields,
});

interface Fixture {
	primary?: { kind: string; name: string; value: unknown };
	people?: readonly Person[];
	by?: Record<string, string>;
	metadata?: Record<string, unknown>;
	records?: Record<string, unknown>;
	diff?: string | null;
	parts?: Part[];
	reply?: Reply;
}

const capture = (name: string, value: unknown) => ({
	path: `context/${name}`,
	text: JSON.stringify(value, null, 2),
});

const program = z.object({
	default: z.custom<Workflow>((value) => typeof value === "function"),
});

export function fixture(slug: string) {
	const practice: Practice = {
		key: slug,
		name: "Sample practice",
		text: "Judge this example.",
		people: [{ id: "1", name: "nori", roles: ["AUTHOR"] }],
		workflow: slug,
		sources: [],
	};
	const load = import(new URL(`${slug}/workflow.ts`, directory).href);

	const makeWork = ({
		primary,
		metadata,
		records,
		diff,
		parts,
		by,
		people = practice.people,
	}: Fixture) =>
		createWork(
			primary?.kind ?? "scm.pull_request",
			"Sample change",
			by ?? Object.fromEntries(people.map((person) => [person.name, person.id])),
			{
				primary: primary
					? capture(primary.name, primary.value)
					: capture("metadata.json", {
							basis: { other_fields: "CAPTURE" },
							pr_number: 7,
							pr_url: "https://forge.example/team/app/pull/7",
							repository_full_name: "team/app",
							source_branch: "invoice-balance",
							target_branch: "main",
							commit_sha: sha("a"),
							title: "Sample change",
							body: "",
							state: "MERGED",
							is_merged: true,
							is_draft: false,
							merged_by: "nori",
							merged_at: merge,
							author: "nori",
							labels: [],
							assignees: [],
							...metadata,
						}),
				item: { author: "nori" },
				diff: diff === null ? null : { path: "diff.patch", text: diff ?? "" },
				markChange: () => {
					/* empty */
				},
				mark: () => {
					/* empty */
				},
				record: async (name) =>
					records && Object.hasOwn(records, name) ? capture(name, records[name]) : null,
				file: async () => null,
				grep: async () => [],
				parts: async () => parts ?? [],
			},
		);
	let current = makeWork({});
	let reply: Reply;
	const calls: Options[] = [];
	const corrections: string[] = [];
	bindWorkflow({
		work: {
			kind: current.kind,
			name: current.name,
			as: (kind) => current.as(kind),
			parts: async (options) => current.parts(options),
		},
		budget: { total: null, spent: () => 0, remaining: () => Infinity },
		dataBytes: 200_000,
		workBytes: (part) => part.characters,
		failed: () => undefined,
		save: async () => {
			throw new Error("Unexpected save.");
		},
		log: () => {
			/* empty */
		},
		workflow: () => {
			throw new Error("Unexpected workflow call.");
		},
		async agent(prompt, options = {}) {
			calls.push(options);
			const response = await reply(options, prompt);
			const parsed: unknown = options.schema?.parse(response) ?? response;
			if (options.check !== undefined) {
				const reason: unknown = Reflect.apply(options.check, undefined, [parsed]);
				if (typeof reason === "string") {
					corrections.push(reason);
					throw new Error(reason);
				}
			}
			return parsed;
		},
	});
	return async (input: Fixture) => {
		current = makeWork(input);
		calls.length = 0;
		corrections.length = 0;
		reply =
			input.reply ??
			(() => {
				throw new Error("Unexpected agent call.");
			});
		const entry = program.parse(await load);
		const people = input.people ?? practice.people;
		const value = await entry.default({ practices: [{ ...practice, people }], people });
		const reviewChecks = checkSchema.array().parse(Array.isArray(value) ? value : [value]);
		return {
			reviewChecks,
			get reviewCheck() {
				return checkSchema.parse(reviewChecks[0]);
			},
			calls: [...calls],
			corrections: [...corrections],
		};
	};
}

export const dataOf = <S extends z.ZodType>(options: Options, schema: S) =>
	schema.parse(options.data);

export const patch = (path: string, ...added: string[]) =>
	`${[
		`diff --git a/${path} b/${path}`,
		`@@ -0,0 +1,${added.length} @@`,
		...added.map((line) => `+${line}`),
	].join("\n")}\n`;

export const place = {
	path: "context/metadata.json",
	quote: "Sample change",
	line: 2,
};
export const finding = {
	what: "The sample change leaves an item open.",
	severity: "MINOR",
	evidence: [place],
};
export const doubt = {
	question: "Was the item settled?",
	settledBy: "A dated statement that settles the item.",
};

export const outcomes = [
	met,
	{ outcome: "NOT_MET", reason: "An item is open.", findings: [finding] },
	{ outcome: "COULD_NOT_DETERMINE", reason: "The record leaves a question.", open: [doubt] },
	{ outcome: "DOES_NOT_APPLY", reason: "No applicable item is present." },
] as const;

export function numbered(options: Options) {
	const entries = z.array(z.object({ number: z.int().positive(), item: z.json() }));
	const shape = z.union([entries, z.object({ items: entries }).transform(({ items }) => items)]);
	return dataOf(options, shape);
}

export const verdicts = (options: Options, verdict: Json) => ({
	verdicts: numbered(options).map(({ number }) => ({ number, verdict })),
});
export const unreadIssues = {
	workItems: [],
	unresolvedReferences: [42],
	otherRepositories: [{ reference: "other/app#57", closing: false }],
};
