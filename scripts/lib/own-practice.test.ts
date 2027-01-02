import assert from "node:assert/strict";

import { test } from "node:test";

import { reviewOnlyAgainst } from "./own-practice.ts";

const of = (key: string) => ({
	practice: { key, name: key, summary: "s", page: "p" },
	itemKind: "pull_request",
	events: ["opened"],
});

void test("a repeated setup keeps the Workflow of a practice and turns every other Workflow off", async () => {
	const writes: string[] = [];
	await reviewOnlyAgainst(
		async (method, path, body) => {
			if (path === "/w/workflows") {
				return [{ key: "shipped" }, { key: "kept", madeFrom: "kept" }];
			}
			if (method === "GET") {
				return { revision: 1 };
			}
			writes.push(`${method} ${path} ${method === "PATCH" ? JSON.stringify(body) : ""}`.trim());
			return {};
		},
		"/w",
		[of("kept"), of("new")],
	);
	assert.deepEqual(writes, [
		'PATCH /w/workflows/shipped {"on":false}',
		'PATCH /w/workflows/kept {"on":false}',
		'PATCH /w/workflows/kept {"on":true,"events":["opened"]}',
		"POST /w/learning/entries",
		"POST /w/learning/entries/new/draft/publish",
		"PUT /w/workflows/from-practices/new",
		'PATCH /w/workflows/new {"on":true,"events":["opened"]}',
	]);
});
