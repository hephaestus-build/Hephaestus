import { describe, expect, it } from "vitest";

import type { AskedCriterion, RecordedCheck, WorkEvidence, WorkFinding } from "@/api/types.gen";

import { furtherEvidence, subjectGroups } from "./subject-groups";

const AT = new Date("2026-12-01T10:00:00Z");

const check = (
	id: string,
	fields: Partial<RecordedCheck> & Pick<RecordedCheck, "status">,
): RecordedCheck => ({
	id,
	partType: "comment",
	partKey: "1",
	fromPerson: false,
	recordedAt: AT,
	people: [],
	evidence: [],
	disputes: [],
	...fields,
});

const question = (key: string, checks: RecordedCheck[], interpreted = true): AskedCriterion => ({
	key,
	question: key,
	form: "RUBRIC",
	options: [
		{
			key: "low",
			label: "Low",
			description: "",
			interpretation: interpreted ? "NOT_MET" : undefined,
		},
		{
			key: "mid",
			label: "Mid",
			description: "",
			interpretation: interpreted ? "PARTLY_MET" : undefined,
		},
		{
			key: "high",
			label: "High",
			description: "",
			interpretation: interpreted ? "MET" : undefined,
		},
	],
	complete: true,
	checks,
	notChecked: [],
});

const quote = (text: string, place: Partial<WorkEvidence> = {}): WorkEvidence => ({
	kind: "LOCATION",
	ofReviewedWork: true,
	quoteErased: false,
	partType: "comment",
	partKey: "1",
	open: true,
	quote: text,
	...place,
});

const finding = (state: WorkFinding["state"], explains: string[]): WorkFinding => ({
	id: "f",
	versionId: "f-1",
	kind: "NEGATIVE",
	severity: "MINOR",
	quoteHidden: false,
	state,
	statement: "A claim.",
	basis: [],
	learning: [],
	explains,
	evidence: [],
	disputes: [],
});

const high = (id: string, fields: Partial<RecordedCheck> = {}) =>
	check(id, { status: "ANSWERED", optionKey: "high", ...fields });

const stateOf = (checks: RecordedCheck[], findings: WorkFinding[] = [], interpreted = true) =>
	subjectGroups({ criteria: [question("q", checks, interpreted)], findings })[0]?.state;

describe("subjectGroups", () => {
	it("asks for a look at a status that this build does not name", () => {
		expect(stateOf([check("a", { status: "POSTPONED" })])).toBe("TO_LOOK_AT");
	});

	it("puts the Checks of two questions about one part into one group, in the order of the record", () => {
		const groups = subjectGroups({
			criteria: [
				question("first", [high("a1"), high("a2", { partKey: "2" })]),
				question("second", [high("b2", { partKey: "2" }), high("b1")]),
			],
			findings: [],
		});
		expect(
			groups.map(({ partKey, asked }) => [partKey, asked.map((one) => one.check.id)]),
		).toStrictEqual([
			["1", ["a1", "b1"]],
			["2", ["a2", "b2"]],
		]);
	});

	it("keeps the same key of two parts of different types apart, and the work as a whole in its own group", () => {
		const groups = subjectGroups({
			criteria: [
				question("q", [
					high("a"),
					high("b", { partType: "changed_file" }),
					high("c", { partType: undefined, partKey: undefined }),
					high("d", { partType: undefined, partKey: undefined }),
				]),
			],
			findings: [],
		});
		expect(groups.map(({ asked }) => asked.length)).toStrictEqual([1, 1, 2]);
	});

	it("names the words of the subject once, and leaves every other place to its Check", () => {
		const line = quote("const a = 1;", { partType: "changed_file", partKey: "a.ts", startLine: 4 });
		const search: WorkEvidence = {
			kind: "SEARCH",
			ofReviewedWork: true,
			quoteErased: false,
			open: true,
			partType: "comment",
			partKey: "1",
		};
		const first = high("a", { evidence: [quote("Fix this."), line] });
		const second = high("b", { evidence: [quote("Fix this."), search] });
		const [group] = subjectGroups({
			criteria: [question("first", [first]), question("second", [second])],
			findings: [],
		});
		expect(group?.own.map((evidence) => evidence.quote)).toStrictEqual(["Fix this."]);
		expect(furtherEvidence(first)).toStrictEqual([line]);
		expect(furtherEvidence(second)).toStrictEqual([search]);
	});

	it("takes a quote without a key as the words of the subject, and never one of another part", () => {
		const other = quote("Another comment.", { partKey: "2" });
		const keyless = quote("This comment.", { partKey: undefined });
		const one = high("a", { evidence: [other, keyless] });
		expect(subjectGroups({ criteria: [question("q", [one])], findings: [] })[0]?.own).toStrictEqual(
			[keyless],
		);
		expect(furtherEvidence(one)).toStrictEqual([other]);
	});

	it("gives the work as a whole no words of its own", () => {
		const whole = high("a", {
			partType: undefined,
			partKey: undefined,
			evidence: [quote("The description.", { partType: undefined, partKey: undefined })],
		});
		expect(
			subjectGroups({ criteria: [question("q", [whole])], findings: [] })[0]?.own,
		).toStrictEqual([]);
		expect(furtherEvidence(whole)).toHaveLength(1);
	});

	it("folds a subject as expected only when every answer meets the expectation", () => {
		expect(stateOf([high("a")])).toBe("AS_EXPECTED");
		expect(stateOf([high("a"), check("b", { status: "NOT_APPLICABLE" })])).toBe("AS_EXPECTED");
		expect(stateOf([check("a", { status: "NOT_APPLICABLE" })])).toBe("DOES_NOT_APPLY");
	});

	it("does not call an answer without an interpretation expected", () => {
		expect(stateOf([high("a")], [], false)).toBe("ANSWERED");
		expect(
			subjectGroups({
				criteria: [question("judged", [high("a")]), question("plain", [high("b")], false)],
				findings: [],
			})[0]?.state,
		).toBe("ANSWERED");
	});

	it.each([
		[
			"an answer that does not meet the expectation",
			check("a", { status: "ANSWERED", optionKey: "low" }),
		],
		["an answer that partly meets it", check("a", { status: "ANSWERED", optionKey: "mid" })],
		["a question that could not be determined", check("a", { status: "INCONCLUSIVE" })],
		["an answer that a person gave", high("a", { fromPerson: true })],
		[
			"a dispute, also a decided one",
			high("a", {
				disputes: [{ id: "d", about: "ANSWER", own: false, createdAt: AT, decision: "STANDS" }],
			}),
		],
	])("opens a subject with %s", (_, one) => {
		expect(stateOf([high("b"), one])).toBe("TO_LOOK_AT");
	});

	it("opens a question that applied in the review before and no longer does", () => {
		const gone = (before: RecordedCheck["before"]) =>
			stateOf([check("a", { status: "NOT_APPLICABLE", before })]);
		expect(gone({ status: "ANSWERED", optionKey: "high" })).toBe("TO_LOOK_AT");
		expect(gone({ status: "INCONCLUSIVE" })).toBe("TO_LOOK_AT");
		// As in the review before: no news.
		expect(gone({ status: "NOT_APPLICABLE" })).toBe("DOES_NOT_APPLY");
		// Only "does not apply" is news by this rule. An answer that got better folds as every other one.
		expect(stateOf([high("a", { before: { status: "ANSWERED", optionKey: "low" } })])).toBe(
			"AS_EXPECTED",
		);
	});

	it("opens a subject with an active Finding, and not with one that ended", () => {
		expect(stateOf([high("a")], [finding("ACTIVE", ["a"])])).toBe("TO_LOOK_AT");
		expect(stateOf([high("a")], [finding("WITHDRAWN", ["a"])])).toBe("AS_EXPECTED");
		expect(stateOf([high("a")], [finding("ACTIVE", ["other"])])).toBe("AS_EXPECTED");
	});

	it("does not take the option of an earlier answer for a question that no longer applies", () => {
		expect(stateOf([check("a", { status: "NOT_APPLICABLE", optionKey: "low" })])).toBe(
			"DOES_NOT_APPLY",
		);
	});
});
