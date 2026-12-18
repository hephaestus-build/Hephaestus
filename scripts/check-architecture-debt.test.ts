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

import { growth, ownerOf, verifyDirections, verticalCounts } from "./lib/vertical-dependencies.ts";

void test("target rules reject cycles, missing owners and new links even at a flat total", () => {
	assert.throws(() => verifyDirections({ work: ["reviews"], reviews: ["work"] }), /cycle/u);
	assert.throws(() => verifyDirections({ work: ["missing"] }), /Unknown vertical/u);
	assert.throws(() => ownerOf("unassigned/Class.java"), /Assign an owner/u);
	assert.equal(ownerOf("integration/scm/gitlab/Sync.java"), "adapter:gitlab");
	assert.deepEqual(
		growth(
			new Map([["a", 2]]),
			new Map([
				["a", 1],
				["b", 1],
			]),
		),
		["b grew from 0 to 1"],
	);
	assert.deepEqual(growth(new Map([["a", 2]]), new Map([["a", 2]])), []);
});

void test("source links include inlined constants, internal imports, repository calls and literal SQL", () => {
	const counts = verticalCounts([
		{ relative: "workspace/package-info.java", source: "@ApplicationModule" },
		{ relative: "account/package-info.java", source: "@ApplicationModule" },
		{
			relative: "account/db/PersonRepository.java",
			source:
				'@Table(name = "person") interface PersonRepository extends JpaRepository<Person, Long> {}',
		},
		{
			relative: "workspace/Entry.java",
			source: [
				"import de.tum.cit.aet.hephaestus.account.db.PersonRepository;",
				"import static de.tum.cit.aet.hephaestus.account.db.PersonRepository.LIMIT;",
				"PersonRepository people; void action(){ people.save(row); }",
				'String sql = "UPDATE person SET active = true";',
				'// people.save(row); "delete from person"',
				'String example = "people.save(row)";',
			].join("\n"),
		},
	]);
	assert.equal(counts.get("module workspace -> account"), 1);
	assert.equal(counts.get("internal-import workspace -> account"), 2);
	assert.equal(counts.get("allowed workspaces -> accounts"), 1);
	assert.equal(counts.get("repository workspaces -> accounts save"), 1);
	assert.equal(counts.get("sql workspaces -> accounts person"), 1);
});

function repositoryCalls(calls: string): Map<string, number> {
	return verticalCounts([
		{
			relative: "workspace/Sync.java",
			source: `import de.tum.cit.aet.hephaestus.account.db.ChangeRepository;
				import de.tum.cit.aet.hephaestus.account.db.ReadRepository;
				class Sync {
					ChangeRepository changes;
					ReadRepository reads;
					void sync() { ${calls} }
				}`,
		},
		{
			relative: "account/db/ChangeRepository.java",
			source: `interface ChangeRepository extends JpaRepository<Change, Long> {
				@Modifying(clearAutomatically = true)
				@Transactional
				@Query(value = "UPDATE git_commit SET author_id = 1", nativeQuery = true)
				int bulkUpdateAuthorIdByEmail(String email);
				@Query("UPDATE Issue i SET i.deleted = true")
				@org.springframework.data.jpa.repository.Modifying
				void tombstoneIssueOfNativeId(long id);
				long deleteAllByOwnerId(long id);
				void removeByOwnerId(long id);
			}`,
		},
		{
			relative: "account/db/ReadRepository.java",
			source: `interface ReadRepository extends Repository<Change, Long> {
				// @Modifying
				int bulkUpdateAuthorIdByEmail(String email);
				@Query("SELECT c FROM Change c WHERE c.updated = true")
				List<Change> updatedChanges();
			}`,
		},
	]);
}

for (const method of ["bulkUpdateAuthorIdByEmail", "tombstoneIssueOfNativeId"]) {
	void test(`an existing @Modifying declaration catches a new ${method} call`, () => {
		const before = repositoryCalls("reads.bulkUpdateAuthorIdByEmail(email);");
		assert.equal(
			before.get("repository workspaces -> accounts bulkUpdateAuthorIdByEmail"),
			undefined,
		);
		const after = repositoryCalls(
			`reads.bulkUpdateAuthorIdByEmail(email); changes.${method}(value);`,
		);
		assert.deepEqual(growth(before, after), [
			`repository workspaces -> accounts ${method} grew from 0 to 1`,
		]);
	});
}

void test("repository writes include inherited save and derived deletes but exclude a read with a write prefix", () => {
	const before = repositoryCalls("changes.save(row);");
	const after = repositoryCalls(`
		changes.save(row);
		changes.save(next);
		changes.deleteAllByOwnerId(id);
		changes.removeByOwnerId(id);
		reads.updatedChanges();
	`);
	assert.deepEqual(growth(before, after), [
		"repository workspaces -> accounts save grew from 1 to 2",
		"repository workspaces -> accounts deleteAllByOwnerId grew from 0 to 1",
		"repository workspaces -> accounts removeByOwnerId grew from 0 to 1",
	]);
});

void test("a qualified constant restores the reverse link even without an import", () => {
	const member = "de.tum.cit.aet.hephaestus.integration.outline.webhook.Controller.ROUTE";
	const measure = (value: string) =>
		verticalCounts([
			{ relative: "integration/core/package-info.java", source: "@ApplicationModule" },
			{ relative: "integration/outline/package-info.java", source: "@ApplicationModule" },
			{ relative: "integration/outline/webhook/Controller.java", source: "class Controller {}" },
			{
				relative: "integration/core/handler/Event.java",
				source: `String header = ${value}; // ${member}`,
			},
		]);
	const base = measure(`"${member}"`);
	const edge = "module integration.core -> integration.outline";
	assert.equal(base.has(edge), false);
	for (const reference of [member, member.replace(".webhook", " /* comment */ .\n webhook")]) {
		assert.ok(growth(base, measure(reference)).includes(`${edge} grew from 0 to 1`));
	}
});

const privateReferences = (caller: string, type: string) =>
	verticalCounts([
		{ relative: "workspace/package-info.java", source: "@ApplicationModule" },
		{ relative: "account/package-info.java", source: "@ApplicationModule" },
		{ relative: "account/db/Person.java", source: "class Person {}" },
		{ relative: "account/db/Grant.java", source: "class Grant {}" },
		{
			relative: `workspace/${caller}.java`,
			source: `import static de.tum.cit.aet.hephaestus.account.db.${type}.KEY;`,
		},
	]);

void test("a private dependency cannot move to another caller or target at the same total", () => {
	const base = privateReferences("Reader", "Person");
	for (const next of [
		privateReferences("Reader", "Grant"),
		privateReferences("Writer", "Person"),
	]) {
		assert.equal(next.get("internal-import workspace -> account"), 1);
		assert.match(
			growth(base, next).join("\n"),
			/private-link workspace\.(?:Reader|Writer) -> account\.db\.(?:Grant|Person)/u,
		);
	}
});

void test("the private link names the nested declaration, even for an inlined field", () => {
	const root = "de.tum.cit.aet.hephaestus.account.db.Account";
	const read = (member: string, extra = "") =>
		verticalCounts([
			{ relative: "workspace/package-info.java", source: "@ApplicationModule" },
			{ relative: "account/package-info.java", source: "@ApplicationModule" },
			{
				relative: "account/db/Account.java",
				source: `class Account {
					record First(long id) {}
					record Second(long id) { static final int LIMIT = 7; }
					@NamedInterface("auth-types")
					public enum Status { ACTIVE }
					class Nested { record Id(long id) {} }
				}`,
			},
			{ relative: "workspace/Reader.java", source: `import ${root}.${member};\n${extra}` },
		]);
	const first = read("First");
	for (const next of [read("Second"), read("First", `int limit = ${root}.Second.LIMIT;`)]) {
		assert.match(
			growth(first, next).join("\n"),
			/private-link workspace\.Reader -> account\.db\.Account\.Second grew/u,
		);
	}
	assert.equal(
		read("Nested.Id").get("private-link workspace.Reader -> account.db.Account.Nested.Id"),
		1,
	);
	assert.equal(read("Status").has("internal-import workspace -> account"), false);
	assert.equal(read("Second").get("internal-import workspace -> account"), 1);
});

void test("an unchanged enclosing import cannot hide a different member type", () => {
	const root = "de.tum.cit.aet.hephaestus.account.db.Account";
	const read = (expression: string) =>
		verticalCounts([
			{ relative: "workspace/package-info.java", source: "@ApplicationModule" },
			{ relative: "account/package-info.java", source: "@ApplicationModule" },
			{
				relative: "account/db/Account.java",
				source: `class Account {
					static class First { static final int LIMIT = 7; }
					static class Second { static final int LIMIT = 8; }
					@NamedInterface("api") static class Published { static final int LIMIT = 9; }
				}`,
			},
			{
				relative: "workspace/Reader.java",
				source: `import ${root};
					class Reader { int n = Account. /* selections */ ${expression}.LIMIT; }`,
			},
		]);
	const exposed = read("Published");
	assert.equal(exposed.has("private-link workspace.Reader -> account.db.Account.Published"), false);
	for (const before of [read("First"), exposed]) {
		assert.deepEqual(growth(before, read("Second")), [
			"private-link workspace.Reader -> account.db.Account.Second grew from 0 to 1",
		]);
	}
});

void test("a type-use annotation cannot hide a private member swap under the same import", () => {
	const root = "de.tum.cit.aet.hephaestus.integration.scm.domain.issue.Issue";
	const read = (member: string) =>
		verticalCounts([
			{ relative: "workspace/package-info.java", source: "@ApplicationModule" },
			{ relative: "integration/scm/package-info.java", source: "@ApplicationModule" },
			{
				relative: "integration/scm/domain/issue/Issue.java",
				source: "class Issue { enum UnstoredNotes {} enum StateReason {} }",
			},
			{
				relative: "workspace/Reader.java",
				source: `import ${root};
					record Detail(Issue.${member} value) {}`,
			},
		]);
	const before = read("@Nullable UnstoredNotes");
	const after = read("@Nullable StateReason");
	assert.deepEqual(growth(before, after), [
		"private-link workspace.Reader -> integration.scm.domain.issue.Issue.StateReason grew from 0 to 1",
	]);
	assert.deepEqual(after, read("StateReason"));
	assert.deepEqual(after, read(" /* gap */ @org.jspecify.annotations.NonNull StateReason"));
});

void test("private SCM review members shrink per caller regardless of the nullness marker", () => {
	const root = "de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequest.RequestedReviewer";
	const read = (fields: string) =>
		verticalCounts([
			{ relative: "activity/package-info.java", source: "@ApplicationModule" },
			{ relative: "integration/scm/package-info.java", source: "@ApplicationModule" },
			{
				relative: "integration/scm/domain/pullrequest/RequestedReviewer.java",
				source: "class RequestedReviewer { enum ReviewState {} }",
			},
			{
				relative: "activity/overview/WorkItemQueryRepository.java",
				source: `import ${root};
					class WorkItemQueryRepository { ${fields} }`,
			},
		]);
	const once = read("RequestedReviewer.@Nullable ReviewState state;");
	const twice = read(
		"RequestedReviewer.ReviewState state; RequestedReviewer.@NonNull ReviewState other;",
	);
	assert.equal(once.get("private-scm-review-members"), 1);
	assert.deepEqual(twice, once);
	assert.deepEqual(growth(once, read("")), []);
	assert.ok(growth(read(""), once).includes("private-scm-review-members grew from 0 to 1"));
});

void test("one published operation leaves its repository and enclosing types private", () => {
	const counts = verticalCounts([
		{ relative: "workspace/package-info.java", source: "@ApplicationModule" },
		{ relative: "account/package-info.java", source: "@ApplicationModule" },
		{ relative: "account/db/Link.java", source: '@NamedInterface("link")\npublic class Link {}' },
		{
			relative: "account/db/Row.java",
			source: 'public class Row {\n    @NamedInterface("id") record Id(long id) {} }',
		},
		{ relative: "account/db/Store.java", source: '/** @NamedInterface("store") */ class Store {}' },
		{
			relative: "workspace/Entry.java",
			source: ["Link", "Row", "Store"]
				.map((name) => `import de.tum.cit.aet.hephaestus.account.db.${name};`)
				.join("\n"),
		},
	]);
	assert.equal(counts.get("internal-import workspace -> account"), 2);
	assert.equal(counts.get("allowed workspaces -> accounts"), 3);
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
		mkdirSync(path.join(root, "server/application/src/main/java/de/tum/cit/aet/hephaestus"), {
			recursive: true,
		});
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
		git("update-ref", "-d", "refs/remotes/origin/main");
		const missing = gate();
		assert.notEqual(missing.status, 0);
		assert.match(missing.stderr, /base origin\/main is unavailable/u);
	} finally {
		rmSync(root, { recursive: true, force: true });
	}
});
