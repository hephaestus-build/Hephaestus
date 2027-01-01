import assert from "node:assert/strict";
import { test } from "node:test";
import {
	admission,
	start,
	query,
	answers,
	verifyQuotes,
	read,
	pinnedRead,
} from "#src/platform/runtime/schema.ts";

export const pin = {
	work: "work",
	revision: "revision",
	asOf: "2026-01-01T00:00:00Z",
	manifest: { id: "m", digest: "m" },
};
export const target = {
	id: "a",
	practice: {
		key: "p",
		version: "1",
		name: "P",
		text: "Look.",
		whatCountsHere: "",
		required: [],
	},
	about: { kind: "work" },
	problems: [],
};
export const assignment = {
	run: "r",
	review: "rv",
	version: { id: "v", digest: "a".repeat(64), workflow: "w" },
	targets: [target],
	pin,
	roles: { id: "roles", digest: "d" },
	dependencies: [],
	cause: { source: "event", id: "e1", at: "2026-01-01T00:00:00.000Z" },
	mode: "official",
};
void test("reject ambiguous identity, mixed trials and traversal before reads", () => {
	assert.ok(start.safeParse(assignment).success);
	for (const bad of [
		{ targets: [] },
		{ targets: [target, target] },
		{ mode: "trial" },
		{ trial: {} },
		{ workspace: "2" },
		{ cause: { source: "event", id: "", at: "2026-01-01T00:00:00.000Z" } },
	]) {
		assert.equal(start.safeParse({ ...assignment, ...bad }).success, false);
	}
	assert.ok(query.safeParse({ op: "open", item: "work", partType: "plan.field" }).success);
	const members = { op: "search", item: "work", partType: "changed_file" };
	assert.ok(query.safeParse({ ...members, text: "" }).success);
	for (const bad of [
		{ op: "open", item: "work", partType: " " },
		{ op: "open", item: "work", part: "text" },
		{ op: "open", item: "work", partType: "comment", member: "1" },
		{ op: "open", item: "work", partType: "x".repeat(1025) },
		{ op: "find", filter: "" },
		{ op: "follow", item: "work", relation: "" },
		{ op: "open", item: "work", partType: "text", pin },
		members,
		{ ...members, text: "x".repeat(1025) },
	]) {
		assert.equal(query.safeParse(bad).success, false);
	}
});
void test("preserve successful siblings and expose duplicate, malformed and forgotten answers", () => {
	const branch = { ok: true, id: "a", value: { kind: "unchecked", reason: "WITHHELD" } };
	assert.deepEqual(
		answers(
			["a", "b", "c", "d", "e"],
			[
				branch,
				{ ...branch, id: "b" },
				{ id: "b" },
				{ id: "c", ok: true, value: {} },
				{ id: "x" },
				{ id: "e", ok: false, reason: "TIME_LIMIT" },
			],
		),
		[
			branch.value,
			{ kind: "unchecked", reason: "DUPLICATE_RESULT" },
			{ kind: "unchecked", reason: "INVALID_ANSWER" },
			{ kind: "unchecked", reason: "NO_RESULT" },
			{ kind: "unchecked", reason: "TIME_LIMIT" },
		],
	);
});
void test("a real quote on the wrong side of a revision or outside its lines is refused", () => {
	const quote = { source: "s", revision: "old", from: 2, to: 2, quote: "keep indent" };
	const page = {
		source: "s",
		revision: "old",
		from: 2,
		id: "a",
		receipt: "r",
		path: "a.ts",
		partType: "changed_file",
		partKey: "a.ts",
		version: "old",
		text: "  keep indent\nother",
		plain: "",
		to: 3,
	};
	const receipt = {
		pin,
		id: "r",
		query: { op: "open", item: "work", partType: "changed_file" },
		scope: "changed_file",
		status: "complete",
		omitted: [],
		matches: 1,
		total: 1,
		scanned: 1,
	};
	const evidence = read.parse({ receipt, pages: [page] });
	assert.ok(verifyQuotes([quote], [evidence]));
	for (const bad of [
		{ revision: "new" },
		{ from: 3, to: 3 },
		{ quote: "other" },
		{ quote: "keep  indent" },
	]) {
		assert.equal(verifyQuotes([{ ...quote, ...bad }], [evidence]), false);
	}
	assert.equal(
		read.safeParse({ receipt: { ...receipt, cursor: "more" }, pages: [] }).success,
		false,
	);
});
void test("an admission must identify the same target without disclosing recipients", () => {
	const value = {
		kind: "official",
		closure: { ...assignment, target: "a", kind: "check", id: "check" },
	};
	const schema = admission("official", "rv", "r", "a");
	assert.equal(schema.safeParse(value).success, true);
	for (const change of [{ target: "b" }, { readers: [] }, { id: undefined }]) {
		assert.equal(
			schema.safeParse({ ...value, closure: { ...value.closure, ...change } }).success,
			false,
		);
	}
	assert.equal(
		schema.safeParse({ kind: "trial", report: { id: "a", digest: "d" } }).success,
		false,
	);
});
void test("only a complete candidate list can substantiate an empty search", () => {
	const receipt = {
		pin,
		id: "r",
		query: { op: "search", item: pin.work, partType: "file", text: "init" },
		scope: "file",
		status: "complete",
		omitted: [],
		matches: 0,
		total: 1,
		scanned: 1,
	};
	const schema = pinnedRead("search");
	const empty = { state: "candidates", items: [], completeAt: pin.revision };
	const result = { receipt, pages: [], result: empty };
	assert.ok(schema.safeParse(result).success);
	for (const invalid of [
		{ ...empty, completeAt: undefined },
		{ ...empty, cursor: "next" },
		{ ...empty, gap: "incomplete" },
		{ state: "gap", reason: "refused" },
	]) {
		assert.equal(schema.safeParse({ ...result, result: invalid }).success, false);
	}
	assert.equal(schema.safeParse({ ...result, receipt: { ...receipt, matches: 1 } }).success, false);
});

void test("an unresolved reference cannot establish that no work is linked", () => {
	const follow = pinnedRead("follow");
	const receipt = {
		pin,
		id: "r",
		query: { op: "follow", item: pin.work, relation: "links" },
		scope: "links",
		status: "partial",
		omitted: [{ reason: "INCOMPLETE" }],
		matches: 0,
		total: null,
		scanned: 0,
	};
	const result = { state: "candidates", items: [], gap: "unresolved" };
	assert.ok(follow.safeParse({ receipt, result, pages: [] }).success);
	assert.ok(
		!follow.safeParse({
			receipt: { ...receipt, status: "complete", omitted: [], total: 0 },
			result: { ...result, completeAt: pin.revision },
			pages: [],
		}).success,
	);
});
