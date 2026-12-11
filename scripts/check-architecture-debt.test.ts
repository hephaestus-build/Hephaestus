import assert from "node:assert/strict";
import { test } from "node:test";

import {
	baselineCount,
	DEBT_MARKER,
	isDebt,
	leanness,
	problems,
	total,
} from "./check-architecture-debt.ts";

void test("a line counts its sites, and a line without a count counts once", () => {
	const source = [DEBT_MARKER, "# a comment", "", "a -> b x3", "c reads d x2", "plain.Type"].join(
		"\n",
	);
	assert.equal(total(source), 6);
});

void test("only a file that starts with the marker is a debt baseline", () => {
	assert.equal(isDebt(`${DEBT_MARKER}\nentry`), true);
	assert.equal(isDebt("# an allowlist with reasons\nentry"), false);
});

void test("removing the marker cannot hide growth in an existing baseline", () => {
	const base = `${DEBT_MARKER}\nFirst x1`;
	assert.throws(() => baselineCount("calls.txt", "First x2", base), /restore the first line/u);
	assert.deepEqual(baselineCount("calls.txt", base, "First x1"), [
		{ baseline: "calls", total: 1, base: 1 },
	]);
	assert.deepEqual(baselineCount("allow.txt", "Entry", "Old entry"), []);
});

void test("a total that rises fails, a moved line passes, and a new baseline has no base", () => {
	assert.deepEqual(
		problems([
			{ baseline: "grew", total: 5, base: 4 },
			{ baseline: "moved", total: 4, base: 4 },
			{ baseline: "fell", total: 2, base: 4 },
			{ baseline: "new", total: 9 },
		]),
		["grew: 4 -> 5. Fix the new violation instead of listing it."],
	);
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
