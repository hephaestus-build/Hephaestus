import { registerHooks } from "node:module";
import { z } from "zod";

import { result as reviewResult } from "./lib/result.ts";

import { bindWorkflow } from "./lib/runtime.ts";
import { createWork } from "./lib/work.ts";
import type { AgentOptions, Check, Json, Part, Practice } from "./lib/workflow.ts";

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
type Reply = (options: Options) => unknown;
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
	metadata?: Record<string, unknown>;
	records?: Record<string, unknown>;
	diff?: string;
	parts?: Part[];
	reply?: Reply;
}

const capture = (name: string, value: unknown) => ({
	path: `context/${name}`,
	text: JSON.stringify(value, null, 2),
});

const program = z.object({
	default: z.custom<(args: { practice: Practice }) => Promise<unknown>>(
		(value) => typeof value === "function",
	),
});

export function fixture(slug: string) {
	const practice: Practice = {
		key: slug,
		slug,
		name: "Sample practice",
		criteria: "Judge this example.",
		limits: [],
		about: { role: "AUTHOR", name: "nori" },
		workflow: slug,
	};
	const load = import(new URL(`${slug}/workflow.ts`, directory).href);

	const makeWork = ({ metadata, records, diff, parts }: Fixture) =>
		createWork("scm.pull_request", "Sample change", practice.about, {
			item: null,
			primary: capture("metadata.json", {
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
			item: null,
			diff: { path: "diff.patch", text: diff ?? "" },
			mark: () => {
				/* empty */
			},
			record: async (name) =>
				records && Object.hasOwn(records, name) ? capture(name, records[name]) : null,
			file: async () => null,
			grep: async () => [],
			parts: async () => parts ?? [],
		});
	let current = makeWork({});
	let reply: Reply;
	const calls: Options[] = [];
	bindWorkflow({
		work: {
			kind: current.kind,
			name: current.name,
			as: (kind) => current.as(kind),
			parts: async (options) => current.parts(options),
		},
		budget: { total: null, spent: () => 0, remaining: () => Infinity },
		phase: () => {
			/* empty */
		},
		log: () => {
			/* empty */
		},
		workflow: () => {
			throw new Error("Unexpected workflow call.");
		},
		async agent(_prompt, options = {}) {
			calls.push(options);
			const response = await reply(options);
			return options.schema?.parse(response) ?? response;
		},
	});
	return async (input: Fixture) => {
		current = makeWork(input);
		calls.length = 0;
		reply =
			input.reply ??
			(() => {
				throw new Error("Unexpected agent call.");
			});
		const entry = program.parse(await load);
		const result = reviewResult.parse(await entry.default({ practice }));
		return { result, calls: [...calls] };
	};
}

export const dataOf = <S extends z.ZodType>(options: Options, schema: S) =>
	schema.parse(options.data);

export async function checkAnswer(options: Options, answer: Json) {
	// The production agent checks a value after it passes the provided schema.
	if (options.check === undefined) {
		return;
	}
	const checked: unknown = await Reflect.apply(options.check, undefined, [
		options.schema?.parse(answer),
	]);
	return z.string().optional().parse(checked);
}

export const patch = (path: string, ...added: string[]) =>
	`${[
		`diff --git a/${path} b/${path}`,
		`@@ -0,0 +1,${added.length} @@`,
		...added.map((line) => `+${line}`),
	].join("\n")}\n`;
