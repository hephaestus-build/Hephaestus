import assert from "node:assert/strict";
import { test } from "node:test";
import { createWork } from "../../lib/work.ts";
import { fileRecordSchema, repositoryRecordSchema } from "./records.ts";

void test("SCM records preserve bigint ids and pinned Git identities", () => {
	const repository = {
		repositoryId: "9223372036854775807",
		providerId: "9007199254740993",
		commitId: "a".repeat(64),
	};
	const captured = createWork(
		"scm.repository",
		"Service",
		{},
		{
			item: {},
			primary: { path: "context/item.json", text: JSON.stringify(repository) },
			diff: null,
			mark: (path) => assert.equal(path, "context/item.json"),
			markChange: () => assert.fail("Repository metadata is not a diff."),
			file: async () => null,
			grep: async () => [],
			parts: async () => [],
			record: async () => null,
		},
	);
	const { evidence, by, ...record } = captured.as("scm.repository").record;
	assert.deepEqual(record, repository);
	assert.equal(by, undefined);
	assert.equal(evidence.path, "context/item.json");
	assert.equal(
		repositoryRecordSchema.safeParse({ ...repository, commitId: "main" }).success,
		false,
	);
	const file = { ...repository, path: "src/a.ts", blobId: "b".repeat(40) };
	assert.deepEqual(fileRecordSchema.parse(file), file);
	for (const changed of [
		{ ...file, repositoryId: 1 },
		{ ...file, blobId: "branch" },
		{ ...file, cause: {} },
	]) {
		assert.equal(fileRecordSchema.safeParse(changed).success, false);
	}
});
