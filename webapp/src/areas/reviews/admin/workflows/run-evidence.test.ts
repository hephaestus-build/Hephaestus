import { describe, expect, it } from "vitest";

import type { RunDetail } from "@/api/types.gen";

import { blockedBy, readCoverage } from "./run-evidence";

const blocked = (rest: Partial<RunDetail>, lastRead = true) =>
	blockedBy({ state: "available", ...rest }, lastRead);

const lastRead = (scope: string, status: string) => ({
	value: JSON.stringify({
		kind: "read",
		input: { op: "source", scope },
		output: { receipt: { query: { op: "source", scope }, status }, pages: [] },
	}),
});

const failure = (answer: string, field?: string) => ({
	failure: { reason: "INVALID", answer, field },
});

describe("why a run is blocked", () => {
	it.each([
		["issues", "unsupported", "Closing issues can’t be read yet."],
		["discussion", "partial", "The discussion could not be read in full."],
		["repository", "unavailable", "The repository could not be read in full."],
	])("names the source that was not read: %s", (scope, status, sentence) => {
		expect(blocked(lastRead(scope, status))).toBe(sentence);
	});

	it("blames no source for a read that ended whole, was withheld, or was not the last one", () => {
		expect(blocked(lastRead("discussion", "complete"))).toBeUndefined();
		expect(blocked(lastRead("discussion", "withheld"))).toBeUndefined();
		expect(blocked(lastRead("discussion", "partial"), false)).toBeUndefined();
		expect(blocked(lastRead("change", "partial"))).toBeNull();
		expect(blockedBy(undefined, true)).toBeUndefined();
	});

	it("says what was wrong with a refused answer", () => {
		expect(blocked(failure("", "query"))).toBe("The answer contained an invalid read request.");
		expect(blocked(failure(JSON.stringify({ judgment: "met" })))).toBe(
			"The answer gave the judgment as text instead of an object.",
		);
		expect(
			blocked(
				failure(
					JSON.stringify({ outcome: "NOT_MET", observations: [{}] }),
					"observations.0.severity",
				),
			),
		).toBe("The answer had no severity.");
		expect(blocked(failure("not json"))).toBeUndefined();
	});
});

describe("the coverage of one read", () => {
	const report = { target: "t", run: "r", coverage: [] };

	it("is that of the asked run and target only", () => {
		expect(readCoverage(JSON.stringify(report), "r", "t")).toStrictEqual([]);
		expect(readCoverage(JSON.stringify(report), "other", "t")).toBeUndefined();
		expect(readCoverage("{}", "r", "t")).toBeUndefined();
		expect(readCoverage("cut off", "r", "t")).toBeUndefined();
	});
});
