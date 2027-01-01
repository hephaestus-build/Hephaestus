import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";
import { URL } from "node:url";
import { compile } from "@earendil-works/pi-schema";
import {
	readSchemas,
	readResults,
	validators,
	type ReadInput,
	type ReadName,
} from "#src/contract/work.ts";

void test("the server and all callers use the same generated input schemas", () => {
	const file = new URL(
		"../../server/application/src/main/resources/contracts/work-reads.json",
		import.meta.url,
	);
	assert.equal(
		readFileSync(file, "utf8"),
		`${JSON.stringify(
			{ inputs: readSchemas, page: readResults.find, open: readResults.open },
			null,
			"\t",
		)}\n`,
	);
});

const part = { item: "item:42", part: "minutes" };
const calls = {
	find: { kind: "meeting", filter: "" },
	open: { ...part, member: "03", version: "published" },
	search: { ...part, text: "name", cursor: "next" },
	follow: { ...part, relation: "attendees", incoming: true },
} satisfies { [Name in ReadName]: ReadInput<Name> };

for (const name of ["find", "open", "search", "follow"] as const) {
	const { check } = validators[name];
	const input = calls[name];
	void test(`${name} accepts new vocabulary without giving the caller authority`, () => {
		assert.ok(check(input));
		assert.ok(!check({}));
		for (const key of [
			"principal",
			"audience",
			"run",
			"connection",
			"workspace",
			"versionPolicy",
		]) {
			assert.ok(!check({ ...input, [key]: "other" }));
		}
	});
}

void test("refuse blank names, large filters, invalid cursors and coerced booleans", () => {
	assert.ok(validators.open.check({ ...part, cursor: "next" }));
	assert.ok(!validators.open.check({ ...part, part: " " }));
	assert.ok(!validators.find.check({ ...calls.find, filter: "x".repeat(1025) }));
	assert.ok(!validators.search.check({ ...calls.search, cursor: 3 }));
	assert.ok(!validators.follow.check({ ...calls.follow, incoming: "true" }));
});

void test("the results distinguish an unknown name from a verified empty selection", () => {
	const missed = { state: "gap", reason: "unsupported", field: "part", valid: ["minutes"] };
	for (const result of Object.values(readResults)) {
		assert.ok(compile(result).check(missed));
	}
	const empty = { state: "candidates", items: [], completeAt: "agenda-1" };
	assert.ok(compile(readResults.find).check(empty));
	assert.ok(!compile(readResults.open).check(empty));
	assert.ok(!compile(readResults.open).check({ state: "opened", content: [] }));
});

void test("follow distinguishes the destination from the places that refer to it", () => {
	const { check } = compile(readResults.follow);
	const item = {
		item: "item:42",
		kind: "issue",
		common: "issue",
		instructions: "",
		filterHelp: "",
		parts: {},
		relations: {},
		part: "description",
		place: "title",
	};
	const page = (sourcePlaces?: unknown) => ({
		state: "candidates",
		items: [sourcePlaces === undefined ? item : { ...item, sourcePlaces }],
	});
	assert.ok(check(page()));
	assert.ok(check(page(["introduction", "summary"])));
	assert.ok(!check(page(["introduction", 42])));
});
