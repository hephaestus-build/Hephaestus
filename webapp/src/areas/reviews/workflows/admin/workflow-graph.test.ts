import { expect, it } from "vitest";
import type { RunDetail, RunEvent, RunFailure } from "@/api/types.gen";
import {
	blockedBy,
	questionText,
	readCoverage,
	sourceName,
	stepRecord,
} from "@/domain/reviews/run-evidence";
import { runReason } from "@/domain/reviews/run-state";
import { practiceState, runHistory } from "./run-history";
import { workflowGraph } from "./workflow-graph";

it("reads coverage when the request path identifies the run and practice", () => {
	const read = [{ source: "scripts/check.ts", from: 1, to: 24, revision: "abc" }];
	const coverage = [{ read, receipts: [] }];
	expect(
		readCoverage(JSON.stringify({ coverage, missing: null, evidence: null }), "r", "t"),
	).toStrictEqual(coverage);
	expect(readCoverage(JSON.stringify({ coverage, run: "r" }), "r", "t")).toBeUndefined();
});
it("rejects malformed or unrelated evidence", () => {
	const value = JSON.stringify({ run: "r", target: "t", coverage: [{ read: [], receipts: [] }] });
	expect(readCoverage(value, "r", "t")).toHaveLength(1);
	expect(readCoverage(value, "other", "t")).toBeUndefined();
	expect(readCoverage(value, "r", "other")).toBeUndefined();
	expect(readCoverage("{", "r", "t")).toBeUndefined();
	expect(readCoverage("{}", "r", "t")).toBeUndefined();
});
it("rejects a published step with no source location", () => {
	expect(
		workflowGraph.safeParse({
			name: "Read",
			inputs: [],
			sequence: [{ id: "a", label: "Read", body: [], kind: "read" }],
		}).success,
	).toBe(false);
});
const graph = (node: object) => ({ name: "Review comments", inputs: [], sequence: [node] });
it("reads a check with its questions and who answers them, and refuses one with no question", () => {
	const check = { line: 4, id: "comments", label: "Read each comment", body: [], kind: "check" };
	const asked = { ...check, criteria: ["comment-clarity"], by: "MODEL", secondLook: true };
	expect(workflowGraph.parse(graph(asked)).sequence).toStrictEqual([asked]);
	expect(workflowGraph.safeParse(graph({ ...asked, criteria: [] })).success).toBe(false);
	expect(workflowGraph.safeParse(graph({ ...asked, by: "PERSON" })).success).toBe(false);
	expect(workflowGraph.safeParse(graph(check)).success).toBe(false);
});
it("takes the practice status from its recorded result even when a read finished first", () => {
	const read = { start: 5, end: 7, state: "finished" };
	expect(practiceState("open", read)).toBe("running");
	expect(practiceState("open", { ...read, state: "failed" })).toBe("running");
	expect(practiceState("unchecked", read)).toBe("failed");
	expect(practiceState("check")).toBe("finished");
	expect(practiceState("unchecked")).toBe("failed");
	expect(practiceState("open")).toBeUndefined();
});

it("describes rejected answers without assuming a field or quoting private text", () => {
	expect(runReason("INVALID_FIELD")).toBe("A field in the answer did not meet the requirements.");
	expect(runReason("INVALID_READ")).toBe("The read request was invalid.");
	expect(runReason("INVALID_JSON")).toBe("The answer could not be read as JSON.");
	expect(runReason("TOO_LONG")).toBe("The answer exceeded its length limit.");
});

it("keeps refused turns, empty searches and named gaps on the read that reported them", () => {
	const query = { op: "search", scope: "repository", mode: "literal", pattern: "save" };
	const turns = [
		{ instructions: "Search first", read: query },
		{ instructions: "Explain", answer: "{}", rejected: { field: "summary", reason: "Missing" } },
	];
	const read = {
		query,
		status: "partial",
		matches: 0,
		omitted: [{ source: "large.ts", reason: "RESOURCE_LIMIT" }],
		pages: [],
	};
	const packet = {
		kind: "agent",
		prompt: "Test",
		input: { evidence: [read] },
		turns,
		output: null,
	};
	expect(stepRecord(JSON.stringify(packet))).toMatchObject({ kind: "agent", turns, reads: [read] });
	expect(stepRecord(JSON.stringify({ ...packet, turns: [{ instructions: 12 }] }))).toBeUndefined();
});

it("does not explain a result with the failure of one part or name steps by their identifier", () => {
	const at = new Date("2026-03-21T08:20:00Z");
	const event = (rest: Partial<RunEvent>): RunEvent => ({
		position: 1,
		kind: "progress",
		path: [],
		ids: [],
		sourcePath: [],
		attempts: [],
		at,
		...rest,
	});
	const path = ["targets", "1", "mine"];
	const events = [
		event({ kind: "expected", path: ["targets", "1"], ids: ["mine"] }),
		event({ node: "targets", path: ["targets", "1"], state: "running" }),
		event({ kind: "expected", path: [...path, "parts", "1"], ids: ["1", "2"] }),
		event({
			node: "checkPart",
			operation: "agent",
			path: [...path, "parts", "1", "2", "checkPart", "1"],
			state: "failed",
			reason: "BAD_QUOTE",
		}),
		event({
			node: "parts",
			path: [...path, "parts", "1"],
			state: "finished",
			counts: { expected: 2, finished: 1, failed: 1 },
		}),
	];
	const run = {
		run: "run",
		kind: "review",
		reviewId: "review",
		state: "finished",
		queuedAt: at,
		lastProgressAt: at,
		position: 5,
		attempts: 1,
	};
	const target = { target: "mine", run: "run", practiceId: 1, practiceVersionId: 1 };
	const nodes = [
		{
			kind: "each" as const,
			id: "targets",
			label: "targets",
			body: [{ kind: "agent" as const, id: "checkPart", label: "checkPart", body: [] }],
		},
	];
	const settled = runHistory(
		run,
		{ outcomes: [{ ...target, state: "check", verdict: "NOT_MET" }] },
		events,
		[],
	);
	expect(settled.practices[0]).toMatchObject({ parts: 2, unanswered: 1, reason: undefined });
	expect(settled.steps.size).toBe(0);
	const gap = runHistory(
		run,
		{ outcomes: [{ ...target, state: "partial", reason: "INVALID_ANSWER" }] },
		events,
		nodes,
	);
	expect(gap.practices[0]?.reason).toBe("The answer did not meet the requirements.");
});

it("joins the reads of one source and keeps an incomplete end", () => {
	const page = { source: "a", revision: "1", from: 1, to: 1, path: "a.ts", text: "a" };
	const part = (status: string, cursor?: string) => ({
		query: { op: "source", scope: "change", cursor },
		status,
		omitted: [],
		pages: [page],
	});
	const record = (status: string) =>
		stepRecord(
			JSON.stringify({
				kind: "agent",
				input: { evidence: [part("partial"), part(status, "45")] },
			}),
		);
	expect(record("complete")).toMatchObject({
		reads: [{ status: "complete", pages: [page, page] }],
	});
	expect(record("partial")).toMatchObject({ reads: [{ status: "partial" }] });
});

it("names each read and each source in the words of the page", () => {
	expect(questionText({ op: "source", scope: "change" })).toBe("Changed files");
	expect(questionText({ op: "source", scope: "tests" })).toBe("Read tests");
	expect(
		questionText({ op: "search", scope: "record", mode: "issueReference", pattern: "#12" }),
	).toBe("Search for an issue reference in the title, description and source branch");
	expect(questionText({ op: "search", scope: "repository", pattern: "save", glob: "src/**" })).toBe(
		"Search for “save” in src/**",
	);
	expect(questionText({ op: "search", scope: "repository", pattern: "save" })).toBe(
		"Search for “save” in repository",
	);
	expect(questionText({ op: "range", path: "a.ts", from: 3, to: 9 })).toBe("Read a.ts · Lines 3–9");
	expect(questionText({ op: "references", symbol: "save" })).toBe("Find uses of save");
	expect(questionText({ op: "history", path: "a.ts" })).toBe("Read the history of a.ts");
	expect(questionText({ op: "list", root: "src" })).toBe("List files in src");
	expect(questionText({ op: "diff", base: "main" })).toBe("Read changes since main");
	expect(sourceName("item/record.json")).toBe("Pull request details");
	expect(sourceName("item/description.md")).toBe("Description");
	expect(sourceName("src/a.ts")).toBe("src/a.ts");
});

it("keeps a record that is not JSON as a log, and a read as its receipt and pages", () => {
	expect(stepRecord("fetch failed after 3 tries")).toStrictEqual({
		kind: "log",
		text: "fetch failed after 3 tries",
	});
	const query = { op: "range", path: "README.md", from: 3, to: 9 };
	const receipt = { query, status: "complete", matches: 1 };
	const page = { source: "s", revision: "r", from: 3, to: 9, path: "README.md", text: "Install" };
	expect(
		stepRecord(JSON.stringify({ kind: "read", input: query, output: { receipt, pages: [page] } })),
	).toMatchObject({ kind: "read", receipt, pages: [page] });
});

it("gives a quote the file of the page that holds it, and a search the count that the answer proved", () => {
	const search = { op: "search", scope: "repository", pattern: "save" };
	const page = { source: "s", revision: "r", from: 10, to: 30, path: "src/a.ts", text: "save()" };
	const packet = {
		kind: "agent",
		input: {
			evidence: [
				{ query: { op: "source", scope: "change" }, status: "complete", pages: [page] },
				{ query: search, status: "complete", pages: [] },
			],
		},
		output: {
			kind: "check",
			judgment: {
				summary: "One case is missing.",
				outcome: "NOT_MET",
				problems: [
					{
						quotes: [
							{ source: "s", revision: "r", from: 12, to: 14, quote: "save()" },
							{ source: "s", revision: "r", from: 28, to: 31, quote: "end" },
						],
						search: { query: search, status: "complete", matches: 3 },
					},
				],
			},
		},
	};
	const record = stepRecord(JSON.stringify(packet));
	expect(record).toMatchObject({
		kind: "agent",
		complete: true,
		answer: { outcome: "NOT_MET" },
		quotes: [{ quote: "save()", path: "src/a.ts", diff: true }, { quote: "end" }],
		reads: [{ query: { op: "source" } }, { query: search, matches: 3 }],
	});
	// The second quote ends after the page, so no page holds it.
	expect(record).not.toMatchObject({ quotes: [{}, { path: "src/a.ts" }] });
});

const detail = (rest: Partial<RunDetail>): RunDetail => ({ state: "available", ...rest });
const failed = (rest: Partial<RunFailure>) =>
	detail({ failure: { reason: "INVALID_ANSWER", ...rest } });
const sourceRead = (scope: string, status: string) =>
	detail({
		value: JSON.stringify({
			kind: "read",
			input: { op: "source", scope },
			output: { receipt: { query: { op: "source", scope }, status } },
		}),
	});
it("says what stopped a step from its failure, or from its last read", () => {
	expect(blockedBy(undefined, true)).toBeUndefined();
	expect(blockedBy({ state: "expired" }, true)).toBeUndefined();
	expect(blockedBy(failed({ field: "query" }), false)).toBe(
		"The answer contained an invalid read request.",
	);
	expect(blockedBy(failed({ answer: JSON.stringify({ judgment: "met" }) }), false)).toBe(
		"The answer gave the judgment as text instead of an object.",
	);
	const answer = JSON.stringify({ outcome: "NOT_MET", checks: [{ severity: "MAJOR" }, {}] });
	expect(blockedBy(failed({ answer, field: "checks.1.severity" }), false)).toBe(
		"The answer had no severity.",
	);
	// The first check has a severity, so the answer explains nothing.
	expect(blockedBy(failed({ answer, field: "checks.0.severity" }), false)).toBeUndefined();
	expect(blockedBy(failed({ answer: "not JSON" }), false)).toBeUndefined();
	expect(blockedBy(sourceRead("issues", "unsupported"), true)).toBe(
		"Closing issues can’t be read yet.",
	);
	expect(blockedBy(sourceRead("discussion", "partial"), true)).toBe(
		"The discussion could not be read in full.",
	);
	expect(blockedBy(sourceRead("commits", "unavailable"), true)).toBe(
		"The commits could not be read.",
	);
	expect(blockedBy(sourceRead("repository", "unavailable"), true)).toBe(
		"The repository could not be read in full.",
	);
	// A gap in another source has no sentence of its own.
	expect(blockedBy(sourceRead("change", "partial"), true)).toBeNull();
	expect(blockedBy(sourceRead("discussion", "complete"), true)).toBeUndefined();
	expect(blockedBy(sourceRead("discussion", "withheld"), true)).toBeUndefined();
	// A read before the last one did not stop the step.
	expect(blockedBy(sourceRead("discussion", "partial"), false)).toBeUndefined();
});
