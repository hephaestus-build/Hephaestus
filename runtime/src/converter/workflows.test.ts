import assert from "node:assert/strict";
import test from "node:test";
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
import subjects from "./workflows/commit-subjects-explain-each-change.ts";
import standard from "./workflows/default.ts";
import comments from "./workflows/engaging-with-inline-review-comments.ts";

const failure = new Error("Model unavailable");
const pin: Pin = {
	work: "work",
	revision: "rev",
	asOf: "now",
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
		receipt: "receipt",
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
	reply?: (call: Call) => Answer | readonly Quote[] | undefined,
	targets = [target],
	skippedMatch = false,
) {
	const calls: Call[] = [];
	const reads: Scope[] = [];
	const refused: string[] = [];
	let result: Answer | readonly Quote[] | undefined;
	const answer = {
		jsonSchema: {},
		parse(): Answer {
			if (result && "kind" in result) {
				return result;
			}
			throw new Error("Missing test answer");
		},
	};
	const quotes = {
		jsonSchema: {},
		parse(): readonly Quote[] {
			if (result && !("kind" in result)) {
				return result;
			}
			throw new Error("Missing test quotes");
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
				id: "receipt",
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
			result =
				reply?.(call) ??
				(Object.is(options.schema, quotes) ? pages.map(quote) : verdict(pages[0] ?? record));
			const value = options.schema.parse(result);
			const problem = options.check?.(value);
			if (problem !== undefined) {
				refused.push(problem);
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
		refused,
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
await test("the default supplies notes in order and refuses a missing part", async () => {
	const parts = [record, page("extra", "details")];
	const direct = await run(standard, {});
	assert.deepEqual(
		direct.calls.map((call) => call.name),
		["judge"],
	);
	const split = await run(standard, { record: parts });
	assert.deepEqual(
		split.calls.map((call) => call.name),
		["note", "note", "judge"],
	);
	assert.deepEqual(split.calls.at(-1)?.focus, parts.map(quote));
	const lost = await run(standard, { record: parts }, (call) => {
		if (call.pages[0] === parts[1]) {
			throw failure;
		}
	});
	assert.equal(lost.outcome, "partial");
	assert.equal(lost.calls.length, 2);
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

await test("a note must belong to its own page, even when the wrong page was also read", async () => {
	const previous = page("previous", "The next build restores the missing section.");
	const next = page("next", "The next test only checks the error message.");
	const result = await run(standard, { record: [previous, next] }, (call) => {
		if (call.name === "note") {
			return [quote(previous)];
		}
	});
	assert.equal(result.refused.length, 1);
	assert.equal(result.outcome, "partial");
	assert.equal(
		result.calls.some((call) => call.name === "judge"),
		false,
	);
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
		assert.deepEqual(decision.focus, parts.map(quote));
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
