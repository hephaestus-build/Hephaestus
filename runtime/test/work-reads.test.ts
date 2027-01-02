import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";
import { URL } from "node:url";
import { compile } from "@earendil-works/pi-schema";
import { readText } from "#src/context/queries/reads.ts";
import { workTools } from "#src/mentoring/sessions/session/reads.ts";
import {
	readSchemas,
	readResults,
	validators,
	type ReadInput,
	type ReadName,
	type ReadResult,
} from "#src/reviews/workflows/contract/work.ts";

void test("the server and all callers use the same generated input schemas", () => {
	const file = new URL(
		"../../server/application/src/main/resources/contracts/work-reads.json",
		import.meta.url,
	);
	assert.equal(
		readFileSync(file, "utf8"),
		`${JSON.stringify(
			{
				inputs: readSchemas,
				page: readResults.find,
				open: readResults.open,
				history: readResults.history,
			},
			null,
			"\t",
		)}\n`,
	);
});

const part = { item: "item:42", partType: "notebook.minute" };
const calls = {
	find: { kind: "meeting", filter: "" },
	open: { ...part, partKey: "03", version: "published" },
	search: { ...part, text: "name", cursor: "next" },
	follow: { ...part, relation: "attendees", incoming: true },
	history: { ...part, partKey: "03", after: "2026-01-01T10:00:00Z" },
} satisfies { [Name in ReadName]: ReadInput<Name> };

for (const name of ["find", "open", "search", "follow", "history"] as const) {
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
	assert.ok(!validators.open.check({ ...part, partType: " " }));
	assert.ok(!validators.find.check({ ...calls.find, filter: "x".repeat(1025) }));
	assert.ok(!validators.search.check({ ...calls.search, cursor: 3 }));
	assert.ok(!validators.follow.check({ ...calls.follow, incoming: "true" }));
});

void test("an open names the item alone, a field, a location, the picture or the saved versions", () => {
	const { check } = validators.open;
	assert.ok(check({ item: "item:42" }));
	assert.ok(check({ item: "item:42", field: "title" }));
	assert.ok(check({ item: "item:42", versions: true }));
	assert.ok(check({ ...part, partKey: "03", field: "state" }));
	assert.ok(check({ ...part, partKey: "03", as: "picture" }));
	assert.ok(!check({ ...part, partKey: "03", as: "text" }));
	for (const location of [
		{ side: "NEW", startLine: 3, endLine: 4 },
		{ quote: "agreed", quoteBefore: "We ", quoteAfter: " on" },
		{ x: 10, y: 20.5, width: 300, height: 0 },
		{ row: 2, column: 1 },
	]) {
		assert.ok(check({ ...part, partKey: "03", location }));
	}
	for (const location of [
		{ side: "new", startLine: 3, endLine: 4 },
		{ side: "NEW", startLine: 0, endLine: 4 },
		{ quote: " " },
		{ x: 10, y: 20, width: -1, height: 2 },
		{ row: 1.5, column: 1 },
		{ line: 3 },
	]) {
		assert.ok(!check({ ...part, partKey: "03", location }));
	}
	// Only an open reads a field, a location, a picture or the versions.
	assert.ok(!validators.search.check({ ...calls.search, field: "title" }));
	assert.ok(!validators.follow.check({ ...calls.follow, location: { row: 1, column: 1 } }));
});

void test("the results distinguish an unknown name from a verified empty selection", () => {
	const missed = {
		state: "gap",
		reason: "unsupported",
		field: "partType",
		valid: ["notebook.minute"],
	};
	for (const result of Object.values(readResults)) {
		assert.ok(compile(result).check(missed));
	}
	const empty = { state: "candidates", items: [], completeAt: "agenda-1" };
	assert.ok(compile(readResults.find).check(empty));
	assert.ok(!compile(readResults.open).check(empty));
	assert.ok(!compile(readResults.open).check({ state: "opened", content: [] }));
});

void test("follow distinguishes the destination from the parts that state the relation", () => {
	const { check } = compile(readResults.follow);
	const item = {
		item: "item:42",
		kind: "issue",
		common: "issue",
		instructions: "",
		filterHelp: "",
		partTypes: {},
		relations: {},
	};
	const page = (from?: unknown, fields?: unknown) => ({
		state: "candidates",
		items: [
			{
				...item,
				...(from === undefined ? {} : { from }),
				...(fields === undefined ? {} : { fields }),
			},
		],
	});
	assert.ok(check(page()));
	assert.ok(check(page([{ partType: "comment", partKey: "7" }], { state: "open" })));
	assert.ok(!check(page(["comment:7"])));
	assert.ok(!check(page([{ partType: "comment" }])));
	assert.ok(!check(page(undefined, { state: 1 })));
});

void test("people can cite a named item and passage while the next read keeps the exact reference", () => {
	const item = {
		item: "item:42",
		title: "Retry requests",
		nativeKey: "#18",
		link: "https://example.test/pulls/18",
		kind: "pull_request",
		common: "pull_request",
		version: "head",
		instructions: "",
		filterHelp: "",
		partTypes: { changed_file: "One file with its change" },
		relations: {},
	};
	const source = {
		partType: "changed_file",
		partKey: "src/retry.ts",
		location: { side: "NEW" as const, startLine: 18, endLine: 18 },
	};
	const passage = {
		partType: "changed_file",
		partKey: "src/retry.ts",
		version: "head",
		format: "code" as const,
		content: "maxAttempts = 3",
	};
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
		assert.ok(!check({ state: "candidates", items: [{ ...item, partKey: 2 }] }));
		assert.ok(!check({ state: "candidates", items: [{ ...item, place: "retry.ts" }] }));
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

void test("the item answer carries fields, people, counts and versions, and a part what the tool says of it", () => {
	const { check } = compile(readResults.open);
	const person = { serverId: "7", subject: "u1", name: "Ada" };
	const result = {
		state: "opened",
		item: "item:42",
		kind: "pull_request",
		common: "pull_request",
		instructions: "",
		filterHelp: "",
		partTypes: { comment: "A comment" },
		relations: {},
		version: "head",
		evidence: "receipt",
		fields: { title: "Retry requests", state: "open" },
		people: [{ role: "author", ...person, accountId: "12" }],
		counts: { comment: 2 },
		versions: [{ id: "v2", time: "2026-01-01T10:00:00Z", name: "Draft", author: person }],
		content: [
			{
				partType: "comment",
				partKey: "c1",
				version: "3",
				format: "text",
				content: "Why three?",
				fields: { thread: "t1", resolved: "false" },
				writer: { ...person, time: "2026-01-01T10:00:00Z" },
				parent: { partType: "comment", partKey: "c0" },
				about: {
					part: { partType: "changed_file", partKey: "src/retry.ts" },
					location: { side: "NEW", startLine: 18, endLine: 18 },
					version: "base..old",
				},
				aboutNow: { part: { partType: "changed_file", partKey: "src/retry.ts" } },
			},
			{ partType: "text", partKey: "text", version: "head", format: "text", content: "Retries" },
		],
	} satisfies ReadResult<"open">;
	assert.ok(check(result));
	// "Not asked" is an absent list. "None" is an empty list.
	assert.ok(check({ ...result, versions: [] }));
	assert.ok(!check({ ...result, versions: null }));
	assert.ok(!check({ ...result, counts: { comment: 1.5 } }));
	assert.ok(!check({ ...result, content: [{ ...result.content[0], format: "frame" }] }));
	assert.ok(!check({ ...result, content: [{ ...result.content[0], author: {} }] }));
	assert.deepEqual(JSON.parse(readText(result)), {
		...result,
		people: [{ role: "author", name: "Ada" }],
		versions: [{ ...result.versions[0], author: { name: "Ada" } }],
		content: [
			{ ...result.content[0], writer: { name: "Ada", time: "2026-01-01T10:00:00Z" } },
			result.content[1],
		],
	});
});

void test("the mentor receives only the displayed writer on a work read", () => {
	const open = workTools(async () => assert.fail()).find((tool) => tool.name === "open");
	assert.ok(open);
	assert.deepEqual(open.callers, ["model"]);
	assert.equal(open.structuredOutputSchema, undefined);
	const displayed = { time: "2026-01-01T10:00:00Z", name: "Ada" };
	const writer = {
		...displayed,
		serverId: "private-server",
		subject: "native-user",
		teamId: "private-team",
		accountId: "own-account",
	};
	const result = {
		state: "opened",
		...part,
		partKey: "03",
		version: "v1",
		kind: "meeting",
		common: "meeting",
		instructions: "",
		filterHelp: "",
		partTypes: {},
		relations: {},
		evidence: "receipt",
		content: [
			{
				partType: "notebook.minute",
				partKey: "03",
				version: "first",
				format: "text",
				content: "Opening remarks",
				writer,
			},
		],
	} satisfies ReadResult<"open">;
	assert.deepEqual(JSON.parse(readText(result)), {
		...result,
		content: [{ ...result.content[0], writer: displayed }],
	});
});

void test("the mentor reads who did what, without the IDs of the people and never as a whole list", () => {
	const ada = { serverId: "7", subject: "u1", name: "Ada" };
	const event = {
		event: "ready_for_review",
		label: "Marked ready for review",
		version: "head",
		recorded: "2026-01-01T10:00:01Z",
		changes: [{ field: "draft", side: "old" as const, value: "true" }],
	} satisfies Extract<ReadResult<"history">, { state: "events" }>["events"][number];
	const result = {
		state: "events",
		item: "item:42",
		since: "2026-01-01T00:00:00Z",
		events: [
			{
				...event,
				by: ada,
				onBehalfOf: { ...ada, accountId: "12" },
				changes: [{ field: "assignee", side: "new", person: ada }],
			},
			event,
		],
		gap: "incomplete",
	} satisfies ReadResult<"history">;
	const { check } = compile(readResults.history);
	assert.ok(check(result));
	assert.ok(!check({ ...result, gap: undefined }));
	assert.ok(
		!check({ ...result, events: [{ ...event, changes: [{ field: "draft", side: "both" }] }] }),
	);
	const name = { name: "Ada" };
	assert.deepEqual(JSON.parse(readText(result)), {
		...result,
		events: [
			{
				...event,
				by: name,
				onBehalfOf: name,
				changes: [{ field: "assignee", side: "new", person: name }],
			},
			event,
		],
	});
});
