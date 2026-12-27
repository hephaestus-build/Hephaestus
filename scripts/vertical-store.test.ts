import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import path from "node:path";
import { test } from "node:test";

import { baselineCount, projectedBaselines } from "./check-architecture-debt.ts";
import { environmentWithoutGitRepository } from "./lib/git-environment.ts";
import { writeChanges } from "./vertical-trees.ts";
import { packageName, testRoot } from "./verticals/paths.ts";
import { main, plan, root } from "./verticals/plan.ts";
import { prove } from "./verticals/proof.ts";
import { BASELINE_DIRECTORY, DEBT_MARKER, projectStores } from "./verticals/store.ts";

const directory = `${BASELINE_DIRECTORY}/`;
const members = `${directory}member-uses.txt`;
const uses = `${directory}legacy-entity-uses.txt`;
const providers = `${directory}provider-coupling.txt`;
const schedules = `${directory}domain-schedules.txt`;
const dead = `${directory}dead-stores.txt`;
const frozen = `${directory}verticals/accounts.txt`;
const privateScm = `${directory}private-scm-review-members.txt`;
const legacyScm = `${directory}legacy-scm-members.txt`;
const old = `${root}.account.Reader`;
const moved = `${root}.accounts.Reader`;
const entity = `${root}.core.auth.Person`;
const target = `${root}.accounts.auth.Person`;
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
	[members, `${DEBT_MARKER}\r\n# ${old}\r\n${old}$Nested.find(${entity}, java.lang.Long)\r\n`],
	[dead, `${DEBT_MARKER}\n${entity}${reason}\n`],
	[schedules, `${DEBT_MARKER}\n${old}.tick${reason}\n`],
	[providers, `${DEBT_MARKER}\n${old.replaceAll(".", "/")}.java GITHUB x2${reason}\n`],
	[
		uses,
		`${DEBT_MARKER}\n${old} -> ${root}.workspace.Team x2\n${root}.workspace.Team -> ${entity} x3\n`,
	],
	[frozen, `${DEBT_MARKER}\n# scope: projected\naccounts.Reader -> reviews.Other\n`],
	[privateScm, `${DEBT_MARKER}\naccount.Reader -> workspace.Team$State${reason}\n`],
	[legacyScm, `${DEBT_MARKER}\nworkspace.Team -> core.auth.Person$Nested${reason}\n`],
]);
const move = plan(before);
const expected = new Map([
	[members, `${DEBT_MARKER}\n# ${old}\n${moved}$Nested.find(${target}, java.lang.Long)\n`],
	[dead, `${DEBT_MARKER}\n${target}${reason}\n`],
	[schedules, `${DEBT_MARKER}\n${moved}.tick${reason}\n`],
	[providers, `${DEBT_MARKER}\n${moved.replaceAll(".", "/")}.java GITHUB x2${reason}\n`],
	[
		uses,
		`${DEBT_MARKER}\n${moved} -> ${root}.workspaces.Team x2\n${root}.workspaces.Team -> ${target} x3\n`,
	],
	[privateScm, `${DEBT_MARKER}\naccounts.Reader -> workspaces.Team$State${reason}\n`],
	[legacyScm, `${DEBT_MARKER}\nworkspaces.Team -> accounts.auth.Person$Nested${reason}\n`],
]);
const after = new Map([...before, ...expected, ...move.create]);
for (const [file, dest] of move.paths) {
	const source = before.get(file);
	assert.ok(source !== undefined);
	after.delete(file);
	after.set(dest, source.replace(packageName(file), packageName(dest)));
}

void test("the plan and proof preserve counts, reasons, comments, nested types and both sides of uses", () => {
	assert.deepEqual(move.names.blocked, []);
	assert.deepEqual(projectStores(before, move.paths), expected);
	assert.deepEqual(new Set(move.external), new Set(expected.keys()));
	for (const [file, result] of expected) {
		assert.equal(move.names.edits.get(file)?.get(before.get(file) ?? ""), result);
	}
	const proof = prove(before, after, move);
	assert.ok(proof.ok, proof.remainder.join("\n"));
	assert.deepEqual(plan(after).external, []);
});

void test("the proof rejects stale, additional, replaced or removed exemptions and unrelated bytes", () => {
	for (const [file, from, to] of [
		[members, moved, old],
		[members, moved, `${moved}\n${moved}`],
		[members, "$Nested", "$Replacement"],
		[dead, reason, " | different"],
		[schedules, ".tick", ".other"],
		[providers, "GITHUB", "GITLAB"],
		[uses, "x2", "x1"],
		[uses, "x3", "x4 | explained"],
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

void test("a planned edit cannot authorize a different exemption", () => {
	const altered = plan(before);
	const extra = `${expected.get(members) ?? ""}${moved}\n`;
	altered.names.edits.get(members)?.set(before.get(members) ?? "", extra);
	assert.equal(prove(before, new Map(after).set(members, extra), altered).ok, false);
});

void test("unknown types and duplicate projected entries stop the plan", () => {
	assert.throws(
		() => plan(new Map(before).set(privateScm, `${DEBT_MARKER}\naccount.Reader -> missing.Type`)),
		/Unresolved/u,
	);
	assert.throws(
		() => plan(new Map(before).set(members, `${DEBT_MARKER}\n${old}Missing`)),
		/Unresolved/u,
	);
	assert.throws(
		() => plan(new Map(before).set(members, `${DEBT_MARKER}\n${old}\n${old}`)),
		/duplicate/u,
	);
});

void test("a list cannot keep the old name of a moved type, without the marker or in a short form", () => {
	const list = `${directory}readers.txt`;
	for (const body of [
		`${old} | why`,
		`account.Reader#find`,
		`${DEBT_MARKER}\naccount.Reader | why`,
	]) {
		assert.throws(() => plan(new Map(before).set(list, body)), /still names/u, body);
	}
	const allowed = `# ${old}\nReader#find | account.Reader read it\nwork.Item`;
	const files = new Map(before)
		.set(`${main}work/Item.java`, `package ${root}.work;\nclass Item {}\n`)
		.set(list, allowed);
	assert.deepEqual(plan(files).names.blocked, []);
});

void test("the shrink-only gate compares projected keys individually, including counts on each end", () => {
	const projected = expected.get(uses);
	assert.ok(projected !== undefined);
	function check(source: string) {
		const [count] = baselineCount("legacy-entity-uses.txt", source, before.get(uses), projected);
		assert.ok(count);
		return count.problems;
	}
	assert.deepEqual(check(projected), []);
	assert.deepEqual(check(projected.replace("x2", "x1")), []);
	assert.equal(check(projected.replace("x2", "x1").replace("x3", "x4 | reason")).length, 1);
	assert.equal(check(projected.replace("workspaces.Team x2", "workspaces.Other x2")).length, 1);
	assert.equal(check(projected.replace(target, entity)).length, 1);
});

void test("a CRLF checkout and an LF index project the same store and still reject replacements", () => {
	const lf = new Map(before).set(members, before.get(members)?.replaceAll("\r\n", "\n") ?? "");
	assert.deepEqual(projectStores(lf, move.paths), projectStores(before, move.paths));
	const crlf = after.get(members)?.replaceAll("\n", "\r\n") ?? "";
	const checkout = new Map(after).set(members, crlf);
	assert.ok(prove(lf, checkout, plan(lf)).ok);
	checkout.set(members, crlf.replace("$Nested", "$Replacement"));
	assert.equal(prove(lf, checkout, plan(lf)).ok, false);
});

void test("an unchanged CRLF store passes proof without a planned edit", () => {
	const source = before.get(frozen);
	assert.ok(source !== undefined);
	const crlf = source.replaceAll("\n", "\r\n");
	const input = new Map(before).set(frozen, crlf);
	const output = new Map(after).set(frozen, crlf);
	const planned = plan(input);
	assert.equal(planned.names.edits.has(frozen), false);
	assert.ok(prove(input, output, planned).ok);
	output.set(frozen, crlf.replace("reviews.Other", "reviews.Replacement"));
	assert.equal(prove(input, output, planned).ok, false);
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
	assert.equal(
		git("show", `${base}:${members}`),
		before.get(members)?.replaceAll("\r\n", "\n").trim(),
	);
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

const tableOwners = `${testRoot}architecture/TableOwners.java`;
const agentDescriptor = `${main}agent/package-info.java`;
const nativeOwner = '"workspace_agent_binding", "agent"';
const nativeSource = `package ${root}.architecture;

import java.util.Map;

class TableOwners {
    static final Map<String, String> NATIVE_TABLES = Map.of(
            ${nativeOwner},
            "other", "core");
    String unrelated = "agent";
}
`;
const nativeFiles = new Map([
	[agentDescriptor, `@org.springframework.modulith.ApplicationModule\npackage ${root}.agent;\n`],
	[tableOwners, nativeSource],
]);

void test("native ownership follows the module descriptor even without a baseline", () => {
	const planned = plan(nativeFiles);
	const projected = nativeSource.replace(nativeOwner, '"workspace_agent_binding", "agentruns"');
	assert.deepEqual(planned.names.blocked, []);
	assert.ok(planned.names.edits.has(tableOwners));
	assert.match(
		[...(planned.names.edits.get(tableOwners)?.values() ?? [])].join("\n"),
		/workspace_agent_binding.*agentruns/u,
	);
	const result = new Map([
		[
			`${main}agentruns/package-info.java`,
			(nativeFiles.get(agentDescriptor) ?? "").replace(".agent;", ".agentruns;"),
		],
		[tableOwners, projected],
	]);
	const proof = prove(nativeFiles, result, planned);
	assert.ok(proof.ok, proof.remainder.join("\n"));
	assert.deepEqual(plan(result).names.edits, new Map());
	for (const mutant of [
		nativeSource,
		projected.replace("agentruns", "mentor"),
		projected.replace('"other", "core"', '"other", "core", "extra", "agentruns"'),
		projected.replace('unrelated = "agent"', 'unrelated = "agentruns"'),
	]) {
		planned.names.edits.set(tableOwners, new Map([[nativeSource, mutant]]));
		assert.equal(prove(nativeFiles, new Map(result).set(tableOwners, mutant), planned).ok, false);
	}
});

void test("a native table needs a declared module and one literal owner", () => {
	assert.throws(
		() => projectStores(nativeFiles, plan(nativeFiles).paths, () => `package ${root}.agentruns;`),
		/Unresolved native table owner/u,
	);
	for (const mutant of [
		`${nativeOwner}, "workspace_agent_binding", "core"`,
		'"workspace_agent_binding", OWNER',
	]) {
		assert.throws(
			() => plan(new Map(nativeFiles).set(tableOwners, nativeSource.replace(nativeOwner, mutant))),
			/native table/u,
		);
	}
});

void test("a former root keeps its native table only while the moved descriptor declares the module", () => {
	const descriptor = `${main}productfeedback/package-info.java`;
	const destination = `${main}operations/productfeedback/package-info.java`;
	const pair = '"product_feedback", "productfeedback"';
	const source = nativeSource.replace(nativeOwner, pair);
	const files = new Map([
		[descriptor, "@ApplicationModule package productfeedback;"],
		[tableOwners, source],
	]);
	const paths = new Map([[descriptor, destination]]);
	const project = (body: string) =>
		projectStores(files, paths, (file) =>
			file === destination ? body : "@ApplicationModule package operations;",
		).get(tableOwners);
	const owned = (owner: string) => source.replace(pair, `"product_feedback", "${owner}"`);
	assert.equal(
		project("@ApplicationModule package operations.productfeedback;"),
		owned("operations.productfeedback"),
	);
	const closed = project("/** @ApplicationModule */ package operations.productfeedback;");
	assert.equal(closed, owned("operations"));
	// The plan cannot read the moved descriptor. After the move only the owners and the platform are modules.
	assert.equal(projectStores(files, paths).get(tableOwners), closed);
});

void test("each native table follows the descriptor of its own module", () => {
	const source = nativeSource.replace('"other", "core"', '"other", "account"');
	const files = new Map(nativeFiles)
		.set(tableOwners, source)
		.set(`${main}account/package-info.java`, `@ApplicationModule\npackage ${root}.account;\n`);
	assert.equal(
		plan(files).names.edits.get(tableOwners)?.get(source),
		source
			.replace('"other", "account"', '"other", "accounts"')
			.replace(nativeOwner, '"workspace_agent_binding", "agentruns"'),
	);
});
