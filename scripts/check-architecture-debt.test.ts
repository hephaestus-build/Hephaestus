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
import { javaChanges, MODULE_MAP } from "./lib/java-imports.ts";
import { moduleGraph } from "./lib/module-graph.ts";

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
	"moved-mentoring-packages.txt",
	"foreign-uses.txt",
	"server-parts.txt",
	"review-cases.txt",
	"learning-workflows.txt",
	"server-tables.txt",
	"server-database.txt",
]) {
	void test(`entries of ${name} can disappear but cannot be replaced even with a reason`, () => {
		const before = `${DEBT_MARKER}\nmentor.a | old`;
		const after = `${DEBT_MARKER}\nmentor.b | replacement`;
		assert.match(
			baselineCount(name, after, before)[0]?.problems.join(",") ?? "",
			/can only shrink/u,
		);
		assert.deepEqual(baselineCount(name, DEBT_MARKER, before)[0]?.problems, []);
		assert.deepEqual(baselineCount(name, before)[0]?.problems, []);
	});
}

void test("each server exception keeps its owner", () => {
	const listed = `${DEBT_MARKER}\nfolder learning/adapter | Learning`;
	assert.match(
		baselineCount(
			"server-parts.txt",
			listed.replace("Learning", "Reviews"),
			listed,
		)[0]?.problems.join(",") ?? "",
		/owner/u,
	);
	assert.deepEqual(baselineCount("server-parts.txt", listed, listed)[0]?.problems, []);
	const withoutOwner = `${DEBT_MARKER}\nfolder learning/adapter`;
	assert.match(
		baselineCount("server-parts.txt", withoutOwner, listed)[0]?.problems.join(",") ?? "",
		/owner/u,
	);
});

void test("new classes and test imports respect the same part boundary as production", () => {
	const graph = moduleGraph(
		"notifications\t-\tNotices\nnotifications/subscriptions\tnotifications\tOptions\nnotifications/delivery\tnotifications notifications/subscriptions\tSend",
	);
	const folders = new Set(["folder learning/adapter"]);
	for (const tree of ["main", "test"]) {
		const root = `server/application/src/${tree}/java/de/tum/cit/aet/hephaestus`;
		const subscriptions = `${root}/notifications/subscriptions/nested/Options.java`;
		const type = "de.tum.cit.aet.hephaestus.notifications.delivery.Email";
		for (const code of [
			`import ${type};`,
			`import static ${type}.SENDER;`,
			`String s = ${type}.SENDER;`,
			`record Nested(List<${type}> messages) {}`,
		]) {
			assert.equal(javaChanges(graph, subscriptions, code, undefined, folders).length, 1);
			assert.deepEqual(
				javaChanges(
					graph,
					subscriptions,
					code.replace(".delivery.", ".subscriptions."),
					undefined,
					folders,
				),
				[],
			);
			assert.deepEqual(javaChanges(graph, subscriptions, `// ${code}`, undefined, folders), []);
		}
		const file = `${root}/learning/adapter/Extra.java`;
		assert.equal(javaChanges(graph, file, "class Extra {}", undefined, folders).length, 1);
		assert.deepEqual(javaChanges(graph, file, "class Extra {}", "class Extra {}", folders), []);
	}
});

void test("only the listed callers can follow a Git type to its new package", () => {
	const old =
		"context.entities.items.integrations.scm.git.GitChanges -> context.integrations.git.workdir.GitCloneUrl | Context";
	const moved = old.replace(".workdir.", ".sync.");
	const problems = (...rows: string[]) =>
		baselineCount(
			"server-parts.txt",
			[DEBT_MARKER, ...rows].join("\n"),
			`${DEBT_MARKER}\n${old}`,
			new Map([
				[
					"context.integrations.git.sync.GitCloneUrl",
					"context.integrations.git.workdir.GitCloneUrl",
				],
			]),
		)[0]?.problems;
	assert.deepEqual(problems(moved), []);
	assert.equal(problems(old, moved)?.length, 1);
	assert.equal(problems(moved.replace("GitChanges", "GitFiles"))?.length, 1);
	assert.equal(problems(moved.replace("GitCloneUrl", "GitCredentials"))?.length, 1);
});

void test("moving a review tool dependency does not grant another tool access", () => {
	const before = "reviews.mcp.GetReviewCallTool -> reviews.review.WorkReadAccess | Reviews";
	const moved = before.replace(".review.", ".runs.");
	const problems = (entry: string) =>
		baselineCount(
			"server-parts.txt",
			[DEBT_MARKER, entry].join("\n"),
			[DEBT_MARKER, before].join("\n"),
			new Map([["reviews.runs.WorkReadAccess", "reviews.review.WorkReadAccess"]]),
		)[0]?.problems;
	assert.deepEqual(problems(moved), []);
	assert.equal(problems(moved.replace("GetReviewCallTool", "ListReviewCallsTool"))?.length, 1);
});

const javaRoot = "server/application/src/main/java/de/tum/cit/aet/hephaestus";

void test("a moved Java test keeps its old import but cannot add another refused use", (t) => {
	const { gate, git, write } = listGate(t, { "foreign-uses.txt": "# No uses remain." });
	const root = javaRoot.replace("/main/", "/test/");
	const old = `${root}/notifications/subscriptions/OptionsTest.java`;
	const moved = `${root}/notifications/subscriptions/email/OptionsTest.java`;
	const source = `package de.tum.cit.aet.hephaestus.notifications.subscriptions;
import de.tum.cit.aet.hephaestus.notifications.delivery.Email;
class OptionsTest {
    private final Email email = new Email();
    String address() {
        return email.address();
    }
}
`;
	write(
		MODULE_MAP,
		"notifications\t-\tNotices\nnotifications/subscriptions\tnotifications\tOptions\nnotifications/delivery\tnotifications notifications/subscriptions\tSend",
	);
	write(old, source);
	write(old.replace("Options", "Choices"), source.replaceAll("Options", "Choices"));
	// Two moves are more than Git compares on its own here, as in a rename of many files.
	git("config", "diff.renameLimit", "1");
	git("add", "--all");
	git("commit", "--quiet", "-m", "record imports");
	git("rm", old, old.replace("Options", "Choices"));
	const changed = source.replace("subscriptions;", "subscriptions.email;");
	write(moved, changed);
	write(moved.replace("Options", "Choices"), changed.replaceAll("Options", "Choices"));
	git("add", "--all");
	const kept = gate();
	assert.ok(kept.passed, kept.output);
	write(
		moved,
		changed.replace(
			"class OptionsTest",
			"import de.tum.cit.aet.hephaestus.notifications.delivery.Sender;\nclass OptionsTest",
		),
	);
	const result = gate();
	assert.match(result.output, /cannot use notifications\.delivery\.Sender/u);
	assert.doesNotMatch(result.output, /cannot use notifications\.delivery\.Email/u);
});

void test("a moved test helper keeps its test callers but cannot rename a production dependency", (t) => {
	const root = javaRoot.replace("/main/", "/test/");
	const before = "mentoring.conversations.together";
	const after = "mentoring.feedback.plans";
	const caller = `${root}/reviews/privacy/ErasureTest.java`;
	const helper = `${root}/${before.replaceAll(".", "/")}/PlannedWords.java`;
	const entry = `reviews -> de.tum.cit.aet.hephaestus.${before}.PlannedWords`;
	const name = "foreign-uses.txt";
	const { gate, git, write, list } = listGate(t, { [name]: entry });
	write(
		MODULE_MAP,
		"reviews\t-\tReviews\nreviews/privacy\treviews\tErasure\nmentoring\treviews\tMentoring",
	);
	const source = `package de.tum.cit.aet.hephaestus.${before};
public record PlannedWords(String text) {
    public static PlannedWords example() {
        return new PlannedWords("hello");
    }
}
`;
	const testSource = `import de.tum.cit.aet.hephaestus.${before}.PlannedWords;`;
	write(helper, source);
	write(caller, testSource);
	git("add", "--all");
	git("commit", "--quiet", "-m", "record test helper");
	git("update-ref", "refs/remotes/origin/main", "HEAD");
	git("rm", helper);
	write(`${root}/${after.replaceAll(".", "/")}/PlannedWords.java`, source.replace(before, after));
	write(caller, testSource.replace(before, after));
	git("add", "--all");
	const moved = gate();
	assert.ok(moved.passed, moved.output);
	list(name, entry.replace(before, after));
	assert.match(gate().output, /cannot take/u);
	list(name, entry);
	write(`${root}/reviews/privacy/OtherTest.java`, testSource.replace(before, after));
	assert.match(
		gate().output,
		/OtherTest\.java cannot use mentoring\.feedback\.plans\.PlannedWords/u,
	);
});

void test("a hidden type can move only with the same caller and without its old entry", (t) => {
	const name = "foreign-uses.txt";
	const old = "mentoring -> de.tum.cit.aet.hephaestus.reviews.checks.Check";
	const moved = old.replace(".Check", ".Result");
	const { gate, git, write, list } = listGate(t, { [name]: old });
	const file = `${javaRoot}/reviews/checks/Check.java`;
	write(file, "package de.tum.cit.aet.hephaestus.reviews.checks;\nclass Check {}\n");
	git("add", "--all");
	git("commit", "--quiet", "-m", "record hidden type");
	git("update-ref", "refs/remotes/origin/main", "HEAD");
	list(name, moved);
	assert.match(gate().output, /cannot take/u);
	git("mv", file, file.replace("Check.java", "Result.java"));
	write(
		file.replace("Check.java", "Result.java"),
		"package de.tum.cit.aet.hephaestus.reviews.checks;\nclass Result {}\n",
	);
	assert.ok(gate().passed);
	list(name, moved, old);
	assert.match(gate().output, /grew from 1 to 2/u);
	list(name, moved, moved.replace("mentoring", "profile"));
	assert.match(gate().output, /grew from 1 to 2/u);
	list(name, moved.replace("mentoring", "profile"));
	assert.match(gate().output, /cannot take/u);
});

void test("a renamed Git dependency must have existed throughout the pull request", (t) => {
	const { gate, list, git, write } = listGate(t, { "foreign-uses.txt": "# No uses remain." });
	const name = "server-parts.txt";
	const old =
		"context.entities.items.integrations.scm.git.GitCommits -> context.integrations.git.commit.CommitDetails | Context";
	const moved = old.replace(".commit.", ".entities.");
	const file = `${javaRoot}/context/integrations/git/commit/CommitDetails.java`;
	write(file, "class CommitDetails {}");
	list(name, old);
	git("add", "--all");
	git("commit", "--quiet", "-m", "record Git calls");
	git("rm", file);
	write(file.replace("/commit/", "/entities/"), "class CommitDetails {}");
	git("add", "--all");
	list(name, moved);
	assert.ok(gate().passed);
	git("commit", "--quiet", "-am", "move commit details");
	assert.ok(gate().passed);
	list(name, old);
	assert.match(gate().output, /cannot take/u);
	list(name);
	git("commit", "--quiet", "-am", "remove the call");
	list(name, moved);
	assert.match(gate().output, /cannot take/u);
});

void test("a lone carriage return cannot hide an entry in a comment", () => {
	const name = "foreign-uses.txt";
	assert.throws(() => baselineCount(name, `${DEBT_MARKER}\n# x\rpractices`), /carriage return/u);
	assert.throws(() => baselineCount(name, `${DEBT_MARKER}\rpractices\n`), /carriage return/u);
	assert.equal(baselineCount(name, `${DEBT_MARKER}\r\n# why\r\npractices\r\n`)[0]?.total, 1);
});

function check(source: string, base?: string) {
	const [result] = baselineCount("calls.txt", `${DEBT_MARKER}\n${source}`, base);
	assert.ok(result);
	return result;
}

void test("entries exclude comments and reasons with another separator", () => {
	const result = check("# comment\n\na -> b | required for intake\nc#field | API contract | v2");
	assert.equal(result.total, 2);
	assert.deepEqual(result.problems, []);
});

void test("a new list requires a reason on every entry", () => {
	const result = check("first | explained\nsecond\nthird |   \n# comment");
	assert.equal(result.problems.length, 2);
	assert.match(result.problems[0] ?? "", /calls\.txt:3: second/u);
	assert.match(result.problems[1] ?? "", /calls\.txt:4: third/u);
});

void test("deleting debt cannot pay for an unexplained new key", () => {
	const base = `${DEBT_MARKER}\nremoved\nkept`;
	assert.equal(check("added\nkept", base).problems.length, 1);
	assert.deepEqual(check("added | required for intake\nkept | two consumers", base).problems, []);
});

void test("unchanged and removed legacy entries need no new reason", () => {
	const base = "kept\nlower\nremoved";
	assert.deepEqual(check("lower\nkept", base), { baseline: "calls", total: 2, problems: [] });
	assert.deepEqual(check("", base).problems, []);
});

void test("duplicate keys are refused", () => {
	assert.throws(() => check("a\na | second copy", "a"), /duplicate entry/u);
});

void test("the marker selects the list and cannot be removed to hide growth", () => {
	const base = `${DEBT_MARKER}\nFirst`;
	assert.equal(isDebt(base), true);
	assert.equal(isDebt("# an allowlist with reasons\nentry"), false);
	assert.throws(() => baselineCount("calls.txt", "First", base), /restore the first line/u);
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
		baseline("kept", "other", "removed");
		commit("baseline");
		git("branch", "work");
		baseline("kept", "other");
		commit("main reduces the debt");
		git("update-ref", "refs/remotes/origin/main", "HEAD");
		git("switch", "--quiet", "work");
		commit("unrelated work");

		const stale = commandLine();
		assert.equal(stale.status, 0, stale.stderr);
		assert.match(stale.stdout, /calls: 3/u);
		const named = commandLine("refs/remotes/origin/main");
		assert.equal(named.status, 1, "PR_BASE_SHA has priority");
		assert.match(named.stderr, /removed/u);

		baseline("kept", "other", "removed", "added");
		const grown = commandLine();
		assert.equal(grown.status, 1);
		assert.match(grown.stderr, /added/u);
		assert.doesNotMatch(grown.stderr, /removed/u);

		const gate = () => gateOn(checkout);

		baseline("kept", "other", "removed", "added | reason");
		assert.match(gate().output, /calls.txt grew from 3 to 4/u);
		baseline("kept", "other", "removed");

		const foreign = (...uses: string[]) =>
			writeFileSync(
				path.join(checkout, BASELINE_DIRECTORY, "foreign-uses.txt"),
				[DEBT_MARKER, "# Why these uses are here.", ...uses].join("\n"),
			);
		foreign("A -> B");
		commit("a list that only shrinks");
		git("update-ref", "refs/remotes/origin/main", "HEAD");
		foreign("A -> B", "A -> integration.slack.B");
		assert.match(gate().output, /foreign-uses\.txt grew from 1 to 2/u);
		foreign("A -> integration.slack.B");
		assert.match(gate().output, /cannot take A -> integration.slack.B/u);
		foreign();
		assert.ok(gate().passed, "a shorter list");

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
	return { gate, removeList, list, git, write };
}

void test("a list with only a header and comments can be deleted", (t) => {
	const { gate, removeList } = listGate(t, { "foreign-uses.txt": "# No uses remain." });
	removeList("foreign-uses.txt");
	const result = gate();
	assert.ok(result.passed, result.output);
	assert.doesNotMatch(result.output, /foreign-uses/u);
});

void test("an unchanged list still counts its entries", (t) => {
	const { gate } = listGate(t, { "foreign-uses.txt": "A -> B" });
	const result = gate();
	assert.ok(result.passed, result.output);
	assert.match(result.output, /foreign-uses: 1/u);
});

for (const name of [
	"server-parts.txt",
	"review-cases.txt",
	"learning-workflows.txt",
	"server-tables.txt",
	"server-database.txt",
]) {
	void test(`the first committed ${name} freezes its keys within the same pull request`, (t) => {
		const { gate, list, git } = listGate(t, { "foreign-uses.txt": "# No uses remain." });

		list(name, "existing | first move", "second | first move");
		git("add", "--all");
		git("commit", "--quiet", "-m", "record web imports");
		list(name, "existing | first move");
		assert.ok(gate().passed);
		git("commit", "--quiet", "-am", "remove second import");
		list(name, "added | has a reason");
		assert.match(gate().output, /cannot take added/u);
		git("commit", "--quiet", "-am", "add an exception");
		assert.match(gate().output, /cannot take added/u);
		list(name, "second | bring back a removed import");
		assert.match(gate().output, /cannot take second/u);
	});
}

void test("a new list that replaces a similar one freezes its keys too", (t) => {
	const entry = "existing | owner";
	const { gate, list, removeList, git } = listGate(t, { "foreign-uses.txt": entry });

	removeList("foreign-uses.txt");
	list("server-tables.txt", entry);
	git("add", "--all");
	git("commit", "--quiet", "-m", "replace the list");
	list("server-tables.txt", entry, "added | owner");
	assert.match(gate().output, /cannot take added/u);
});
