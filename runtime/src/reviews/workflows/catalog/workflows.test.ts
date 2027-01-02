import assert from "node:assert/strict";
import test from "node:test";
import { WorkflowError } from "#src/platform/runtime/channel.ts";
import { quote as quoteSchema, parseAnswer } from "#src/platform/runtime/schema.ts";
import { design } from "#src/reviews/runs/design.ts";
import { investigate, tools } from "#src/reviews/runs/investigate.ts";
import type {
	Answer,
	Branch,
	Kit,
	Page,
	Pin,
	PinnedRead,
	Quote,
	Query,
	Read,
	Scope,
	Target,
	Workflow,
} from "#src/reviews/workflows/contract/kit.ts";
import questions from "./workflows/asks-answerable-questions.ts";
import dependencies from "./workflows/changes-dependencies-deliberately.ts";
import issue from "./workflows/closed-issue-outcome-recorded.ts";
import subjects from "./workflows/commit-subjects-explain-each-change.ts";
import atomic from "./workflows/commits-are-atomic-and-cohesive.ts";
import standard from "./workflows/default.ts";
import deferred from "./workflows/defers-review-asks-into-tracked-work.ts";
import comments from "./workflows/engaging-with-inline-review-comments.ts";
import links from "./workflows/links-the-change-to-its-issue.ts";
import threads from "./workflows/merged-past-unresolved-review-threads.ts";
import approval from "./workflows/merges-only-after-approval.ts";
import plans from "./workflows/plans-the-work-in-an-issue-first.ts";
import decisions from "./workflows/published-decisions-name-the-alternatives.ts";
import preview from "./workflows/ships-a-preview-with-each-new-view.ts";
import input from "./workflows/validates-and-escapes-untrusted-input.ts";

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
		whatCountsHere: "",
		required: ["text"],
	},
	about: { kind: "account", id: "author", role: "author" },
	problems: [],
};
function page(path: string, body: unknown): Page {
	const text = typeof body === "string" ? body : JSON.stringify(body);
	return {
		path,
		id: path,
		partType: "text",
		partKey: path,
		version: "rev",
		text,
		plain: text,
		source: path,
		from: 1,
		to: text.split("\n").length,
		revision: "rev",
		receipt: `read-${path}`,
	};
}
function fields(member: string, values: Record<string, unknown>) {
	return Object.entries(values)
		.filter(([, value]) => value != null)
		.map(([field, value]) => page(member ? `${member}:${field}` : field, String(value)));
}
const changed = `item:5:${"a".repeat(64)}`;
const openedMember = (p: Page) => ({ ...p, receipt: `member-${p.receipt}` });
const record = page("record.json", {
	state: "MERGED",
	mergedAt: "2026-01-03T00:00:00Z",
	mergedByAuthor: false,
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
	// Only the statement of a problem is as short as a summary.
	const long = { ...claim, statement: "Evidence ".repeat(40).trim() };
	return {
		kind: "check",
		judgment: fail
			? { outcome: "NOT_MET", summary: "Problem", findings: [{ ...claim, severity: "MINOR" }] }
			: { outcome: "MET", summary: "OK", evidence: [long] },
	};
}

type Sources = Partial<Record<Scope, Page[] | "withheld" | { truncated: Page }>>;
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
	reply?: (call: Call) => unknown,
	targets = [target],
	skippedMatch = false,
) {
	const calls: Call[] = [];
	const queries: Exclude<Query, { op: "find" }>[] = [];

	const answer = { jsonSchema: {}, parse: parseAnswer };
	const quotes = {
		jsonSchema: {},
		parse: (value: unknown) => quoteSchema.array().parse(value),
	};
	async function fixture(query: Exclude<Query, { op: "find" }>): Promise<Read> {
		const scope = query.op === "follow" ? query.relation : (query.partType ?? "item");
		queries.push(query);
		const value =
			query.item === pin.work || query.item === changed
				? (sources[scope] ?? (scope === "text" ? [record] : []))
				: (sources[query.item] ?? []);
		const available = value === "withheld" ? [] : value;
		const pagesRead = Array.isArray(available) ? available : [available.truncated];
		const matches = pagesRead.filter(
			(p) => query.partKey === undefined || query.partKey === p.path,
		);
		// Search lists a part once even if opening it takes several pages.
		const all =
			query.op === "search" && query.text === ""
				? [...new Map(matches.map((p) => [p.path, p])).values()]
				: matches;
		const start = Number(query.cursor ?? 0);
		const pages = all
			.slice(start, start + 1)
			.map((p) => (query.partKey === undefined ? p : openedMember(p)));
		const base = {
			id: pages[0]?.receipt ?? scope,
			pin,
			query,
			scope,
			scanned: pages.length,
			total: pages.length,
			matches: pages.length + (skippedMatch && start === 0 ? 1 : 0),
		};
		if (!Array.isArray(available)) {
			return {
				pages,
				receipt: { ...base, status: "partial", omitted: [{ reason: "INCOMPLETE" }] },
			};
		}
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
	}
	async function candidates(
		query: Extract<Query, { op: "search" | "follow" }>,
	): Promise<PinnedRead<"search">> {
		const part = await fixture(query);
		const item = query.partType === "changed_file" ? changed : query.item;
		return {
			...part,
			pages: [],
			result: {
				state: "candidates",
				items: part.pages.map((p) => ({
					item: query.op === "follow" ? p.path : item,
					...(query.partType === undefined ? {} : { partType: query.partType }),
					version: pin.revision,
					...(query.op === "follow" ? {} : { partKey: p.path }),
					kind: "pull_request",
					common: "pull_request",
					instructions: "",
					filterHelp: "",
					partTypes: {},
					relations: {},
				})),
				...(part.receipt.status === "complete"
					? { completeAt: pin.revision }
					: { gap: "incomplete" }),
			},
		};
	}
	const kit: Kit = {
		pin,
		design,
		targets,
		cause: { source: "event", id: "e1", at: "2026-01-01T00:00:00.000Z" },
		answer,
		quotes,
		each,
		parallel: each,
		pipeline: async (name, items, first, next) =>
			each(name, items, async (item) => next(await first(item), item)),
		step: async (_name, _options, body) => body(),
		async find() {
			throw new Error("Unexpected find");
		},
		async open(args) {
			const part = await fixture({ op: "open", ...args });
			// The answer repeats the reference, not how it was asked for.
			const { as: _as, versions: _versions, ...reference } = args;
			return {
				...part,
				result:
					part.receipt.status === "complete"
						? {
								state: "opened",
								...reference,
								version: pin.revision,
								kind: "pull_request",
								common: "pull_request",
								instructions: "",
								filterHelp: "",
								partTypes: {},
								relations: {},
								content: [],
								evidence: part.receipt.id,
							}
						: { state: "gap", reason: "incomplete" },
			};
		},
		search: async (args) => candidates({ op: "search", ...args }),
		follow: async (args) => candidates({ op: "follow", ...args }),
		async history() {
			throw new Error("Unexpected history");
		},
		async agent(name, prompt, options) {
			const pages = (options.evidence ?? []).flatMap((read) => read.pages);
			const call = { name, prompt, pages, tools: options.tools, focus: options.focus ?? [] };
			calls.push(call);
			const result =
				reply?.(call) ??
				(Object.is(options.schema, quotes) ? pages.map(quote) : verdict(pages[0] ?? record));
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
	// The engine refuses an answer that does not match, and the practice then has no result.
	if (value) {
		parseAnswer(value);
	}
	return {
		value,
		outcome: value?.kind === "check" ? value.judgment.outcome : value?.kind,
		calls,
		branches,
		queries,
		reads: queries.map((query) => (query.op === "follow" ? query.relation : query.partType)),
	};
}
const allWorkflows = [
	input,
	preview,
	threads,
	approval,
	decisions,
	issue,
	questions,
	comments,
	subjects,
	standard,
	plans,
	links,
	atomic,
	deferred,
	dependencies,
];
await test("a missing capture cannot pass any shipped check", async () => {
	for (const key of allWorkflows) {
		const missing = Object.fromEntries(
			["text", "commit", "comment", "closes", "changed_file", "review"].map(
				(scope) => [scope, "withheld"] as const,
			),
		);
		const result = await run(key, missing);
		assert.equal(result.outcome, "partial");
		assert.equal(result.calls.length, 0);
	}
});
await test("read requests and responses once across targets", async () => {
	const turns = [page("early", "request"), page("late", "response")];
	const result = await run(comments, { comment: turns }, undefined, [
		target,
		{ ...target, id: "second" },
	]);
	assert.deepEqual(result.reads, ["text", "comment", "comment", "review", "commit"]);
	assert.equal(result.calls.length, 2);
	for (const call of result.calls) {
		assert.deepEqual(call.pages, [record, ...turns]);
	}
});
await test("the default judges a complete change with its record and an empty linked issue list", async () => {
	const selected: Target = {
		...target,
		practice: { ...target.practice, required: ["closes", "text", "changed_file"] },
	};
	const diff = page("file.ts", "+ return 1;");
	const result = await run(
		standard,
		{ text: [record], closes: [], changed_file: [diff] },
		undefined,
		[selected],
	);
	assert.deepEqual(result.reads, ["closes", "text", "changed_file", "changed_file"]);
	assert.deepEqual(result.queries.slice(2), [
		{ op: "search", item: pin.work, partType: "changed_file", text: "" },
		{
			op: "open",
			item: changed,
			partType: "changed_file",
			partKey: diff.path,
			version: pin.revision,
		},
	]);
	assert.deepEqual(result.calls[0]?.pages, [record, openedMember(diff)]);
	assert.equal(result.calls[0].tools, false);
	const lost = await run(
		standard,
		{ text: [record], closes: "withheld", changed_file: [diff] },
		undefined,
		[selected],
	);
	assert.equal(lost.calls.length, 0);
	assert.equal(lost.outcome, "partial");
});
await test("the default opens every page of the listed file at the same revision", async () => {
	const first = page("file.ts", "+ const attempts = 3;");
	const last = { ...page("end", "+ retry(attempts);"), path: first.path };
	const selected = { ...target, practice: { ...target.practice, required: ["changed_file"] } };
	const result = await run(standard, { changed_file: [first, last] }, undefined, [selected]);
	const file = {
		op: "open",
		item: changed,
		partType: "changed_file",
		partKey: first.path,
		version: pin.revision,
	};
	assert.deepEqual(result.queries, [
		{ op: "search", item: pin.work, partType: "changed_file", text: "" },
		file,
		{ ...file, cursor: "1" },
	]);
	assert.deepEqual(result.calls[0]?.pages, [openedMember(first), openedMember(last)]);
	const lost = await run(standard, { changed_file: [first, last] }, undefined, [selected], true);
	assert.equal(lost.calls.length, 0);
	assert.equal(lost.outcome, "partial");
});
await test("a recheck gives the judge the question and lets it open the reply on the pinned item", async () => {
	const question = { words: "Read reply 9 in thread 3. Does it change this finding?", sources: [] };
	const result = await run(
		async (kit) => standard({ ...kit, question }),
		{ changed_file: [page("limits.ts", "+const limit = input || 10;")] },
		undefined,
		[{ ...target, practice: { ...target.practice, required: ["changed_file"] } }],
	);
	const [call] = result.calls;
	assert.ok(call);
	assert.ok(call.prompt.includes(question.words));
	assert.deepEqual(call.tools, {});
});
await test("the default never judges without the commits that a practice needs", async () => {
	const selected: Target = {
		...target,
		practice: { ...target.practice, required: ["text", "commit", "changed_file"] },
	};
	const diff = page("file.ts", "+ return 1;");
	const commit = page("commit", { sha: "c", parents: ["a"], message: "Keep UTC", files: [] });
	const lost = await run(standard, { commit: "withheld", changed_file: [diff] }, undefined, [
		selected,
	]);
	assert.equal(lost.calls.length, 0);
	assert.equal(lost.outcome, "partial");
	const whole = await run(standard, { commit: [commit], changed_file: [diff] }, undefined, [
		selected,
	]);
	assert.deepEqual(whole.calls[0]?.pages, [record, commit, openedMember(diff)]);
	assert.equal(whole.calls[0].tools, false);
	const long = page("commit", { sha: "c", parents: ["a"], message: "x".repeat(90_000), files: [] });
	const apart = await run(standard, { commit: [long], changed_file: [diff] }, undefined, [
		selected,
	]);
	assert.deepEqual(apart.calls[0]?.pages, [record, openedMember(diff)]);
	assert.equal(typeof apart.calls[0].tools, "object");
	assert.match(apart.calls[0].prompt, /commits are too long/u);
});
await test("a truncated description cannot support a judgment, even when the visible steps look complete", async () => {
	const example = page("example", "Disconnect once, reconnect, and expect two attempts in total.");
	const result = await run(standard, { text: { truncated: example } });
	assert.deepEqual(result.value, { kind: "partial", missing: [{ reason: "INCOMPLETE" }] });
	assert.equal(result.calls.length, 0);
});
await test("one investigation per target receives every required page", async () => {
	const parts = [record, page("extra", "details")];
	const result = await run(standard, { text: parts }, undefined, [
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
	const merge = fields("m", { sha: "m", parentCount: 2, message: "Merge" });
	const commit = fields("c", { sha: "c", parentCount: 1, message: "Fix time\nBody" });
	const empty = await run(subjects, { commit: merge });
	assert.equal(empty.outcome, "DOES_NOT_APPLY");
	const withheld = await run(subjects, { commit: "withheld" });
	assert.equal(withheld.outcome, "partial");
	const broken = await run(subjects, { commit: [page("bad", "{")] });
	assert.equal(broken.outcome, "partial");
	const result = await run(subjects, { commit: [...merge, ...commit] });
	assert.equal(result.outcome, "MET");
	assert.equal(result.calls.length, 1);
	const [call] = result.calls;
	assert.ok(call);
	assert.deepEqual(
		call.pages,
		commit.filter((p) => p.path === "c:message"),
	);
	assert.equal(call.tools, false);
	assert.doesNotMatch(call.prompt, /Body/u);
});
await test("a failed commit check cannot erase an independent finding", async () => {
	const first = fields("a", { sha: "a", parentCount: 0, message: "changes" });
	const second = fields("b", { sha: "b", parentCount: 1, message: "Use UTC" });
	const result = await run(subjects, { commit: [...first, ...second] }, (call) => {
		if (second.includes(line(call.pages))) {
			throw failure;
		}
		return verdict(line(call.pages), true);
	});
	assert.equal(result.outcome, "NOT_MET");
});

await test("the default workflow reads every page of the uses of each changed name", async () => {
	const diff = page(
		"src/reader.ts",
		"@@ -1 +1 @@\n-export function readRoute(id) {\n+export function readRoute(id, fallback) {",
	);
	const files = [page("src/map.ts", "readRoute(4);"), page("test/reader.test.ts", "readRoute(4);")];
	const practice = { ...target.practice, required: ["changed_file", "file"] as const };
	const result = await run(standard, { changed_file: [diff], file: files }, undefined, [
		{ ...target, practice: { ...practice, required: [...practice.required] } },
	]);
	// List and open the changed file, then search and open each use.
	assert.deepEqual(result.reads, ["changed_file", "changed_file", "file", "file", "file", "file"]);
	assert.match(result.calls[0]?.prompt ?? "", /repository searches show/u);
	const untouched = await run(
		standard,
		{ changed_file: [page("a.md", "+text")], file: files },
		undefined,
		[{ ...target, practice: { ...practice, required: [...practice.required] } }],
	);
	assert.deepEqual(untouched.reads, ["changed_file", "changed_file"]);
});

await test("uses that do not fit beside the change get their own calls with the changed declaration", async () => {
	const diff = page(
		"src/reader.ts",
		"@@ -1 +1 @@\n-export function readRoute(id) {\n+export function readRoute(id, fallback) {\n@@ -9 +9 @@\n+const other = 1;",
	);
	const use = "readRoute(4);\n".repeat(4000);
	const files = [page("src/map.ts", use), page("test/reader.test.ts", use)];
	const practice = { ...target.practice, required: ["changed_file", "file"] as const };
	const result = await run(
		standard,
		{ changed_file: [diff], file: files },
		({ name, pages }) => verdict(line(pages), name === "checkUses"),
		[{ ...target, practice: { ...practice, required: [...practice.required] } }],
	);
	const main = result.calls.find((c) => c.name === "judge");
	const uses = result.calls.filter((c) => c.name === "checkUses");
	const seen = main?.pages.map((p) => p.path) ?? [];
	assert.ok(seen.includes("src/reader.ts"));
	assert.ok(!seen.includes("src/map.ts"));
	assert.doesNotMatch(main?.prompt ?? "", /repository searches show/u);
	assert.ok(uses.length >= 2);
	for (const call of uses) {
		assert.match(call.prompt, /the name readRoute changed/u);
		assert.equal(
			call.pages.find((p) => p.path === "src/reader.ts")?.text.includes("const other"),
			false,
		);
		assert.ok(JSON.stringify(call.pages.map((p) => p.text)).length < 90_000);
	}
	for (const file of files) {
		const sent = uses.flatMap((c) => c.pages).filter((p) => p.path === file.path);
		assert.equal(sent.map((p) => p.text).join("\n"), file.text);
	}
	assert.equal(result.outcome, "NOT_MET");
	assert.ok(result.value?.kind === "check" && result.value.judgment.outcome === "NOT_MET");
	assert.equal(result.value.judgment.findings.length, uses.length);
});

await test("preserve the item body paths when the default workflow reads the required scope", async () => {
	for (const [scope, path] of [
		["text", "text"],
		["comment", "c1"],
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
						async (query) => {
							if (query.op === "find") {
								throw new Error("Unexpected find");
							}
							const { op, ...params } = query;
							if (op === "open") {
								return kit.open(params);
							}
							if (query.op === "search") {
								const { op: _, ...args } = query;
								return kit.search(args);
							}
							throw new Error("Unexpected read");
						},
						async (body) => {
							prompts.push(body.map((message) => message.content).join("\n"));
							return { answer: JSON.stringify(replies.shift()) };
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
	const { value, prompts } = await review({ text: [original], ci_job: [later] }, [
		{ op: "open", item: "work", partType: "ci_job" },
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
	const query = { op: "search", item: "work", partType: "ci_job", text: "restore" } as const;
	const search = {
		id: "ci_job",
		scope: "ci_job",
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
		expected: query.text,
		scope: query.partType,
		search,
		statement: "There is no restore test.",
		quotes: [quote(record)],
		severity: "MINOR",
	} as const;
	const finding = {
		kind: "check",
		judgment: { outcome: "NOT_MET", summary: "No restore test.", findings: [claim] },
	} satisfies Answer;
	const read = query;
	const denied = await review({ ci_job: "withheld" }, [read, finding, finding]);
	assert.match(denied.prompts.at(-1) ?? "", /UNPROVEN_ABSENCE/u);
	assert.deepEqual(denied.branches, [{ id: target.id, ok: false, reason: "UNPROVEN_ABSENCE" }]);
	const available = await review({ ci_job: [] }, [read, finding]);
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
		const result = await run(standard, { text: parts });
		const decision = result.calls.at(-1);
		assert.equal(decision?.name, "judge");
		assert.equal(result.calls.length, 1);
		assert.deepEqual(decision.pages, parts);
	}
});
await test("a later complete receipt cannot restore a skipped match on an earlier page", async () => {
	const body = page("body", "First");
	const continuation = page("second", "Last");
	for (const workflow of allWorkflows) {
		const parts = [body, continuation];
		const result = await run(
			workflow,
			{ text: parts, comment: parts, changed_file: parts },
			undefined,
			[target],
			true,
		);
		assert.equal(result.outcome, "partial");
		assert.equal(result.calls.length, 0);
	}
});

await test("match dependency locks in ancestors, plus nested Swift resolutions", async () => {
	const paths = [
		"ios/Package.swift",
		"ios/App.xcodeproj/Package.resolved",
		"other/Package.resolved",
		"app/ui/package.json",
		"app/yarn.lock",
		"app/example/yarn.lock",
	];
	const result = await run(dependencies, {
		changed_file: paths.map((path) => page(path, "changed")),
	});
	const { prompt } = result.calls[0] ?? { prompt: "" };
	assert.ok(prompt.includes(JSON.stringify({ path: paths[0], lockPaths: [paths[1]] })));
	assert.ok(prompt.includes(JSON.stringify({ path: paths[3], lockPaths: [paths[4]] })));
});

await test("a deferred request retains discussion, decisions, changed files and linked issues", async () => {
	const parts = [
		page("discussion", "Please fix this later."),
		page("reviews", "Waiver withdrawn"),
		page("closes", "Follow up in #3"),
		page("code.ts", "changed"),
	];
	const result = await run(deferred, {
		comment: parts.slice(0, 1),
		review: parts.slice(1, 2),
		closes: [page("linked", "issue")],
		linked: parts.slice(2, 3),
		changed_file: parts.slice(3),
	});
	assert.deepEqual(result.calls[0]?.pages, [record, ...parts]);
});

await test("atomicity uses each commit's files, including renames and counts, separately from final paths", async () => {
	const merge = fields("m", { sha: "m", parentCount: 2, message: "Merge" });
	const commit = fields("c", {
		sha: "c",
		parentCount: 1,
		message: "Fix time",
		"file:0:path": "new",
		"file:0:previousPath": "old",
		"file:0:additions": 3,
		"file:0:deletions": 1,
	});
	const mergeOnly = await run(atomic, { commit: merge });
	assert.equal(mergeOnly.outcome, "DOES_NOT_APPLY");
	const truncated = await run(atomic, { commit: commit.slice(0, 3) });
	assert.equal(truncated.outcome, "partial");
	const result = await run(atomic, {
		commit: [...merge, ...commit],
		changed_file: [page("final", "diff")],
	});
	assert.deepEqual(result.calls[0]?.pages, commit);
	assert.match(result.calls[0].prompt, /final/u);
});
await test("follow distinguishes a closing reference from a mention and opens both targets", async () => {
	const one = page("title", "Fix");
	const two = page("title", "Other");
	const sources = {
		closes: [page("one", "link")],
		mentions: [page("two", "link")],
		one: [one],
		two: [two],
	};
	const result = await run(links, sources);
	assert.deepEqual(result.calls[0]?.pages, [record, one, two]);
	assert.deepEqual(result.reads, ["text", "closes", "text", "mentions", "text", "commit"]);
	for (const missing of ["one", "two", "closes", "mentions"]) {
		const hidden = await run(links, { ...sources, [missing]: "withheld" });
		assert.equal(hidden.outcome, "partial");
		assert.equal(hidden.calls.length, 0);
	}
});
await test("compare the issue date only if every commit is dated", async () => {
	const openedAt = page("createdAt", "2026-01-02");
	const late = page("b:authoredAt", "2026-01-03");
	const early = page("a:authoredAt", "2026-01-01");
	const missing = page("c:sha", "c");
	for (const [commits, expected] of [
		[[late], true],
		[[late, early], false],
		[[late, early, missing], null],
	] as const) {
		const result = await run(plans, {
			closes: [page("one", "link")],
			one: [openedAt],
			commit: [...commits],
		});
		assert.ok(
			result.calls[0]?.prompt.includes(
				`"openedNoLaterThanFirstCommit":${JSON.stringify(expected)}`,
			) === true,
		);
	}
});
await test("each question problem and example must start with the target author's own turn", async () => {
	const own = {
		...page("question", "Where should I look?"),
		version: "first",
		writer: {
			serverId: "chat",
			subject: "U1",
			accountId: "author",
			time: "2026-01-01T10:00:00Z",
		},
	};
	const reply = {
		...page("answer", "In settings."),
		version: "second",
		writer: {
			serverId: "chat",
			subject: "U2",
			accountId: "peer",
			time: "2026-01-01T10:00:01Z",
		},
	};
	const discussion = [own, reply];
	const pass = await run(questions, { comment: discussion });
	assert.deepEqual(pass.calls.at(-1)?.pages, discussion);
	assert.deepEqual(pass.calls.at(-1)?.focus, discussion.map(quote));
	assert.match(pass.calls.at(-1)?.prompt ?? "", /wrote messages 1\./u);
	for (const incomplete of [
		[page("question", own.text), reply],
		[own, { ...own, version: "edited" }],
		[own, { ...reply, writer: { ...reply.writer, time: "" } }],
	]) {
		const result = await run(questions, { comment: incomplete });
		assert.equal(result.outcome, "partial");
		assert.equal(result.calls.length, 0);
	}
	const missing = await run(questions, { comment: [reply] });
	assert.equal(missing.outcome, "partial");
	for (const bad of [
		verdict(reply, true),
		{
			kind: "check",
			judgment: {
				outcome: "MET",
				summary: "OK",
				example: quote(reply),
				evidence: [{ kind: "observed", statement: "OK", quotes: [quote(own)] }],
			},
		},
	]) {
		const rejected = await run(questions, { comment: discussion }, (call) =>
			call.name === "judge" ? bad : undefined,
		);
		assert.equal(rejected.branches[0]?.ok, false);
	}
});
await test("check each document problem against the body and preserve cross-section reasons", async () => {
	const body = page("text", "We picked A.");
	const reason = {
		...page("text", "B costs more."),
		from: 2,
		to: 2,
		receipt: "second",
		id: "next",
	};
	const title = page("item/title", "Decision");
	const document = [title, body, reason];
	const pass = await run(decisions, { text: document }, (call) =>
		call.name === "judge" ? verdict(body) : undefined,
	);
	assert.equal(pass.outcome, "MET");
	assert.deepEqual(pass.calls.at(-1)?.focus, document.map(quote));
	for (const bad of [verdict(title), verdict(title, true)]) {
		const invalid = await run(decisions, { text: document }, (call) =>
			call.name === "judge" ? bad : undefined,
		);
		assert.equal(invalid.branches[0]?.ok, false);
	}
	const lost = await run(decisions, { text: document }, (call) => {
		if (call.name === "excerpt" && call.pages[0] === reason) {
			throw failure;
		}
	});
	assert.equal(lost.outcome, "partial");
	const direct = await run(decisions, { text: [body] });
	assert.equal(direct.calls.length, 1);
});
// The server refuses a result when a section that the practice needs was not read whole.
await test("open and unknown issues need no model after the whole read, closed outcomes cite the body or discussion", async () => {
	for (const [state, expected] of [
		["OPEN", "DOES_NOT_APPLY"],
		["UNKNOWN", "COULD_NOT_DETERMINE"],
	] as const) {
		const open = [page("state", state)];
		const result = await run(issue, { text: open });
		assert.equal(result.outcome, expected);
		assert.equal(result.calls.length, 0);
		assert.ok(result.reads.includes("comment"));
		const unread = await run(issue, { text: open, comment: "withheld" });
		assert.equal(unread.outcome, "partial");
	}
	const state = page("state", "CLOSED");
	const body = page("text", "[x] restore");
	const later = page("issue:342:body", "Correction. The fix was reverted.");
	const sources = { text: [state, body], comment: [later] };
	for (const evidence of [state, body, later]) {
		const result = await run(issue, sources, (call) =>
			call.name === "judge" ? verdict(evidence) : undefined,
		);
		assert.equal(result.branches[0]?.ok, evidence !== state);
		assert.deepEqual(result.calls.at(-1)?.pages, [state, body, later]);
	}
});

const reviewer = {
	serverId: "first-server",
	teamId: "private-team",
	subject: "native-reviewer",
	time: "2026-01-01T00:00:00Z",
};
function attributed(member: string, values: Record<string, unknown>, writer?: Page["writer"]) {
	return fields(member, values).map((part) => ({ ...part, ...(writer && { writer }) }));
}
const approved = {
	writer: reviewer,
	byAuthor: false,
	state: "APPROVED",
	submittedAt: "2026-01-01T00:00:00Z",
	bot: false,
};
const request = { ...approved, state: "CHANGES_REQUESTED", submittedAt: "2026-01-02T00:00:00Z" };
const laterApproval = { ...approved, submittedAt: "2026-01-02T10:00:00Z" };
const history = (rows: readonly (Record<string, unknown> & { writer?: Page["writer"] })[]) =>
	rows.flatMap(({ writer, ...row }, index) =>
		attributed(`r:${index}`, { dismissed: false, ...row }, writer),
	);
const merged = fields("", {
	state: "MERGED",
	mergedAt: "2026-01-03T00:00:00Z",
	mergedByAuthor: false,
});
const thread = (id: string, resolved: boolean, createdAt: string, resolvedAt?: string) => ({
	comment: fields(`note:${id}`, {
		thread: id,
		createdAt,
		byAuthor: true,
		body: "Please check",
	}),
	thread: fields(id, { resolved, ...(resolvedAt !== undefined && { resolvedAt }) }),
});
await test("approval uses reviewer identity, ordering, ties, withdrawals and incomplete history without a model", async () => {
	for (const [rows, expected] of [
		[[approved], "MET"],
		[[request, approved], "NOT_MET"],
		[[request, { ...approved, writer: { ...reviewer, subject: "other" } }], "NOT_MET"],
		[[{ ...approved, writer: undefined }], "COULD_NOT_DETERMINE"],
		[[request, { ...laterApproval, writer: { ...reviewer, serverId: "other" } }], "NOT_MET"],
		[[request, { ...laterApproval, writer: { ...reviewer, teamId: "other" } }], "NOT_MET"],
		[[laterApproval, request], "MET"],
		[[approved, { ...request, submittedAt: approved.submittedAt }], "COULD_NOT_DETERMINE"],
		[[{ ...approved, dismissed: true }], "COULD_NOT_DETERMINE"],
		[[{ ...approved, submittedAt: "2026-01-03T00:00:00Z" }], "COULD_NOT_DETERMINE"],
		[[{ ...approved, submittedAt: "2026-01-04T00:00:00Z" }], "NOT_MET"],
		[[{ ...approved, bot: true }], "NOT_MET"],
		[[{ ...approved, byAuthor: true }], "NOT_MET"],
		[[{ ...approved, byAuthor: undefined }], "COULD_NOT_DETERMINE"],
		[[{ ...approved, bot: "unknown" }], "partial"],
	] as const) {
		const result = await run(approval, { text: merged, review: history(rows) });
		assert.equal(result.outcome, expected, JSON.stringify(rows));
		assert.equal(result.calls.length, 0);
	}
	const incomplete = await run(approval, { text: merged, review: "withheld" });
	assert.equal(incomplete.outcome, "partial");
	const split = await run(approval, { text: merged, review: history([request, approved]) });
	assert.equal(split.outcome, "NOT_MET");
	for (const [mergedByAuthor, says] of [
		[true, /^The author merged/u],
		[false, /^The change merged/u],
		["unknown", /^The change merged/u],
	] as const) {
		const mergeInfo = fields("", {
			state: "MERGED",
			mergedAt: "2026-01-03T00:00:00Z",
			mergedByAuthor,
		});
		const { value } = await run(approval, { text: mergeInfo, review: [] });
		assert.ok(value?.kind === "check");
		assert.match(value.judgment.summary, says);
	}
});
await test("a change that has not merged needs no model after the whole read", async () => {
	for (const [check, needed] of [
		[approval, ["text", "review"]],
		[threads, ["text", "review", "comment", "thread"]],
	] as const) {
		const open = [page("state", "OPEN")];
		const result = await run(check, { text: open });
		assert.equal(result.outcome, "DOES_NOT_APPLY");
		assert.equal(result.calls.length, 0);
		assert.deepEqual([...new Set(result.reads)], needed);
		const unread = await run(check, { text: open, review: "withheld" });
		assert.equal(unread.outcome, "partial");
	}
});
await test("review gates join inline replies, holds, later approvals and waivers by time and reviewer", async () => {
	const reviews = history([request, laterApproval]);
	const threadsAtMerge = [
		thread("1", false, approved.submittedAt),
		thread("2", true, "2026-01-04T00:00:00Z", "2026-01-05T00:00:00Z"),
		thread("3", true, approved.submittedAt, "2026-01-03T00:00:00Z"),
	];
	const inline = attributed(
		"inline",
		{
			thread: "1",
			body: "Hold this",
			createdAt: request.submittedAt,
		},
		reviewer,
	);
	const waiver = attributed(
		"general",
		{
			body: "I withdraw my hold",
			createdAt: "2026-01-02T21:00:00Z",
		},
		reviewer,
	);
	const answer = attributed(
		"answer",
		{
			body: "Done",
			byAuthor: true,
			createdAt: "2026-01-02T21:30:00Z",
		},
		{ ...reviewer, subject: "native-author" },
	);
	const result = await run(threads, {
		review: reviews,
		text: merged,
		comment: [...threadsAtMerge.flatMap((one) => one.comment), ...inline, ...waiver, ...answer],
		thread: threadsAtMerge.flatMap((one) => one.thread),
	});
	assert.equal(result.calls.length, 5);
	const prompts = result.calls.map((call) => call.prompt).join("\n");
	assert.match(prompts, /"status":"open"/u);
	assert.match(prompts, /"status":"unknown"/u);
	assert.match(prompts, /"laterApproval":1/u);
	assert.doesNotMatch(prompts, /native-reviewer|native-author|private-team|first-server/u);
	assert.match(prompts, /"author":"1".*"author":"1".*"author":"2"/u);
	for (const call of result.calls) {
		assert.ok([...inline, ...waiver].every((p) => call.pages.includes(p)));
	}
	const malformed = await run(threads, {
		review: reviews,
		text: fields("", { state: "MERGED", mergedAt: "2026-01-02" }),
	});
	assert.equal(malformed.outcome, "COULD_NOT_DETERMINE");
});

await test("group split declarations by source, line and name and retain authors and preview hosts", async () => {
	const view = page("A.swift", "+ struct ViewA:\n+ View {");
	const host = page("B.swift", "+ HStack { ViewA() }");
	const candidate = { name: "ViewA", quotes: [quote(view)] };
	const result = await run(
		preview,
		{ changed_file: [view, host, page("notes", "none")] },
		(call) => {
			if (call.name === "find") {
				return call.pages[0] === view
					? [candidate, candidate, { ...candidate, name: "ViewB" }]
					: [];
			}
			return verdict(view);
		},
	);
	const checks = result.calls.filter((call) => call.name === "judge");
	assert.equal(checks.length, 2);
	assert.deepEqual(checks[0]?.focus, [quote(view)]);
	assert.ok(checks[0].pages.includes(host));
	assert.equal(result.outcome, "MET");
	const none = await run(preview, { changed_file: [page("notes", "no Swift")] });
	assert.equal(none.outcome, "DOES_NOT_APPLY");
	assert.equal(none.calls.length, 0);
});
await test("a failed view discovery blocks a pass but preserves a separate confirmed finding", async () => {
	const source = page("A.swift", "+ struct A: View {");
	const other = page("B.swift", "+ struct B: View {");
	for (const problem of [false, true]) {
		const result = await run(preview, { changed_file: [source, other] }, (call) => {
			if (call.name === "find" && call.pages[0] === other) {
				throw failure;
			}
			if (call.name === "find") {
				return [{ name: "A", quotes: [quote(source)] }];
			}
			return verdict(source, problem);
		});
		assert.equal(result.outcome, problem ? "NOT_MET" : "partial");
	}
});
await test("refute traces separately and keep the original problem when another part fails", async () => {
	const source = page("A.ts", "+ render(input)\n+ save(input)");
	const other = page("B.ts", "+ unrelated()");
	const trace = {
		statement: "The operation uses outside input.",
		severity: "MAJOR",
		quotes: [quote(source)],
	};
	for (const problem of [false, true]) {
		const result = await run(input, { changed_file: [source, other] }, (call) => {
			if (call.name === "find" && call.pages[0] === other) {
				throw failure;
			}
			if (call.name === "find") {
				return [trace, { ...trace, statement: "A second trace." }];
			}
			return verdict(source, problem && call.prompt.includes("A second trace."));
		});
		assert.equal(result.calls.filter((call) => call.name === "refute").length, 2);
		assert.equal(result.outcome, problem ? "NOT_MET" : "partial");
		if (result.value?.kind === "check" && result.value.judgment.outcome === "NOT_MET") {
			assert.equal(result.value.judgment.findings[0].statement, "A second trace.");
			assert.equal(result.value.judgment.findings[0].severity, "MAJOR");
		}
	}
});
await test("safe, uncertain and absent input traces have different results", async () => {
	const source = page("A.ts", "+ save(input)");
	const trace = { statement: "An input reaches save.", severity: "MINOR", quotes: [quote(source)] };
	for (const outcome of ["MET", "COULD_NOT_DETERMINE", "DOES_NOT_APPLY"]) {
		const result = await run(input, { changed_file: [source] }, (call) => {
			if (call.name === "find") {
				return outcome === "DOES_NOT_APPLY" ? [] : [trace];
			}
			if (outcome === "COULD_NOT_DETERMINE") {
				return {
					kind: "check",
					judgment: {
						outcome,
						summary: "Unknown",
						question: "Is it external?",
						settledBy: "Trace",
						evidence: [{ kind: "observed", statement: "Input", quotes: trace.quotes }],
					},
				};
			}
			return verdict(source);
		});
		assert.equal(result.outcome, outcome);
	}
});

function line(pages: Page[]) {
	const first = pages[0];
	assert.ok(first);
	return { ...first, text: first.text.split("\n")[0] ?? "", to: first.from };
}
const changePractice = {
	...target,
	practice: { ...target.practice, required: ["changed_file"] },
} satisfies Target;
await test("large changes split by file and hunk without dropping problems or hiding a failed part", async () => {
	const body = "+ a changed statement\n".repeat(3200);
	const files = [
		page("a.java", body),
		page("b.java", body),
		page("c.java", `@@ -1 +1 @@\n${body}@@ -2 +2 @@\n${body}`),
	];
	const result = await run(
		standard,
		{ changed_file: files },
		({ pages }) => verdict(line(pages), true),
		[changePractice],
	);
	assert.ok(result.calls.length >= 3);
	assert.equal(
		result.calls
			.flatMap((c) => c.pages)
			.map((p) => p.text)
			.join("\n")
			.replaceAll("\n", ""),
		files
			.map((p) => p.text)
			.join("")
			.replaceAll("\n", ""),
	);
	assert.ok(result.value?.kind === "check" && result.value.judgment.outcome === "NOT_MET");
	assert.equal(result.value.judgment.findings.length, result.calls.length);
	const gap = await run(
		standard,
		{ changed_file: files },
		({ pages }) => {
			if (pages[0]?.path === "a.java") {
				throw failure;
			}
			return verdict(line(pages));
		},
		[changePractice],
	);
	assert.equal(gap.outcome, "partial");
});
