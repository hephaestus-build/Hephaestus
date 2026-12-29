import assert from "node:assert/strict";
import { test } from "node:test";
import { createWork } from "../../lib/work.ts";
import { documentRecordSchema } from "./records.ts";

const metadata = {
	id: "9223372036854775807",
	sourceId: "9007199254740993",
	title: "Deploy safely",
	collection: "Engineering",
	collectionSlug: "engineering",
	slug: "deploy-safely",
	createdBy: "Sam",
	createdByAccountId: "9007199254740993",
	updatedBy: null,
	updatedByAccountId: null,
	archived: false,
};

void test("document records preserve native metadata and bigint ids", () => {
	assert.deepEqual(documentRecordSchema.parse(metadata), metadata);
	assert.equal(documentRecordSchema.safeParse({ ...metadata, id: 1 }).success, false);
	assert.equal(
		documentRecordSchema.safeParse({ ...metadata, createdByAccountId: 1 }).success,
		false,
	);
});

void test("the docs kit gives each captured line its evidence", async () => {
	let body: string | null = null;
	const document = createWork(
		"docs.document",
		"Deploy safely",
		{},
		{
			primary: null,
			item: metadata,
			diff: null,
			markChange: () => undefined,
			mark: () => undefined,
			record: async () => (body === null ? null : { path: "context/document.md", text: body }),
			file: async () => null,
			grep: async () => [],
			parts: async () => [],
		},
	).as("docs.document");
	assert.equal(await document.body(), null);
	body = "# Release\nRun the checks first.";
	const lines = await document.body();
	assert.deepEqual(lines?.[1]?.evidence, {
		path: "context/document.md",
		line: 2,

		quote: "Run the checks first.",
	});
});
