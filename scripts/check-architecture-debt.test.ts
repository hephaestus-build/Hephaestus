import assert from "node:assert/strict";
import { test } from "node:test";

import { baselineCount, DEBT_MARKER, isDebt, leanness } from "./check-architecture-debt.ts";

function check(source: string, base?: string) {
	const [result] = baselineCount("calls.txt", `${DEBT_MARKER}\n${source}`, base);
	assert.ok(result);
	return result;
}

void test("counts exclude reasons even when a reason contains a count or another separator", () => {
	const result = check(
		"# comment\n\na -> b x3 | two sites plus a third x9\nc#field | API contract | v2",
	);
	assert.equal(result.total, 4);
	assert.deepEqual(result.problems, []);
});

void test("a new list requires a reason on every entry, including an uncounted one", () => {
	const result = check("first | explained\nsecond\nthird x2 |   \n# comment");
	assert.equal(result.problems.length, 2);
	assert.match(result.problems[0] ?? "", /calls\.txt:3: second/u);
	assert.match(result.problems[1] ?? "", /calls\.txt:4: third/u);
});

void test("deleting debt cannot pay for an unexplained new key or a higher count", () => {
	const base = `${DEBT_MARKER}\nremoved x8\nkept x1`;
	assert.equal(check("added\nkept x2", base).problems.length, 2);
	assert.deepEqual(
		check("added | required for intake\nkept x2 | two consumers", base).problems,
		[],
	);
});

void test("unchanged, reduced and removed legacy entries need no new reason", () => {
	const base = "kept\nlower x3\nremoved";
	assert.deepEqual(check("lower x2\nkept", base), { baseline: "calls", total: 3, problems: [] });
	assert.deepEqual(check("", base).problems, []);
});

void test("a prior reason does not cover an increase on a line that drops it", () => {
	const base = `${DEBT_MARKER}\nreader x2 | previous reason`;
	assert.equal(check("reader x3", base).problems.length, 1);
	assert.deepEqual(check("reader x3 | the third caller also holds the lock", base).problems, []);
	assert.deepEqual(check("reader x2 | clearer wording", base).problems, []);
});

void test("duplicate keys cannot hide an increase", () => {
	assert.throws(() => check("a x2\na x1 | second copy", "a x1"), /duplicate entry/u);
});

void test("the marker selects the list and cannot be removed to hide growth", () => {
	const base = `${DEBT_MARKER}\nFirst x1`;
	assert.equal(isDebt(base), true);
	assert.equal(isDebt("# an allowlist with reasons\nentry"), false);
	assert.throws(() => baselineCount("calls.txt", "First x2", base), /restore the first line/u);
	assert.deepEqual(baselineCount("allow.txt", "Entry", "Old entry"), []);
});

void test("the core counts its provider and kind branches, and every mapped table once", () => {
	const core = [
		'@Table(name = "item") class Item {}',
		String.raw`@Table(name = "\"user\"") class User {}`,
		"switch (provider) { case GITHUB -> a(); case IntegrationKind.SLACK -> b(); }",
		'if (kind == Kind.ISSUE || "scm.issue".equals(k) || p.equals(Provider.GITLAB)) {}',
		"// case GITHUB in a comment does not count",
	].join("\n");
	const adapter =
		'@Table(name = "item") @JoinTable(name = "item_label") class A { boolean b = kind == GITHUB; }';
	assert.deepEqual(
		leanness([
			{ relative: "practices/Core.java", source: core },
			{ relative: "integration/core/Kernel.java", source: "if (x == GITHUB) {}" },
			{ relative: "integration/scm/Adapter.java", source: adapter },
			{ relative: String.raw`integration\slack\Adapter.java`, source: adapter },
		]),
		{ tables: 3, coreProviderBranches: 6 },
	);
});
