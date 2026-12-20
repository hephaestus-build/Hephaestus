import assert from "node:assert/strict";
import { execFileSync, spawnSync } from "node:child_process";
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { test } from "node:test";
import { fileURLToPath } from "node:url";

import {
	BASELINE_DIRECTORY,
	baselineCount,
	DEBT_MARKER,
	isDebt,
	leanness,
} from "./check-architecture-debt.ts";
import { environmentForGitFixture } from "./lib/git-environment.ts";

for (const name of [
	"private-scm-review-members.txt",
	"hidden-types.txt",
	"mentor-callers.txt",
	"moved-entity-uses.txt",
	"moved-cycle-modules.txt",
	"open-modules.txt",
]) {
	void test(`entries of ${name} can disappear but cannot be replaced even with a reason`, () => {
		const before = `${DEBT_MARKER}\nA -> B | old`;
		const after = `${DEBT_MARKER}\nA -> C | replacement`;
		assert.match(
			baselineCount(name, after, before)[0]?.problems.join(",") ?? "",
			/can only shrink.*add one to the owner: scripts\/verticals\/README\.md#when-a-list-refuses-an-entry/u,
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
	const name = "open-modules.txt";
	assert.throws(() => baselineCount(name, `${DEBT_MARKER}\n# x\rpractices`), /carriage return/u);
	assert.throws(() => baselineCount(name, `${DEBT_MARKER}\rpractices\n`), /carriage return/u);
	assert.equal(baselineCount(name, `${DEBT_MARKER}\r\n# why\r\npractices\r\n`)[0]?.total, 1);
});

function use(type: string, count: number): string {
	return `de.tum.cit.aet.hephaestus.work.A -> de.tum.cit.aet.hephaestus.${type} x${String(count)}`;
}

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
	const root = mkdtempSync(path.join(tmpdir(), "architecture-debt-"));
	const env = environmentForGitFixture({ PR_BASE_SHA: undefined });
	const git = (...args: string[]) => execFileSync("git", args, { cwd: root, env, stdio: "pipe" });
	const baseline = (...lines: string[]) =>
		writeFileSync(
			path.join(root, BASELINE_DIRECTORY, "calls.txt"),
			[DEBT_MARKER, ...lines].join("\n"),
		);
	const commit = (message: string) => {
		git("add", "--all");
		git("commit", "--quiet", "--allow-empty", "-m", message);
	};
	const gate = (base?: string) =>
		spawnSync(
			process.execPath,
			[fileURLToPath(new URL("check-architecture-debt.ts", import.meta.url))],
			{ cwd: root, encoding: "utf8", env: { ...env, PR_BASE_SHA: base } },
		);
	try {
		mkdirSync(path.join(root, BASELINE_DIRECTORY), { recursive: true });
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

		const stale = gate();
		assert.equal(stale.status, 0, stale.stderr);
		assert.match(stale.stdout, /calls: 5/u);
		const named = gate("refs/remotes/origin/main");
		assert.equal(named.status, 1, "PR_BASE_SHA has priority");
		assert.match(named.stderr, /removed \(0 -> 1\)/u);

		baseline("kept", "lowered x4", "removed", "added");
		const grown = gate();
		assert.equal(grown.status, 1);
		assert.match(grown.stderr, /lowered \(3 -> 4\)/u);
		assert.match(grown.stderr, /added \(0 -> 1\)/u);
		assert.doesNotMatch(grown.stderr, /removed/u);

		baseline("kept", "lowered x4 | reason", "removed");
		assert.match(gate().stderr, /calls.txt grew from 5 to 6/u);
		baseline("kept", "lowered x3", "removed");

		const keys = path.join(root, BASELINE_DIRECTORY, "split-foreign-keys.txt");
		const listed = (count: number, ...added: string[]) =>
			writeFileSync(
				keys,
				[
					DEBT_MARKER,
					...Array.from(
						{ length: count },
						(_, i) => `old${String(i)}: a -> b | a and b form a cycle`,
					),
					...added,
				].join("\n"),
			);
		const land = (count: number) => {
			listed(count);
			commit("a list of foreign keys");
			git("update-ref", "refs/remotes/origin/main", "HEAD");
		};
		land(11);
		listed(11, "new: a -> c");
		assert.match(gate().stderr, /new: a -> c \(0 -> 1\)/u);
		listed(11, "new: a -> c | A and B form a cycle.");
		assert.match(gate().stderr, /new: a -> c repeats the reason/u);
		listed(11, "new: a -> c | c stores a", "next: a -> d | c stores a");
		assert.match(gate().stderr, /next: a -> d repeats the reason/u);
		listed(11, "new: a -> c | c stores a");
		const explained = gate();
		assert.equal(explained.status, 0, explained.stderr);
		assert.match(explained.stdout, /split-foreign-keys: 12/u);

		const modules = (list: string, ...names: string[]) =>
			writeFileSync(
				path.join(root, BASELINE_DIRECTORY, list),
				[DEBT_MARKER, "# Why these modules are here.", ...names].join("\n"),
			);
		modules("open-modules.txt", "reviews", "runs");
		modules("moved-cycle-modules.txt", "work");
		commit("lists of modules");
		git("update-ref", "refs/remotes/origin/main", "HEAD");
		modules("moved-cycle-modules.txt", "runs", "work");
		assert.match(gate().stderr, /moved-cycle-modules\.txt:3: .*cannot take runs/u, "still open");
		modules("open-modules.txt", "reviews");
		const closed = gate();
		assert.equal(closed.status, 0, closed.stderr);
		assert.match(closed.stdout, /moved-cycle-modules: 2\nopen-modules: 1/u);
		modules("moved-cycle-modules.txt", "practices", "work");
		assert.match(
			gate().stderr,
			/moved-cycle-modules\.txt:3: .*cannot take practices/u,
			"a module that closes pays for no other name",
		);
		modules("moved-cycle-modules.txt", "runs", "work");
		commit("close a module");
		git("update-ref", "refs/remotes/origin/main", "HEAD");
		modules("open-modules.txt", "reviews", "runs");
		assert.match(gate().stderr, /open-modules\.txt:4: .*cannot take runs/u, "no way back");

		modules("moved-cycle-modules.txt", "work");
		modules("moved-internal-uses.txt", use("reviews.B", 1), use("runs.B", 3));
		modules("hidden-types.txt", use("practices.B", 1));
		modules("open-modules.txt", "reviews", "run", "runs");
		commit("lists of uses");
		git("update-ref", "refs/remotes/origin/main", "HEAD");
		modules("moved-internal-uses.txt", use("reviews.B", 1));
		modules("hidden-types.txt", use("practices.B", 1), use("runs.B", 3));
		assert.match(
			gate().stderr,
			/hidden-types\.txt:4: .*cannot take \S+ -> \S+runs\.B/u,
			"still open",
		);
		modules("open-modules.txt", "reviews", "runs");
		assert.match(
			gate().stderr,
			/hidden-types\.txt:4: .*runs\.B/u,
			"only a module whose name starts the same closed",
		);
		modules("open-modules.txt", "reviews");
		const exchanged = gate();
		assert.equal(exchanged.status, 0, exchanged.stderr);
		assert.match(exchanged.stdout, /hidden-types: 4\n/u);
		modules("hidden-types.txt", use("practices.B", 1), use("runs.B", 2));
		assert.equal(gate().status, 0, "a lower count");
		modules("hidden-types.txt", use("practices.B", 1), use("runs.B", 4));
		assert.match(gate().stderr, /hidden-types\.txt:4: .*runs\.B/u, "a higher count");
		modules("hidden-types.txt", use("practices.B", 1), use("runs.C", 1));
		assert.match(gate().stderr, /hidden-types\.txt:4: .*runs\.C/u, "a use that no list had");
		modules("hidden-types.txt", use("practices.B", 1), use("runs.B", 3));
		modules("moved-internal-uses.txt", use("reviews.B", 1), use("runs.B", 1));
		assert.match(gate().stderr, /hidden-types\.txt:4: .*runs\.B/u, "still in the other list");
		modules("moved-internal-uses.txt");
		modules("hidden-types.txt", use("practices.B", 1), use("reviews.B", 1));
		assert.match(gate().stderr, /hidden-types\.txt:4: .*reviews\.B/u, "its module stays open");
		for (const list of ["moved-internal-uses.txt", "hidden-types.txt"]) {
			rmSync(path.join(root, BASELINE_DIRECTORY, list));
		}

		land(10);
		listed(10, "new: a -> c | c stores a");
		assert.match(gate().stderr, /split-foreign-keys.txt grew from 10 to 11/u);
		git("update-ref", "-d", "refs/remotes/origin/main");
		const missing = gate();
		assert.notEqual(missing.status, 0);
		assert.match(missing.stderr, /base origin\/main is unavailable/u);
	} finally {
		rmSync(root, { recursive: true, force: true });
	}
});
