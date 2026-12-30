import { expect, it } from "vitest";
import type { RunEvent } from "@/api/types.gen";
import { readCoverage, stepRecord } from "./run-evidence";
import { runHistory, runReason } from "./run-history";
import { interval, practiceState, workflowGraph, comparePractices } from "./workflow-graph";
import { comparison } from "./WorkflowPage";

it("orders failures, current work and unmet practices before the rest", () => {
	const rows = [
		{ name: "n/a", id: "5", outcome: "DOES_NOT_APPLY" },
		{ name: "yes", id: "4", outcome: "MET" },
		{ name: "no", id: "3", outcome: "NOT_MET" },
		{ id: "2", name: "active", span: { start: 10, state: "running" } },
		{ id: "1", name: "lost", span: { start: 0, state: "failed" } },
	] as const;
	expect([...rows].sort(comparePractices).map((item) => item.id)).toStrictEqual([
		"1",
		"2",
		"3",
		"4",
		"5",
	]);
});
it("places parallel work on one axis and refuses reversed dates", () => {
	const axis = { start: 5, end: 25 };
	expect(interval({ start: 10, end: 15, state: "finished" }, axis)).toStrictEqual({
		left: "25%",
		width: "25%",
	});
	expect(interval({ start: 10, state: "running" }, axis)).toStrictEqual({
		left: "25%",
		width: "75%",
	});
	expect(interval({ start: 15, end: 10, state: "finished" }, axis)).toBeUndefined();
});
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
it("compares both answers to the expected one and distinguishes an absent answer", () => {
	const test = { id: "test", title: "Sample", expected: "MET" } as const;
	const right = { outcome: "MET" } as const;
	const wrong = { outcome: "NOT_MET" } as const;
	expect(comparison({ ...test, before: right, after: wrong })).toBe("Now wrong");
	expect(comparison({ ...test, before: right, after: right })).toBe("Still right");
	expect(comparison({ ...test, before: wrong, after: wrong })).toBe("Still wrong");
	expect(comparison({ ...test, before: wrong })).toBe("Comparison unavailable");
});

it("takes the practice status from its recorded result even when a read finished first", () => {
	const read = { start: 5, end: 7, state: "finished" };
	expect(practiceState("open", read)).toBe("running");
	expect(practiceState("open", { ...read, state: "failed" })).toBe("running");
	expect(practiceState("unchecked", read)).toBe("failed");
	expect(practiceState("result")).toBe("finished");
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
		{ outcomes: [{ ...target, state: "result", verdict: "NOT_MET" }] },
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
	expect(gap.practices[0]).toMatchObject({
		reason: "The answer did not meet the requirements.",
		stages: [],
	});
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
