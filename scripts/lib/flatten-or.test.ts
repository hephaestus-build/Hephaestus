import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { test } from "node:test";

import { flattenOr } from "./flatten-or.ts";

void test("a row comparison prints the same before and after a dump and restore", () => {
	const stored =
		"CHECK (((((a = 1) AND (b = 2)) OR ((a = 3) AND (b = 4))) OR ((a = 5) AND (b = 6))))";
	const restored =
		"CHECK ((((a = 1) AND (b = 2)) OR ((a = 3) AND (b = 4)) OR ((a = 5) AND (b = 6))))";
	assert.equal(flattenOr(stored), flattenOr(restored));
	assert.equal(flattenOr(restored), restored);
});

void test("an OR folds at each depth and on each side of another OR", () => {
	assert.equal(flattenOr("(((a OR b) OR c) OR d)"), "(a OR b OR c OR d)");
	assert.equal(flattenOr("((NOT a) OR ((b OR c) OR d))"), "((NOT a) OR b OR c OR d)");
	assert.equal(flattenOr("WHEN ((x AND ((a OR b) OR c)))"), "WHEN ((x AND (a OR b OR c)))");
});

void test("a grouping that changes the meaning still prints differently", () => {
	for (const definition of [
		"((a OR b) AND c)",
		"(a OR (b AND c))",
		"((NOT (a OR b)) OR c)",
		"(f(a OR b) OR c)",
		"((a OR b) IS TRUE)",
		"CHECK ((a OR b))",
	]) {
		assert.equal(flattenOr(definition), definition);
	}
	assert.notEqual(flattenOr("((a OR b) AND c)"), flattenOr("(a OR (b AND c))"));
});

void test("quoted text keeps its parentheses and its OR", () => {
	for (const definition of [
		"((a = '(x OR y) OR z') OR b)",
		"((a = 'it''s (') OR b)",
		`(("odd ) OR name" = 1) OR b)`,
	]) {
		assert.equal(flattenOr(definition), definition);
	}
});

void test("an unbalanced definition is an error", () => {
	assert.throws(() => flattenOr("(a OR b"), /does not close/u);
	assert.throws(() => flattenOr("a OR b)"), /did not open/u);
});

/** Definitions of the schema in pairs of lines: as PostgreSQL 18 prints them, then after pg_upgrade to 19. */
const printed = readFileSync(new URL("flatten-or.fixture.txt", import.meta.url), "utf8")
	.trimEnd()
	.split("\n");
const pairs = printed.flatMap((stored, at) =>
	at % 2 === 0 ? [{ stored, restored: printed[at + 1] ?? "" }] : [],
);
const named = (name: string) => pairs.filter(({ stored }) => stored.includes(`|${name}`));
const checks = named("ck_");
const triggers = named("trg_");

void test("each definition that pg_upgrade printed differently is equal", () => {
	assert.equal(checks.length, 3);
	assert.equal(triggers.length, 2);
	for (const { stored, restored } of pairs) {
		assert.notEqual(stored, restored);
		assert.equal(flattenOr(stored), flattenOr(restored));
	}
});

/** Each row: what changed, the definitions, the printed text, and the text in its place. */
const changes = [
	[
		"a grouping with AND",
		checks,
		"((proof_reason)::text = 'AWAITING_READERS'::text)) OR (((visibility_class)::text = 'WORKSPACE'::text)",
		"(((proof_reason)::text = 'AWAITING_READERS'::text) OR ((visibility_class)::text = 'WORKSPACE'::text))",
	],
	[
		"a grouping with NOT",
		named("trg_feedback_changed"),
		"(NOT account_export_feedback_state_visible(new.state)) OR ((old.body IS DISTINCT FROM new.body) OR ",
		"(NOT (account_export_feedback_state_visible(new.state) OR (old.body IS DISTINCT FROM new.body))) OR (",
	],
	[
		"a removed branch of a check",
		checks,
		" OR (((visibility_class)::text = 'WORKSPACE'::text) AND ((proof_state)::text = 'PROVEN'::text) AND ((proof_reason)::text = 'PUBLIC_ON_PROVIDER'::text))",
		"",
	],
	["a removed branch of a trigger", triggers, "(old.body IS DISTINCT FROM new.body) OR ", ""],
	[
		"a swapped column of a check",
		checks,
		"(proof_state)::text = 'PENDING'",
		"(proof_reason)::text = 'PENDING'",
	],
	["a swapped column of a trigger", triggers, "FROM new.body", "FROM new.state"],
] as const;

for (const [change, definitions, from, to] of changes) {
	void test(`${change} is a difference`, () => {
		assert.ok(definitions.length > 0);
		for (const { stored, restored } of definitions) {
			assert.ok(restored.includes(from), restored);
			assert.notEqual(flattenOr(stored), flattenOr(restored.replace(from, to)));
		}
	});
}
