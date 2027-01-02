import { expect, it } from "vitest";
import type { RunEvent } from "@/api/types.gen";
import { practiceState, runHistory } from "./run-history";

it("takes the practice status from its recorded result even when a read finished first", () => {
	const read = { start: 5, end: 7, state: "finished" };
	expect(practiceState("open", read)).toBe("running");
	expect(practiceState("open", { ...read, state: "failed" })).toBe("running");
	expect(practiceState("unchecked", read)).toBe("failed");
	expect(practiceState("check")).toBe("finished");
	expect(practiceState("unchecked")).toBe("failed");
	expect(practiceState("open")).toBeUndefined();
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
