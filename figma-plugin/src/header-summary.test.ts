import assert from "node:assert/strict";
import { test } from "node:test";

import { headerSummary } from "./review-view.ts";

const row = { included: true, headers: { row: true, column: false } };
const column = { included: true, headers: { row: false, column: true } };
const both = { included: true, headers: { row: true, column: true } };
const neither = { included: true, headers: { row: false, column: false } };

await test("the collapsed preview names the headers in the included table", () => {
	assert.equal(headerSummary([]), "");
	assert.equal(headerSummary([neither]), "");
	assert.equal(headerSummary([row]), "The first row holds headers.");
	assert.equal(headerSummary([column]), "The first column holds headers.");
	assert.equal(headerSummary([both]), "The first row and column hold headers.");
});

await test("the header count ignores excluded tables and other items", () => {
	const excluded = { ...both, included: false };
	assert.equal(headerSummary([excluded, neither]), "");
	assert.equal(headerSummary([excluded, row, { included: true }]), "The first row holds headers.");
	assert.equal(headerSummary([both, neither, neither, excluded]), "1 of 3 tables has headers.");
	assert.equal(headerSummary([row, column, neither]), "2 of 3 tables have headers.");
});
