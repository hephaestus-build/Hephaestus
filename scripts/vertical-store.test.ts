import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import path from "node:path";
import { test } from "node:test";

import { baselineCount, projectedBaselines } from "./check-architecture-debt.ts";
import { environmentWithoutGitRepository } from "./lib/git-environment.ts";
import { writeChanges } from "./vertical-trees.ts";
import { testRoot } from "./verticals/paths.ts";
import { main, plan, recipe, root } from "./verticals/plan.ts";
import { prove } from "./verticals/proof.ts";
import { BASELINE_DIRECTORY, DEBT_MARKER, projectStores } from "./verticals/store.ts";

const directory = `${BASELINE_DIRECTORY}/`;
const bypasses = `${directory}workspace-agnostic-bypasses.txt`;
const reads = `${directory}legacy-native-table-reads.txt`;
const keys = `${directory}legacy-foreign-keys.txt`;
const splitKeys = `${directory}split-foreign-keys.txt`;
const providers = `${directory}provider-coupling.txt`;
const schedules = `${directory}domain-schedules.txt`;
const dead = `${directory}dead-stores.txt`;
const frozen = `${directory}verticals/accounts.txt`;
const privateScm = `${directory}private-scm-review-members.txt`;
const legacyScm = `${directory}legacy-scm-members.txt`;
const old = `${root}.account.Reader`;
const moved = `${root}.accounts.Reader`;
const entity = `${root}.core.auth.Person`;
const target = `${root}.accounts.core.auth.Person`;
const reason = ` | keep ${old} x9 | $1`;

const before = new Map([
	[`${main}account/Reader.java`, `package ${root}.account;\nclass Reader {}\n`],
	[
		`${main}core/auth/Person.java`,
		`package ${root}.core.auth;\n@Entity @Table(name = "person") class Person {}\n`,
	],
	[
		`${main}workspace/Team.java`,
		`package ${root}.workspace;\n@Entity @Table(name = "team") class Team {}\n`,
	],
	[bypasses, `# ${old}\r\n${old}$Nested.find(${entity}, java.lang.Long)\r\n`],
	[dead, `${DEBT_MARKER}\n${entity}${reason}\n`],
	[schedules, `${DEBT_MARKER}\n${old}.tick${reason}\n`],
	[providers, `${DEBT_MARKER}\n${old.replaceAll(".", "/")}.java GITHUB x2${reason}\n`],
	[
		reads,
		`${DEBT_MARKER}\naccount ${old} reads team of workspace x2\nworkspace ${root}.workspace.Team reads person of core x3\n`,
	],
	[keys, `${DEBT_MARKER}\nfk: person (core) -> team (workspace)\n`],
	[splitKeys, `${DEBT_MARKER}\nsplit: team (workspace) -> person (core)${reason}\n`],
	[frozen, `${DEBT_MARKER}\n# scope: projected\naccounts.Reader -> reviews.Other\n`],
	[privateScm, `${DEBT_MARKER}\naccount.Reader -> workspace.Team$State${reason}\n`],
	[legacyScm, `${DEBT_MARKER}\nworkspace.Team -> core.auth.Person$Nested${reason}\n`],
]);
const move = plan("pilot", before);
const expected = new Map([
	[bypasses, `# ${old}\n${moved}$Nested.find(${target}, java.lang.Long)\n`],
	[dead, `${DEBT_MARKER}\n${target}${reason}\n`],
	[schedules, `${DEBT_MARKER}\n${moved}.tick${reason}\n`],
	[providers, `${DEBT_MARKER}\n${moved.replaceAll(".", "/")}.java GITHUB x2${reason}\n`],
	[
		reads,
		`${DEBT_MARKER}\naccounts ${moved} reads team of workspace x2\nworkspace ${root}.workspace.Team reads person of accounts x3\n`,
	],
	[keys, `${DEBT_MARKER}\nfk: person (accounts) -> team (workspace)\n`],
	[splitKeys, `${DEBT_MARKER}\nsplit: team (workspace) -> person (accounts)${reason}\n`],
	[privateScm, `${DEBT_MARKER}\naccounts.Reader -> workspace.Team$State${reason}\n`],
	[legacyScm, `${DEBT_MARKER}\nworkspace.Team -> accounts.core.auth.Person$Nested${reason}\n`],
]);
const after = new Map([...before, ...expected, ...move.create]);
for (const [file, dest] of move.paths) {
	const source = before.get(file);
	assert.ok(source !== undefined);
	after.delete(file);
	after.set(
		dest,
		source.replace(".account;", ".accounts;").replace(".core.auth;", ".accounts.core.auth;"),
	);
}

void test("the recipe and proof preserve counts, reasons, comments, nested types and both sides of reads", () => {
	assert.deepEqual(move.names.blocked, []);
	assert.deepEqual(projectStores(before, move.paths), expected);
	assert.deepEqual(new Set(move.external), new Set(expected.keys()));
	for (const [file, result] of expected) {
		assert.equal(move.names.edits.get(file)?.get(before.get(file) ?? ""), result);
	}
	assert.match(recipe(move), /architecture\/workspace-agnostic-bypasses\.txt/u);
	const proof = prove(before, after, move);
	assert.ok(proof.ok, proof.remainder.join("\n"));
	assert.deepEqual(plan("pilot", after).external, []);
});

void test("the proof rejects stale, additional, replaced or removed exemptions and unrelated bytes", () => {
	for (const [file, from, to] of [
		[bypasses, moved, old],
		[bypasses, moved, `${moved}\n${moved}`],
		[bypasses, "$Nested", "$Replacement"],
		[dead, reason, " | different"],
		[schedules, ".tick", ".other"],
		[providers, "GITHUB", "GITLAB"],
		[reads, "x2", "x1"],
		[reads, "x3", "x4 | explained"],
		[keys, "team", "other"],
		[privateScm, "accounts.Reader", "account.Reader"],
		[legacyScm, "$Nested", "$Other"],
		[frozen, "projected", "declared"],
		[frozen, "accounts.Reader -> reviews.Other\n", ""],
	] as const) {
		const actual = new Map(after);
		const body = actual.get(file);
		assert.ok(body !== undefined);
		actual.set(
			file,
			body.replace(from, () => to),
		);
		assert.equal(prove(before, actual, move).ok, false, `${file}: ${from}`);
	}
});

void test("a recipe edit cannot authorize a different exemption", () => {
	const altered = plan("pilot", before);
	const extra = `${expected.get(bypasses) ?? ""}${moved}\n`;
	altered.names.edits.get(bypasses)?.set(before.get(bypasses) ?? "", extra);
	assert.equal(prove(before, new Map(after).set(bypasses, extra), altered).ok, false);
});

void test("unknown types, ambiguous table owners and duplicate projected entries stop the plan", () => {
	assert.throws(
		() =>
			plan(
				"pilot",
				new Map(before).set(privateScm, `${DEBT_MARKER}\naccount.Reader -> missing.Type`),
			),
		/Unresolved/u,
	);
	assert.throws(() => plan("pilot", new Map(before).set(bypasses, `${old}Missing`)), /Unresolved/u);
	assert.throws(() => plan("pilot", new Map(before).set(bypasses, `${old}\n${old}`)), /duplicate/u);
	const conflict = new Map(before).set(
		`${main}core/Other.java`,
		'@Entity @Table(name = "person") class Other {}',
	);
	assert.throws(() => plan("pilot", conflict), /Unresolved table owner/u);
});

void test("the shrink-only gate compares projected keys individually, including counts on each end", () => {
	const projected = expected.get(reads);
	assert.ok(projected !== undefined);
	function check(source: string) {
		const [count] = baselineCount(
			"legacy-native-table-reads.txt",
			source,
			before.get(reads),
			projected,
		);
		assert.ok(count);
		return count.problems;
	}
	assert.deepEqual(check(projected), []);
	assert.deepEqual(check(projected.replace("x2", "x1")), []);
	assert.equal(check(projected.replace("x2", "x1").replace("x3", "x4 | reason")).length, 1);
	assert.equal(check(projected.replace("team", "other")).length, 1);
	assert.equal(check(projected.replace("person of accounts", "person of core")).length, 1);
});

void test("a CRLF checkout and an LF index project the same store and still reject replacements", () => {
	const lf = new Map(before).set(bypasses, before.get(bypasses)?.replaceAll("\r\n", "\n") ?? "");
	assert.deepEqual(projectStores(lf, move.paths), projectStores(before, move.paths));
	const crlf = after.get(bypasses)?.replaceAll("\n", "\r\n") ?? "";
	const checkout = new Map(after).set(bypasses, crlf);
	assert.ok(prove(lf, checkout, plan("pilot", lf)).ok);
	checkout.set(bypasses, crlf.replace("$Nested", "$Replacement"));
	assert.equal(prove(lf, checkout, plan("pilot", lf)).ok, false);
});

void test("the gate requires the source to disappear and its mapped destination to arrive", (t) => {
	mkdirSync(".context", { recursive: true });
	const cwd = mkdtempSync(path.resolve(".context", "store-"));
	t.after(() => rmSync(cwd, { force: true, recursive: true }));
	const git = (...args: string[]) =>
		execFileSync("git", args, {
			cwd,
			env: environmentWithoutGitRepository(),
			encoding: "utf8",
		}).trim();
	git("init", "--quiet");
	git("config", "core.autocrlf", "true");
	writeChanges(cwd, new Map(), before, [...before.keys()]);
	mkdirSync(path.join(cwd, main, "unrelated"));
	const unrelated = path.join(cwd, main, "unrelated/UnmappedFile.java");
	writeFileSync(unrelated, "class UnmappedFile {}");
	git("add", "server");
	const base = git("write-tree");
	rmSync(unrelated);
	writeChanges(cwd, before, after, move.external);
	assert.deepEqual(projectedBaselines(cwd, base), expected);
	const original = `${main}account/Reader.java`;
	writeFileSync(path.join(cwd, original), before.get(original) ?? "");
	assert.equal(projectedBaselines(cwd, base).has(schedules), false);
	rmSync(path.join(cwd, original));
	writeFileSync(path.join(cwd, main, "accounts/Reader.java"), "package wrong;\nclass Reader {}\n");
	assert.equal(projectedBaselines(cwd, base).has(schedules), false);
});

void test("a former root loses its table label only when the moved descriptor drops the module", () => {
	const descriptor = `${main}productfeedback/package-info.java`;
	const product = `${main}productfeedback/ProductFeedback.java`;
	const split = `${directory}split-native-table-reads.txt`;
	const stored = `${DEBT_MARKER}\naccount ${old} reads product_feedback of productfeedback x2\n`;
	const files = new Map(before)
		.set(descriptor, "@ApplicationModule package productfeedback;")
		.set(product, '@Table(name = "product_feedback") class ProductFeedback {}')
		.set(reads, stored)
		.set(split, stored);
	const paths = new Map([
		[descriptor, `${main}operations/productfeedback/package-info.java`],
		[product, `${main}operations/productfeedback/ProductFeedback.java`],
	]);
	const planned = projectStores(files, paths);
	const closed = projectStores(files, paths, (file) => {
		assert.equal(file, paths.get(descriptor));
		return "/** @ApplicationModule */ package operations.productfeedback;";
	});
	for (const file of [reads, split]) {
		assert.equal(
			planned.get(file),
			stored.replace("of productfeedback", "of operations.productfeedback"),
		);
		assert.equal(closed.get(file), stored.replace("of productfeedback", "of operations"));
	}
});

void test("only explicit native table assignments survive without a mapped entity", () => {
	const file = `${testRoot}architecture/TableOwners.java`;
	const native = `${DEBT_MARKER}\naccount ${old} reads hidden_activity of core x2\n`;
	const files = new Map(before)
		.set(
			file,
			'static final Map<String, String> NATIVE_TABLES = Map.of("hidden_activity", "core");',
		)
		.set(reads, native);
	assert.equal(
		projectStores(files, move.paths).get(reads),
		native.replace(`account ${old}`, `accounts ${moved}`),
	);
	for (const changed of [
		native.replace("of core", "of agent"),
		native.replace("hidden_activity", "another_table"),
	]) {
		assert.throws(
			() => projectStores(new Map(files).set(reads, changed), move.paths),
			/Unresolved table owner/u,
		);
	}
});
