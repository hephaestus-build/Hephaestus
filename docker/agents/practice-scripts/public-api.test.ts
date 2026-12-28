import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { test } from "node:test";

import { z } from "zod";

import * as board from "./kits/board/index.ts";
import * as chat from "./kits/chat/index.ts";
import * as docs from "./kits/docs/index.ts";
import * as scm from "./kits/scm/api.ts";
import * as api from "./lib/api.ts";

void test("the author API has exactly the five supported import entries", () => {
	const manifest: unknown = JSON.parse(
		readFileSync(new URL("package.json", import.meta.url), "utf8"),
	);
	const { exports: entries } = z
		.object({ exports: z.record(z.string(), z.string()) })
		.parse(manifest);
	assert.deepEqual(Object.keys(entries).toSorted(), [".", "./board", "./chat", "./docs", "./scm"]);
});

void test("the author entry points export functions, not model helpers or record schemas", () => {
	assert.deepEqual(Object.keys(api).toSorted(), ["UnratedError", "defineWorkflow", "listWithin"]);
	assert.deepEqual(Object.keys(chat), ["chat"]);
	assert.deepEqual(Object.keys(docs), ["docs"]);
	assert.deepEqual(Object.keys(board), ["board"]);
	assert.deepEqual(Object.keys(scm).toSorted(), [
		"branchIssueReferences",
		"checkableItems",
		"dated",
		"isTestPath",
		"issueReferences",
		"issueShape",
		"languageOf",
		"later",
		"scm",
		"subIssueRollup",
	]);
});

void test("the author can separate links to other repositories from local issue URLs", () => {
	const links = scm.issueReferences(
		"Closes group/docs#3 https://git.example/group/app/-/issues/5",
		{
			repository_full_name: "group/app",
			pr_url: "https://git.example/group/app/-/merge_requests/8",
		},
	);
	assert.deepEqual(links.elsewhere, [{ reference: "group/docs#3", closing: true }]);
	assert.deepEqual(links.urls, [5]);
});
