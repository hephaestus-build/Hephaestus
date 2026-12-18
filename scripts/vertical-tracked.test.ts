import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import path from "node:path";
import { test } from "node:test";

import { environmentWithoutGitRepository } from "./lib/git-environment.ts";
import { snapshot, writeChanges } from "./vertical-trees.ts";

import { main, testRoot, plan, root, typeName } from "./verticals/plan.ts";
import { prove } from "./verticals/proof.ts";

const gradle = "server/application/build.gradle.kts";
const owners = ".github/CODEOWNERS";
const oauth = `${main}core/auth/oauth/AdminBootstrapPolicy.java`;
const moved = oauth.replace("core/auth", "accounts/core/auth");
const current = typeName(oauth);
const next = typeName(moved);
const auth = `${main}core/auth/`;
const source = `package ${root}.core.auth.oauth;\nclass AdminBootstrapPolicy {}\n`;

void test("auth ownership follows both halves without changing the owner list", () => {
	const line = `${auth}  @owner @team`;
	const files = new Map([
		[oauth, source],
		[`${auth}mcp/McpCallGrant.java`, `package ${root}.core.auth.mcp;\nclass McpCallGrant {}\n`],
		[owners, `${line}\n`],
	]);
	const move = plan("pilot", files);
	const expected = `${line}\n${line.replace("core/auth", "accounts/core/auth")}\n`;
	assert.deepEqual(move.names.blocked, []);
	assert.ok(move.external.includes(owners));
	const after = new Map([...files, ...move.create]);
	after.delete(oauth);
	after.set(moved, source.replace("core.auth", "accounts.core.auth"));
	after.set(owners, expected);
	assert.ok(prove(files, after, move).ok);
	for (const body of [`${line}\n`, expected.replace("@team", "@other"), `${expected}* @other\n`]) {
		after.set(owners, body);
		assert.equal(prove(files, after, move).ok, false);
	}
});

void test("mutation targets, PMD, service metadata, CI filters and source paths follow their declarations", () => {
	const testFile = oauth.replace(main, testRoot).replace(".java", "Test.java");
	const glob = `${auth.replace("src/main", "src/**")}oauth/**`;
	const files = new Map([
		[oauth, source],
		[testFile, "class AdminBootstrapPolicyTest {}"],
		[
			gradle,
			`pitest { targetClasses.set(setOf("${current}"))\ntargetTests.set(setOf("${current}Test")) }`,
		],
		["server/pmd-ruleset.xml", `pmd-java:typeIs('${current}.Nested')`],
		[".github/workflows/security-mutation.yml", `  - "${glob}"`],
		[".github/workflows/release.yml", `LAYOUT: ${oauth}`],
		["docs/admin/map.mdx", `Source at \`${oauth}\`.`],
		[
			`${testRoot}architecture/Consumer.java`,
			`Path.of("${oauth.slice("server/application/".length)}")`,
		],
		["server/application/src/test/resources/META-INF/services/example.Api", current],
		[
			"server/application/src/test/resources/META-INF/spring/example.AutoConfiguration.imports",
			current,
		],
	]);
	const move = plan("pilot", files);
	assert.deepEqual(move.names.blocked, []);
	for (const file of files.keys()) {
		if (file === oauth || file === testFile) {
			continue;
		}
		assert.ok(move.names.edits.has(file), file);
	}
	assert.equal(move.names.edits.get(gradle)?.get(current), next);
	assert.equal(move.names.edits.get(gradle)?.get(`${current}Test`), `${next}Test`);
	for (const name of [oauth, current]) {
		files.set("custom/no-extension", name);
		assert.match(plan("pilot", files).names.blocked.join("\n"), /custom\/no-extension/u);
	}
});

void test("ServiceLoader needs the moved interface name in the descriptor path", () => {
	const descriptor = `server/application/src/main/resources/META-INF/services/${root}.account.Api`;
	const files = new Map([
		[`${main}account/Api.java`, `package ${root}.account;\npublic interface Api {}`],
		[`${main}account/Impl.java`, `package ${root}.account;\npublic class Impl implements Api {}`],
		[descriptor, `${root}.account.Impl\n`],
	]);
	const move = plan("pilot", files);
	assert.equal(
		move.names.edits.get(descriptor)?.get(`${root}.account.Impl`),
		`${root}.accounts.Impl`,
	);
	assert.deepEqual(move.names.blocked, [`service descriptor ${root}.account.Api in ${descriptor}`]);
});

void test("coverage floors follow every production package, fail on empty coverage and ignore subpackages", () => {
	const from = `${root}.agent.context`;
	const files = new Map([
		[`${main}agent/context/JobEvidenceFiles.java`, "class JobEvidenceFiles {}"],
		[
			`${main}agent/context/providers/ReviewHistoryContentSource.java`,
			"class ReviewHistoryContentSource {}",
		],
		[
			gradle,
			`tasks.jacocoTestCoverageVerification {\n includes = listOf("${from}", "${from}.providers")\n}`,
		],
	]);
	const move = plan("all", files);
	assert.deepEqual(move.names.blocked, []);
	const edits = [...(move.names.edits.get(gradle)?.values() ?? [])].join("\n");
	assert.match(edits, /agentruns\.context/u);
	assert.match(edits, /reviews\.agent\.context\.providers/u);
	files.delete(`${main}agent/context/JobEvidenceFiles.java`);
	assert.match(plan("all", files).names.blocked.join("\n"), /coverage/u);
	files.set(gradle, `pitest { targetClasses.set(setOf("${current}")) }`);
	assert.match(plan("all", files).names.blocked.join("\n"), /mutation/u);
});

void test("the input commit supplies extensionless tracked text, including files outside the application", (t) => {
	mkdirSync(".context", { recursive: true });
	const cwd = mkdtempSync(path.resolve(".context", "tracked-"));
	t.after(() => rmSync(cwd, { force: true, recursive: true }));
	const git = (...args: string[]) =>
		execFileSync("git", args, {
			cwd,
			env: environmentWithoutGitRepository(),
			encoding: "utf8",
		}).trim();
	git("init", "--quiet");
	const files = new Map([
		[oauth, source],
		[owners, `${auth} @team`],
		["other/check", current],
		["other/binary", `\0${current}`],
	]);
	writeChanges(cwd, new Map(), files, [...files.keys()]);
	git("add", ".");
	const tree = git("write-tree");
	writeFileSync(path.join(cwd, "other/check"), "");
	const input = snapshot(tree, cwd);
	assert.equal(input.has("other/binary"), false);
	const move = plan("pilot", input);
	assert.ok(move.external.includes(owners));
	assert.match(move.names.blocked.join("\n"), /other\/check/u);
});

void test("a source scan cannot silently follow only one destination of a split", () => {
	const scan = `${testRoot}architecture/AgentSlackReadPathBoundaryTest.java`;
	const files = new Map([
		[`${main}agent/context/JobEvidenceFiles.java`, "class JobEvidenceFiles {}"],
		[`${main}agent/composer/Example.java`, "class Example {}"],
		[scan, `Path.of("${main.slice("server/application/".length)}agent")`],
	]);
	assert.match(plan("all", files).names.blocked.join("\n"), /unresolved source path/u);
});

void test("CI workflow filters, the criteria selector and relative JaCoCo floors retain their scope", () => {
	const filter = ".github/workflows/cicd.yml";
	const pathPattern = `${main}agent/composer/**`;
	const criteria = `${root}.agent.practice.live.$criteriaMethod`;
	const files = new Map([
		[`${main}agent/handler/Example.java`, "class Example {}"],
		[`${main}agent/composer/Example.java`, "class Example {}"],
		[`${testRoot}agent/practice/live/ExampleTest.java`, "class ExampleTest {}"],
		[filter, `  - '${pathPattern}'`],
		[
			gradle,
			`includeTestsMatching("${criteria}")\ntasks.jacocoTestCoverageVerification {\n mapOf("agent.handler" to "0.73")\n}`,
		],
	]);
	const move = plan("all", files);
	assert.deepEqual(move.names.blocked, []);
	assert.equal(
		move.names.edits.get(filter)?.get(pathPattern),
		pathPattern.replace("/agent/", "/mentor/agent/"),
	);
	assert.equal(
		move.names.edits.get(gradle)?.get(criteria),
		criteria.replace(".agent.", ".agentruns."),
	);
	assert.equal(
		move.names.edits.get(gradle)?.get('"agent.handler" to "0.73"'),
		'"reviews.agent.handler" to "0.73"',
	);
});
