import assert from "node:assert/strict";
import { execFileSync, spawnSync } from "node:child_process";
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { test, type TestContext } from "node:test";
import { fileURLToPath } from "node:url";

import {
	BASELINE_DIRECTORY,
	baselineCount,
	DEBT_MARKER,
	isDebt,
	leanness,
	measure,
} from "./check-architecture-debt.ts";
import { debtBase } from "./lib/debt-ratchet.ts";
import { environmentForGitFixture } from "./lib/git-environment.ts";

// CI sets the base of the pull request, which no fixture has.
process.env.PR_BASE_SHA = "";

/** The gate's answer about a checkout, from the calls that its command line makes. */
function gateOn(cwd: string) {
	try {
		const counts = measure(cwd, debtBase(BASELINE_DIRECTORY, cwd));
		const problems = counts.flatMap((count) => count.problems);
		const totals = counts.map((count) => `${count.baseline}: ${String(count.total)}`);
		return { passed: problems.length === 0, output: [...totals, ...problems].join("\n") };
	} catch (error) {
		return { passed: false, output: String(error) };
	}
}

for (const name of [
	"private-scm-review-members.txt",
	"hidden-types.txt",
	"published-types.txt",
	"moved-entity-uses.txt",
]) {
	void test(`entries of ${name} can disappear but cannot be replaced even with a reason`, () => {
		const before = `${DEBT_MARKER}\nA -> B | old`;
		const after = `${DEBT_MARKER}\nA -> C | replacement`;
		assert.match(
			baselineCount(name, after, before)[0]?.problems.join(",") ?? "",
			/can only shrink/u,
		);
		assert.deepEqual(baselineCount(name, DEBT_MARKER, before)[0]?.problems, []);
		assert.deepEqual(baselineCount(name, before)[0]?.problems, []);
	});
}

void test("a block of a frozen list shares the reason above it, and a block without one is refused", () => {
	const source = `${DEBT_MARKER}\n# About the list.\n\n# B has no interface.\nA -> B\nC -> B\n\nA -> D`;
	const problems = baselineCount("hidden-types.txt", source)[0]?.problems ?? [];
	assert.equal(problems.length, 1);
	assert.match(problems[0] ?? "", /hidden-types\.txt:8: A -> D/u);
	assert.equal(baselineCount("calls.txt", source)[0]?.problems.length, 3);
	const bare = baselineCount("hidden-types.txt", `${DEBT_MARKER}\nA -> B\nC -> D`);
	assert.equal(bare[0]?.problems.length, 2);
});

void test("a lone carriage return cannot hide an entry in a comment", () => {
	const name = "hidden-types.txt";
	assert.throws(() => baselineCount(name, `${DEBT_MARKER}\n# x\rpractices`), /carriage return/u);
	assert.throws(() => baselineCount(name, `${DEBT_MARKER}\rpractices\n`), /carriage return/u);
	assert.equal(baselineCount(name, `${DEBT_MARKER}\r\n# why\r\npractices\r\n`)[0]?.total, 1);
});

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

void test("a branch answers for its own entries, not for the ones that main removed after it started", () => {
	const checkout = mkdtempSync(path.join(tmpdir(), "architecture-debt-"));
	const env = environmentForGitFixture({ PR_BASE_SHA: undefined });
	const git = (...args: string[]) =>
		execFileSync("git", args, { cwd: checkout, env, stdio: "pipe" });
	const baseline = (...lines: string[]) =>
		writeFileSync(
			path.join(checkout, BASELINE_DIRECTORY, "calls.txt"),
			[DEBT_MARKER, ...lines].join("\n"),
		);
	const commit = (message: string) => {
		git("add", "--all");
		git("commit", "--quiet", "--allow-empty", "-m", message);
	};
	const commandLine = (base?: string) =>
		spawnSync(
			process.execPath,
			[fileURLToPath(new URL("check-architecture-debt.ts", import.meta.url))],
			{ cwd: checkout, encoding: "utf8", env: { ...env, PR_BASE_SHA: base } },
		);
	try {
		mkdirSync(path.join(checkout, BASELINE_DIRECTORY), { recursive: true });
		git("init", "--quiet", "--initial-branch=main");
		git("config", "user.email", "fixture@example.test");
		git("config", "user.name", "Fixture");
		baseline("kept", "lowered x3", "removed");
		commit("baseline");
		git("branch", "work");
		baseline("kept", "lowered x1");
		commit("main reduces the debt");
		git("update-ref", "refs/remotes/origin/main", "HEAD");
		git("switch", "--quiet", "work");
		commit("unrelated work");

		const stale = commandLine();
		assert.equal(stale.status, 0, stale.stderr);
		assert.match(stale.stdout, /calls: 5/u);
		const named = commandLine("refs/remotes/origin/main");
		assert.equal(named.status, 1, "PR_BASE_SHA has priority");
		assert.match(named.stderr, /removed \(0 -> 1\)/u);

		baseline("kept", "lowered x4", "removed", "added");
		const grown = commandLine();
		assert.equal(grown.status, 1);
		assert.match(grown.stderr, /lowered \(3 -> 4\)/u);
		assert.match(grown.stderr, /added \(0 -> 1\)/u);
		assert.doesNotMatch(grown.stderr, /removed/u);

		const gate = () => gateOn(checkout);

		baseline("kept", "lowered x4 | reason", "removed");
		assert.match(gate().output, /calls.txt grew from 5 to 6/u);
		baseline("kept", "lowered x3", "removed");

		const hidden = (...uses: string[]) =>
			writeFileSync(
				path.join(checkout, BASELINE_DIRECTORY, "hidden-types.txt"),
				[DEBT_MARKER, "# Why these uses are here.", ...uses].join("\n"),
			);
		hidden("A -> B x2");
		commit("a list that only shrinks");
		git("update-ref", "refs/remotes/origin/main", "HEAD");
		hidden("A -> B x2", "A -> integration.slack.B");
		assert.match(gate().output, /hidden-types\.txt:4: .*cannot take A -> integration\.slack\.B/u);
		hidden("A -> B x3");
		assert.match(gate().output, /hidden-types\.txt:3: .*cannot take A -> B/u);
		hidden("A -> B x1");
		assert.ok(gate().passed, "a lower count");

		git("update-ref", "-d", "refs/remotes/origin/main");
		const missing = commandLine();
		assert.notEqual(missing.status, 0);
		assert.match(missing.stderr, /base origin\/main is unavailable/u);
	} finally {
		rmSync(checkout, { recursive: true, force: true });
	}
});

function listGate(t: TestContext, lists: Record<string, string>) {
	const cwd = mkdtempSync(path.join(tmpdir(), "architecture-move-"));
	t.after(() => rmSync(cwd, { recursive: true, force: true }));
	const env = environmentForGitFixture({ PR_BASE_SHA: undefined });
	const git = (...args: string[]) => execFileSync("git", args, { cwd, env, stdio: "pipe" });
	const write = (file: string, body: string) => {
		mkdirSync(path.dirname(path.join(cwd, file)), { recursive: true });
		writeFileSync(path.join(cwd, file), body);
	};
	const list = (name: string, ...lines: string[]) =>
		write(`${BASELINE_DIRECTORY}/${name}`, [DEBT_MARKER, ...lines, ""].join("\n"));
	for (const [name, lines] of Object.entries(lists)) {
		list(name, lines);
	}
	git("init", "--quiet", "--initial-branch=main");
	git("config", "user.email", "fixture@example.test");
	git("config", "user.name", "Fixture");
	git("add", "--all");
	git("commit", "--quiet", "-m", "add debt lists");
	git("update-ref", "refs/remotes/origin/main", "HEAD");
	const gate = () => gateOn(cwd);
	const removeList = (name: string) => rmSync(path.join(cwd, BASELINE_DIRECTORY, name));
	return { gate, removeList };
}

void test("deleting a list cannot hide its remaining entries", (t) => {
	const { gate, removeList } = listGate(t, { "hidden-types.txt": "A -> B" });
	removeList("hidden-types.txt");
	const result = gate();
	assert.equal(result.passed, false);
	assert.match(
		result.output,
		/hidden-types\.txt: restore the file, or empty the list in an earlier change/u,
	);
});

void test("a list with only a header and comments can be deleted", (t) => {
	const { gate, removeList } = listGate(t, { "hidden-types.txt": "# No uses remain." });
	removeList("hidden-types.txt");
	const result = gate();
	assert.ok(result.passed, result.output);
	assert.doesNotMatch(result.output, /hidden-types/u);
});

void test("an unchanged list still counts its entries", (t) => {
	const { gate } = listGate(t, { "hidden-types.txt": "A -> B x2" });
	const result = gate();
	assert.ok(result.passed, result.output);
	assert.match(result.output, /hidden-types: 2/u);
});
