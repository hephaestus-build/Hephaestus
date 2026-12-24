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
import { frozenRoot } from "./verticals/paths.ts";
import { main, packageName, plan, root, type Sources } from "./verticals/plan.ts";
import { rewrite } from "./verticals/rewrite.ts";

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

		const keys = path.join(checkout, BASELINE_DIRECTORY, "split-foreign-keys.txt");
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
		assert.match(gate().output, /new: a -> c \(0 -> 1\)/u);
		listed(11, "new: a -> c | A and B form a cycle.");
		assert.match(gate().output, /new: a -> c repeats the reason/u);
		listed(11, "new: a -> c | c stores a", "next: a -> d | c stores a");
		assert.match(gate().output, /next: a -> d repeats the reason/u);
		listed(11, "new: a -> c | c stores a");
		const explained = gate();
		assert.ok(explained.passed, explained.output);
		assert.match(explained.output, /split-foreign-keys: 12/u);

		const modules = (list: string, ...names: string[]) =>
			writeFileSync(
				path.join(checkout, BASELINE_DIRECTORY, list),
				[DEBT_MARKER, "# Why these modules are here.", ...names].join("\n"),
			);
		modules("open-modules.txt", "integration.core", "integration.slack");
		modules("moved-cycle-modules.txt", "work");
		modules("hidden-types.txt", "A -> B x2");
		commit("lists of modules");
		git("update-ref", "refs/remotes/origin/main", "HEAD");
		modules("moved-cycle-modules.txt", "integration.slack", "work");
		assert.match(
			gate().output,
			/moved-cycle-modules\.txt:3: .*cannot take integration\.slack/u,
			"still open",
		);
		modules("open-modules.txt", "integration.core");
		const closed = gate();
		assert.ok(closed.passed, closed.output);
		assert.match(closed.output, /moved-cycle-modules: 2\nopen-modules: 1/u);
		modules("hidden-types.txt", "A -> B x2", "A -> integration.slack.B");
		assert.match(gate().output, /hidden-types\.txt:4: .*cannot take A -> integration\.slack\.B/u);
		modules("hidden-types.txt", "A -> B x3");
		assert.match(gate().output, /hidden-types\.txt:3: .*cannot take A -> B/u);
		modules("hidden-types.txt", "A -> B x1");
		assert.ok(gate().passed, "a lower count");
		modules("moved-cycle-modules.txt", "practices", "work");
		assert.match(
			gate().output,
			/moved-cycle-modules\.txt:3: .*cannot take practices/u,
			"a module that closes pays for no other name",
		);
		modules("moved-cycle-modules.txt", "integration.slack", "work");
		commit("close a module");
		git("update-ref", "refs/remotes/origin/main", "HEAD");
		modules("open-modules.txt", "integration.core", "integration.slack");
		assert.match(
			gate().output,
			/open-modules\.txt:4: .*cannot take integration\.slack/u,
			"no way back",
		);

		land(10);
		listed(10, "new: a -> c | c stores a");
		assert.match(gate().output, /split-foreign-keys.txt grew from 10 to 11/u);
		git("update-ref", "-d", "refs/remotes/origin/main");
		const missing = commandLine();
		assert.notEqual(missing.status, 0);
		assert.match(missing.stderr, /base origin\/main is unavailable/u);
	} finally {
		rmSync(checkout, { recursive: true, force: true });
	}
});

const job = (type: string) => `${root}.reviews.job.${type}`;
const runs = (type: string) => `${root}.agentruns.job.${type}`;
const oldJob = (name: string, body: string, imports = "") =>
	[
		`${main}agent/job/${name}.java`,
		`package ${root}.agent.job;\n${imports}\npublic class ${name} { ${body} }\n`,
	] as const;

/** A repository whose base is the tree before the move. The gate compares it with the moved tree and the given lists. */
function moveGate(t: TestContext, before: Sources, lists: Record<string, string>) {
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
	for (const [file, body] of before) {
		write(file, body);
	}
	for (const [name, lines] of Object.entries(lists)) {
		list(name, lines);
	}
	git("init", "--quiet", "--initial-branch=main");
	git("config", "user.email", "fixture@example.test");
	git("config", "user.name", "Fixture");
	git("add", "--all");
	git("commit", "--quiet", "-m", "before the move");
	git("update-ref", "refs/remotes/origin/main", "HEAD");
	const planned = plan(before);
	for (const file of before.keys()) {
		rmSync(path.join(cwd, file));
	}
	for (const [file, body] of rewrite(before, planned)) {
		write(file, body);
	}
	const gate = () => gateOn(cwd);
	const removeList = (name: string) => rmSync(path.join(cwd, BASELINE_DIRECTORY, name));
	return { gate, list, removeList, write };
}

void test("deleting a list cannot hide its remaining entries", (t) => {
	const { gate, removeList } = moveGate(t, new Map(), { "open-modules.txt": "reviews" });
	removeList("open-modules.txt");
	const result = gate();
	assert.equal(result.passed, false);
	assert.match(
		result.output,
		/open-modules\.txt: restore the file, or empty the list in an earlier change/u,
	);
});

void test("a list with only a header and comments can be deleted", (t) => {
	const { gate, removeList } = moveGate(t, new Map(), { "hidden-types.txt": "# No uses remain." });
	removeList("hidden-types.txt");
	const result = gate();
	assert.ok(result.passed, result.output);
	assert.doesNotMatch(result.output, /hidden-types/u);
});

void test("an unchanged list still counts its entries", (t) => {
	const { gate } = moveGate(t, new Map(), { "hidden-types.txt": "A -> B x2" });
	const result = gate();
	assert.ok(result.passed, result.output);
	assert.match(result.output, /hidden-types: 2/u);
});

void test("a use follows a nested type to a class of its own when no file moved, and no new use enters", (t) => {
	const config = `${root}.connections.provider.ConnectionConfig`;
	const own = `${root}.connections.provider.outline.connection.OutlineConfig`;
	const { gate, list, write } = moveGate(t, new Map(), {
		"hidden-types.txt": `# No interface yet.\nA -> ${config}$OutlineConfig x1`,
	});
	list("hidden-types.txt", "# No interface yet.", `A -> ${own} x1`);
	assert.match(gate().output, /can only shrink/u);
	write(
		`${main}connections/provider/outline/connection/OutlineConfig.java`,
		`package ${root}.connections.provider.outline.connection;\n\npublic record OutlineConfig() {}\n`,
	);
	const followed = gate();
	assert.ok(followed.passed, followed.output);
	list("hidden-types.txt", "# No interface yet.", `A -> ${own} x2`);
	assert.match(gate().output, /can only shrink/u);
});

const jobs = new Map([
	oldJob("Job", "AgentProperties props; AgentProperties.Limit limit;"),
	oldJob("Relay", '/** Not an AgentProperties. */ String name = "AgentProperties";'),
	oldJob("AgentProperties", "public record Limit() {}"),
	[
		`${main}reviews/Kept.java`,
		`package ${root}.reviews;\n\nclass Kept { ${root}.agent.job.AgentProperties props; Stays stays; }\n`,
	] as const,
	[`${main}reviews/Stays.java`, `package ${root}.reviews;\n\nclass Stays {}\n`] as const,
]);

for (const name of ["hidden-types.txt", "moved-repository-uses.txt", "moved-entity-uses.txt"]) {
	void test(`a moved use enters ${name}, and a new use in the same commit is refused`, (t) => {
		const { gate, list, write } = moveGate(t, jobs, { [name]: "" });
		const why = "# Agent Runs has no interface with it yet.";
		const use = `${job("Job")} -> ${runs("AgentProperties")} x1`;
		list(name, why, use, `${job("Job")} -> ${runs("AgentProperties$Limit")} x1`);
		const moved = gate();
		assert.ok(moved.passed, moved.output);
		list(name, why, `${root}.reviews.Kept -> ${runs("AgentProperties")} x1`);
		const usedMoves = gate();
		assert.ok(usedMoves.passed, usedMoves.output);

		write(
			`${main}reviews/job/Relay.java`,
			`package ${root}.reviews.job;\n\nimport ${runs("AgentProperties")};\n\npublic class Relay { AgentProperties props; }\n`,
		);
		for (const [line, problem] of [
			[`${job("Relay")} -> ${runs("AgentProperties")} x1`, /can only shrink/u],
			[`${job("Job")} -> ${runs("Added")} x1`, /can only shrink/u],
			[`${root}.reviews.Kept -> ${root}.reviews.Stays x1`, /can only shrink/u],
			[`${job("Job")} -> ${runs("AgentProperties")}`, /can only shrink/u],
		] as const) {
			list(name, why, line);
			const refused = gate();
			assert.equal(refused.passed, false, line);
			assert.match(refused.output, problem, line);
		}
		list(name, use);
		assert.match(gate().output, /give the reason for .*Job/u);
	});
}

const propertyUse = (count: number) =>
	`${job("Job")} -> ${runs("AgentProperties")} x${String(count)}`;

const tableRead = (type: string, table: string) =>
	`reviews ${job(type)} reads ${table} of agentruns x1`;

void test("a move cannot raise the count that a list of the base has for the use", (t) => {
	const old = `${root}.agent.job.Job -> ${root}.agent.job.AgentProperties x2`;
	const { gate, list } = moveGate(t, jobs, {
		"moved-repository-uses.txt": `# No interface yet.\n${old}`,
		"hidden-types.txt": "",
	});
	list("moved-repository-uses.txt", "# No interface yet.", propertyUse(3));
	assert.match(gate().output, /moved-repository-uses\.txt:3: .*can only shrink/u);
	list("moved-repository-uses.txt");
	list("hidden-types.txt", "# The repository type is internal.", propertyUse(3));
	assert.match(gate().output, /hidden-types\.txt:3: .*can only shrink/u);
	list("hidden-types.txt", "# The repository type is internal.", propertyUse(2));
	const closed = gate();
	assert.ok(closed.passed, closed.output);
});

void test("a moved class keeps the tables that its SQL named, and reads no other", (t) => {
	const { gate, list } = moveGate(
		t,
		new Map([
			oldJob("Job", '@Query(value = "SELECT 1 FROM run_lease", nativeQuery = true) void find();'),
			oldJob("Relay", "/* FROM run_lease */"),
		]),
		{ "moved-table-reads.txt": "", "split-native-table-reads.txt": "" },
	);
	const why = "# Agent Runs has no read port yet.";
	list("moved-table-reads.txt", why, tableRead("Job", "run_lease"));
	list(
		"split-native-table-reads.txt",
		`${tableRead("Job", "run_lease")} | one query before the move`,
	);
	const moved = gate();
	assert.ok(moved.passed, moved.output);
	list("split-native-table-reads.txt");
	for (const line of [tableRead("Relay", "run_lease"), tableRead("Job", "run_input")]) {
		list("moved-table-reads.txt", why, line);
		assert.match(gate().output, /moved-table-reads\.txt:3: .*can only shrink/u, line);
	}
});

void test("a listed JPQL read can move to the stricter table list without increasing its count", (t) => {
	const { gate, list } = moveGate(
		t,
		new Map([
			oldJob("Job", '@Query("SELECT i FROM Identity i") void find();'),
			[
				`${main}accounts/Identity.java`,
				`package ${root}.accounts;\n@Table(name = "identity") class Identity {}\n`,
			],
		]),
		{
			"legacy-native-table-reads.txt": `agent ${root}.agent.job.Job reads identity of accounts x1`,
			"moved-table-reads.txt": "",
		},
	);
	list("legacy-native-table-reads.txt");
	const read = `reviews ${job("Job")} reads identity of accounts`;
	const reason = "# The moved reader has no read port yet.";
	list("moved-table-reads.txt", reason, `${read} x1`);
	const moved = gate();
	assert.ok(moved.passed, moved.output);
	list("moved-table-reads.txt", reason, `${read} x2`);
	assert.match(gate().output, /moved-table-reads\.txt:3: .*can only shrink/u);
});

const javaSource = (file: string) =>
	[
		`${main}${file}.java`,
		`package ${packageName(`${main}${file}.java`)};\n\nclass ${path.posix.basename(file)} {}\n`,
	] as const;

void test("a package enters the arrivals of the Mentor only when all its classes came from outside", (t) => {
	const { gate, list, write } = moveGate(
		t,
		new Map([
			javaSource("practices/feedback/FeedbackDeliveryPolicy"),
			javaSource("mentor/agent/composer/Draft"),
			javaSource("mentor/runtime/Turn"),
		]),
		{ "moved-mentor-packages.txt": "mentor.agent.composer" },
	);
	list("moved-mentor-packages.txt", "# Arrived.", "mentor.composer", "mentor.feedback");
	const arrived = gate();
	assert.ok(arrived.passed, arrived.output);
	for (const name of ["mentor", "mentor.runtime", "mentor.none"]) {
		list("moved-mentor-packages.txt", "# Arrived.", name);
		assert.match(gate().output, /moved-mentor-packages\.txt:3: .*can only shrink/u, name);
	}
	write(
		`${main}mentor/feedback/Added.java`,
		`package ${root}.mentor.feedback;\n\nclass Added {}\n`,
	);
	list("moved-mentor-packages.txt", "# Arrived.", "mentor.feedback");
	assert.match(gate().output, /cannot take mentor\.feedback/u);
});

void test("a class that leaves the arrivals of the Mentor in a move can leave the list", (t) => {
	const { gate, list } = moveGate(t, new Map([javaSource("mentor/adapter/PersonBindings")]), {
		"moved-mentor-packages.txt": "# Arrived.\nmentor.adapter.PersonBindings",
	});
	list("moved-mentor-packages.txt", "# Arrived.");
	const left = gate();
	assert.ok(left.passed, left.output);
	list("moved-mentor-packages.txt", "# Arrived.", "mentor.adapter.privacy.PersonBindings");
	const kept = gate();
	assert.ok(kept.passed, kept.output);
});

void test("a read of a frozen migration keeps its name and its module through a move", (t) => {
	const migration = [
		`${frozenRoot}${root.replaceAll(".", "/")}/core/database/Change.java`,
		`package ${root}.core.database;\n\nclass Change { String sql = "SELECT 1 FROM identity"; }\n`,
	] as const;
	const read = `core ${root}.core.database.Change reads identity of accounts x1`;
	const { gate, list, write } = moveGate(
		t,
		new Map([
			oldJob("Job", "AgentProperties props;"),
			oldJob("AgentProperties", ""),
			[
				`${main}accounts/Identity.java`,
				`package ${root}.accounts;\n@Table(name = "identity") class Identity {}\n`,
			],
			migration,
		]),
		{ "legacy-native-table-reads.txt": read },
	);
	write(...migration);
	list("legacy-native-table-reads.txt", read);
	const kept = gate();
	assert.ok(kept.passed, kept.output);
});

const packageInfo = (pkg: string) =>
	[
		`${main}${pkg.replaceAll(".", "/")}/package-info.java`,
		`/** ${pkg} */\npackage ${root}.${pkg};\n`,
	] as const;

void test("a description that meets another one is no rename", (t) => {
	const { gate } = moveGate(
		t,
		new Map<string, string>([packageInfo("core.web"), packageInfo("platform.web"), ...jobs]),
		{ "hidden-types.txt": "" },
	);
	const { passed, output } = gate();
	assert.ok(passed, output);
});

void test("a moved class with unchanged code keeps a use that its source does not name", (t) => {
	const { gate, list, write } = moveGate(
		t,
		new Map([...jobs, oldJob("Relay", "void run(Job job) { var props = job.props; }")]),
		{ "hidden-types.txt": "" },
	);
	list(
		"hidden-types.txt",
		"# Agent Runs has no interface with it yet.",
		`${job("Relay")} -> ${runs("AgentProperties")} x1`,
	);
	const moved = gate();
	assert.ok(moved.passed, moved.output);
	write(
		`${main}reviews/job/Relay.java`,
		`package ${root}.reviews.job;\n\nclass Relay { void run(Job job) { var props = job.props; var more = job.props; } }\n`,
	);
	assert.match(gate().output, /can only shrink/u);
});

void test("a moved class keeps its meter names and its provider names", (t) => {
	const use = `${job("Job")} -> ${runs("AgentProperties")}`;
	const lines = {
		"moved-meter-names.txt": ["# Agent Runs holds these names.", use],
		"mentor-provider-names.txt": ["# Names.", `field ${job("Job")}#props | The job holds it.`],
	};
	const { gate, list } = moveGate(
		t,
		jobs,
		Object.fromEntries(Object.keys(lines).map((name) => [name, ""])),
	);
	for (const [name, entries] of Object.entries(lines)) {
		list(name, ...entries);
	}
	const moved = gate();
	assert.ok(moved.passed, moved.output);
	for (const [name, line] of [
		["moved-meter-names.txt", `${job("Job")} -> ${runs("Added")}`],
		["mentor-provider-names.txt", `field ${job("Job")}#slack | The job holds it.`],
	] as const) {
		list(name, ...lines[name], line);
		assert.equal(gate().passed, false, line);
		list(name, ...lines[name]);
	}
});
