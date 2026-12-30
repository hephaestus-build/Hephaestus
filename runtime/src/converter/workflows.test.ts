import assert from "node:assert/strict";
import test from "node:test";
import { WorkflowError } from "#src/channel.ts";
import type {
	Answer,
	Branch,
	Kit,
	Page,
	Pin,
	Quote,
	Read,
	Scope,
	Target,
	Workflow,
} from "#src/contract/kit.ts";
import { investigate, tools } from "#src/investigate.ts";
import { parseAnswer, read as readSchema } from "#src/schema.ts";
import subjects from "./workflows/commit-subjects-explain-each-change.ts";
import standard from "./workflows/default.ts";
import comments from "./workflows/engaging-with-inline-review-comments.ts";

const failure = new Error("Model unavailable");
const pin: Pin = {
	work: "work",
	revision: "rev",
	asOf: "2026-01-03T00:00:00Z",
	manifest: { id: "pin", digest: "digest" },
};
const target: Target = {
	id: "target",
	practice: {
		key: "practice",
		text: "Check this work.",
		version: "ver",
		name: "Check",
		required: ["record"],
	},
	about: { kind: "person", id: "author", role: "author" },
};
function page(path: string, body: unknown, author = "author"): Page {
	const text = typeof body === "string" ? body : JSON.stringify(body);
	return {
		path,
		id: path,
		author,
		text,
		plain: text,
		source: path,
		from: 1,
		to: text.split("\n").length,
		revision: "rev",
		receipt: `read-${path}`,
	};
}
const record = page("record.json", {
	state: "MERGED",
	mergedAt: "2026-01-03T00:00:00Z",
	author: "author",
	merged_by: "owner",
	title: "Fix #4",
});
const quote = (p: Page): Quote => ({
	source: p.source,
	revision: p.revision,
	from: p.from,
	to: p.to,
	quote: p.text,
});
function verdict(p: Page, fail = false): Answer {
	const claim = { kind: "observed", statement: "Evidence", quotes: [quote(p)] } as const;
	return {
		kind: "result",
		judgment: fail
			? { outcome: "NOT_MET", summary: "Problem", problems: [{ ...claim, severity: "MINOR" }] }
			: { outcome: "MET", summary: "OK", evidence: [claim] },
	};
}

type Sources = Partial<Record<Scope, Page[] | "withheld">>;
interface Call {
	name: string;
	prompt: string;
	pages: Page[];
	tools: unknown;
	focus: readonly Quote[];
}
const each: Kit["each"] = async (_name, items, body) =>
	Promise.all(
		items.map(async (item) => {
			try {
				return { id: item.id, ok: true as const, value: await body(item) };
			} catch (error) {
				if (error instanceof WorkflowError) {
					return { id: item.id, ok: false as const, reason: error.reason };
				}
				if (error !== failure) {
					throw error;
				}
				return { id: item.id, ok: false as const, reason: "PROVIDER_FAILED" as const };
			}
		}),
	);

async function run(
	workflow: Workflow,
	sources: Sources,
	reply?: (call: Call) => Answer | undefined,
	targets = [target],
	skippedMatch = false,
) {
	const calls: Call[] = [];
	const reads: Scope[] = [];

	const answer = { jsonSchema: {}, parse: parseAnswer };
	const quotes = {
		jsonSchema: {},
		parse(): readonly Quote[] {
			throw new Error("Unexpected quote extraction");
		},
	};
	const kit: Kit = {
		pin,
		targets,
		answer,
		quotes,
		each,
		parallel: each,
		pipeline: async (name, items, first, next) =>
			each(name, items, async (item) => next(await first(item), item)),
		step: async (_name, _options, body) => body(),
		async read(_name, query): Promise<Read> {
			if (query.op !== "source" && query.op !== "search") {
				throw new Error("Unexpected read");
			}
			const { scope } = query;
			reads.push(scope);
			const value = sources[scope] ?? (scope === "record" ? [record] : []);
			const all = value === "withheld" ? [] : value;
			const start = Number(query.cursor ?? 0);
			const pages = all.slice(start, start + 1);
			const base = {
				id: pages[0]?.receipt ?? scope,
				pin,
				query,
				scope,
				scanned: pages.length,
				total: pages.length,
				matches: pages.length + (skippedMatch && start === 0 ? 1 : 0),
			};
			if (start + 1 < all.length) {
				return {
					pages,
					receipt: {
						...base,
						status: "partial",
						cursor: String(start + 1),
						omitted: [{ reason: "INCOMPLETE" }],
					},
				};
			}
			return {
				pages,
				receipt:
					value === "withheld"
						? { ...base, status: "withheld", omitted: [{ reason: "WITHHELD" }] }
						: { ...base, status: "complete", omitted: [] },
			};
		},
		async agent(name, prompt, options) {
			const pages = (options.evidence ?? []).flatMap((read) => read.pages);
			const call = { name, prompt, pages, tools: options.tools, focus: options.focus ?? [] };
			calls.push(call);
			const result = reply?.(call) ?? verdict(pages[0] ?? record);
			const value = options.schema.parse(result);
			const problem = options.check?.(value);
			if (problem !== undefined) {
				throw failure;
			}
			return value;
		},
		log() {
			throw new Error("Unexpected log");
		},
		async child() {
			throw new Error("Unexpected child");
		},
		async waitFor() {
			throw new Error("Unexpected wait");
		},
	};
	const branches: readonly Branch<Answer>[] = await workflow(kit);
	assert.deepEqual(
		branches.map((branch) => branch.id),
		targets.map((t) => t.id),
	);
	const value = branches[0]?.ok === true ? branches[0].value : undefined;
	return {
		value,
		outcome: value?.kind === "result" ? value.judgment.outcome : value?.kind,
		calls,
		branches,
		reads,
	};
}
await test("a missing capture cannot pass any shipped check", async () => {
	for (const key of [comments, subjects, standard]) {
		const missing = Object.fromEntries(
			["record", "commits", "discussion", "issues", "change", "document", "decisions"].map(
				(scope) => [scope, "withheld"],
			),
		);
		const result = await run(key, missing);
		assert.equal(result.outcome, "partial");
		assert.equal(result.calls.length, 0);
	}
});
await test("read requests and responses once across targets", async () => {
	const turns = [page("early", "request"), page("late", "response")];
	const result = await run(comments, { discussion: turns }, undefined, [
		target,
		{ ...target, id: "second" },
	]);
	assert.deepEqual(result.reads, ["record", "discussion", "discussion", "decisions", "commits"]);
	assert.equal(result.calls.length, 2);
	for (const call of result.calls) {
		assert.deepEqual(call.pages, [record, ...turns]);
	}
});
await test("one investigation per target receives every required page", async () => {
	const parts = [record, page("extra", "details")];
	const result = await run(standard, { record: parts }, undefined, [
		target,
		{ ...target, id: "second" },
	]);
	assert.deepEqual(
		result.calls.map((call) => call.name),
		["judge", "judge"],
	);
	for (const call of result.calls) {
		assert.deepEqual(call.pages, parts);
		assert.deepEqual(call.focus, []);
		assert.equal(typeof call.tools, "object");
	}
});
await test("commit subjects exclude merges, distinguish missing data and disable tools", async () => {
	const merge = page("merge", { sha: "m", parents: ["a", "b"], message: "Merge", files: [] });
	const commit = page("commit", { sha: "c", parents: ["a"], message: "Fix time\nBody", files: [] });
	const empty = await run(subjects, { commits: [merge] });
	assert.equal(empty.outcome, "DOES_NOT_APPLY");
	const withheld = await run(subjects, { commits: "withheld" });
	assert.equal(withheld.outcome, "partial");
	const broken = await run(subjects, { commits: [page("bad", "{")] });
	assert.equal(broken.outcome, "partial");
	const result = await run(subjects, { commits: [merge, commit] });
	assert.equal(result.outcome, "MET");
	assert.equal(result.calls.length, 1);
	const [call] = result.calls;
	assert.ok(call);
	assert.deepEqual(call.pages, [commit]);
	assert.equal(call.tools, false);
	assert.doesNotMatch(call.prompt, /Body/u);
});
await test("a failed commit check cannot erase an independent finding", async () => {
	const first = page("first", { sha: "a", parents: [], message: "changes" });
	const second = page("second", { sha: "b", parents: ["a"], message: "Use UTC" });
	const result = await run(subjects, { commits: [first, second] }, (call) => {
		if (call.pages[0] === second) {
			throw failure;
		}
		return verdict(first, true);
	});
	assert.equal(result.outcome, "NOT_MET");
});

await test("preserve the item body paths when the default workflow reads the required scope", async () => {
	for (const [scope, path] of [
		["record", "item/description.md"],
		["document", "item/document.md"],
	] as const) {
		const body = page(path, "The decision and its reason.");
		const selected = { ...target, practice: { ...target.practice, required: [scope] } };
		const result = await run(standard, { [scope]: [body] }, undefined, [selected]);
		assert.deepEqual(result.reads, [scope]);
		assert.deepEqual(
			result.calls[0]?.pages.map((part) => part.path),
			[path],
		);
	}
});

async function review(sources: Sources, replies: unknown[]) {
	const prompts: string[] = [];
	let sessions = 0;
	const result = await run(
		async (kit) =>
			standard({
				...kit,
				async agent(_name, prompt, options) {
					sessions += 1;
					const response = await investigate(
						{
							prompt,
							schema: options.schema.jsonSchema,
							format: "answer",
							tools: tools.parse(options.tools),
						},
						[...(options.evidence ?? [])],
						async (query) => readSchema.parse(await kit.read("extra", query)),
						async (body) => {
							prompts.push(body.map((message) => message.content).join("\n"));
							return JSON.stringify(replies.shift());
						},
						options.target,
					);
					return options.schema.parse(response.value);
				},
			}),
		sources,
	);
	assert.equal(sessions, 1);
	return { value: result.value, prompts, branches: result.branches };
}

await test("a wrong citation returns to the same investigation with the earlier read still visible", async () => {
	const original = page("recovery", "The next build restores the missing section.");
	const later = page("message", "The next test checks a log.");
	const { value, prompts } = await review({ record: [original], tests: [later] }, [
		{ op: "read", query: { op: "source", scope: "tests" } },
		verdict({ ...later, text: original.text }),
		verdict(original),
	]);
	assert.equal(prompts.length, 3);
	const correction = prompts.at(-1) ?? "";
	assert.match(correction, /BAD_QUOTE/u);
	assert.ok(correction.includes(original.text) && correction.includes(later.text));
	assert.deepEqual(value, verdict(original));
});

await test("a withheld search cannot support a claim that a test is missing", async () => {
	const query = { op: "search", scope: "tests", mode: "literal", pattern: "restore" } as const;
	const search = {
		id: "tests",
		scope: "tests",
		pin,
		query,
		scanned: 0,
		total: 0,
		matches: 0,
		status: "complete",
		omitted: [],
	} as const;
	const claim = {
		kind: "missing",
		expected: query.pattern,
		scope: query.scope,
		search,
		statement: "There is no restore test.",
		quotes: [quote(record)],
		severity: "MINOR",
	} as const;
	const finding = {
		kind: "result",
		judgment: { outcome: "NOT_MET", summary: "No restore test.", problems: [claim] },
	} satisfies Answer;
	const read = { op: "read", query };
	const denied = await review({ tests: "withheld" }, [read, finding, finding]);
	assert.match(denied.prompts.at(-1) ?? "", /UNPROVEN_ABSENCE/u);
	assert.deepEqual(denied.branches, [{ id: target.id, ok: false, reason: "UNPROVEN_ABSENCE" }]);
	const available = await review({ tests: [] }, [read, finding]);
	assert.deepEqual(available.value, finding);
});

await test("supply the earlier retry evidence alongside later fallback and continuation controls", async () => {
	const failed = page("failure", "Saving item A failed.");
	const retried = page("retry", "Save item A again. Check that the stored value of A changed.");
	const fallback = page(
		"fallback",
		"The fallback attempted to save item A and ignored the result.",
	);
	const next = page("next", "Saving item B succeeded.");
	for (const parts of [
		[failed, retried, fallback, next],
		[failed, fallback, next],
		[failed, retried],
	]) {
		const result = await run(standard, { record: parts });
		const decision = result.calls.at(-1);
		assert.equal(decision?.name, "judge");
		assert.equal(result.calls.length, 1);
		assert.deepEqual(decision.pages, parts);
	}
});
await test("a later complete receipt cannot restore a skipped match on an earlier page", async () => {
	const body = page("item/description.md", "First");
	const continuation = page("second", "Last");
	for (const workflow of [comments, subjects, standard]) {
		const result = await run(workflow, { record: [body, continuation] }, undefined, [target], true);
		assert.equal(result.outcome, "partial");
		assert.equal(result.calls.length, 0);
	}
});
