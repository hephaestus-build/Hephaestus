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
	type ReadResult,
} from "#src/reviews/workflows/contract/work.ts";
import { readText } from "#src/context/queries/reads.ts";
import { workTools } from "#src/mentoring/sessions/session/reads.ts";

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

void test("people can cite a named item and passage while the next read keeps the exact reference", () => {
	const item = {
		item: "item:42",
		title: "Retry requests",
		nativeKey: "#18",
		link: "https://example.test/pulls/18",
		kind: "pull_request",
		common: "change",
		part: "change",
		version: "head",
		instructions: "",
		filterHelp: "",
		parts: {},
		relations: {},
	};
	const source = { place: "opaque", placeName: "retry.ts, line 18" };
	const passage = { ...source, kind: "code" as const, content: "maxAttempts = 3" };
	const result = {
		...item,
		state: "opened",
		evidence: "receipt",
		content: [passage],
	} satisfies ReadResult<"open">;
	assert.ok(compile(readResults.open).check(result));
	assert.deepEqual(JSON.parse(readText(result)), result);
	for (const name of ["find", "search", "follow"] as const) {
		const candidates = {
			state: "candidates",
			items: [{ ...item, ...source }],
		} satisfies ReadResult<typeof name>;
		const { check } = compile(readResults[name]);
		assert.ok(check(candidates));
		assert.deepEqual(JSON.parse(readText(candidates)), candidates);
		assert.ok(!check({ state: "candidates", items: [{ ...item, placeName: 2 }] }));
	}
	assert.ok(!compile(readResults.open).check({ ...result, title: [] }));
});

void test("find names the text the provider could not search even when it found no items", () => {
	const { check } = compile(readResults.find);
	const notSearched = ["Figma comments", "Text inside Figma frames"];
	for (const result of [
		{ state: "gap", reason: "incomplete", notSearched },
		{ state: "candidates", items: [], gap: "incomplete", notSearched },
	] as const) {
		assert.ok(check(result));
		assert.deepEqual(JSON.parse(readText(result)), result);
		assert.ok(!check({ ...result, notSearched: [42] }));
		assert.ok(!check({ ...result, notSearched: [" "] }));
		assert.ok(!check({ ...result, notSearched: ["x".repeat(1025)] }));
	}
});

void test("the mentor receives only the displayed byline on a work read", () => {
	const open = workTools(async () => assert.fail()).find((tool) => tool.name === "open");
	assert.ok(open);
	assert.deepEqual(open.callers, ["model"]);
	assert.equal(open.structuredOutputSchema, undefined);
	const displayed = { time: "2026-01-01T10:00:00Z", version: "first" };
	const byline = {
		...displayed,
		serverId: "private-server",
		subject: "native-user",
		teamId: "private-team",
		accountId: "own-account",
	};
	const result = {
		state: "opened",
		...part,
		member: "03",
		version: "v1",
		kind: "meeting",
		common: "meeting",
		instructions: "",
		filterHelp: "",
		parts: {},
		relations: {},
		evidence: "receipt",
		content: [{ place: "03:body", kind: "text", content: "Opening remarks", byline }],
	} satisfies ReadResult<"open">;
	assert.deepEqual(JSON.parse(readText(result)), {
		...result,
		content: [{ ...result.content[0], byline: displayed }],
	});
});
