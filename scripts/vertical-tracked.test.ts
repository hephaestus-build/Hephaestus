import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { globSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import path from "node:path";
import { test } from "node:test";

import { pathFilters } from "./check-affected.ts";
import { environmentWithoutGitRepository } from "./lib/git-environment.ts";
import { snapshot, writeChanges } from "./vertical-trees.ts";
import { repositoryPath } from "./verticals/paths.ts";

import { main, packageName, testRoot, plan, root, typeName } from "./verticals/plan.ts";
import { prove } from "./verticals/proof.ts";

const gradle = "server/application/build.gradle.kts";
const owners = ".github/CODEOWNERS";
const oauth = `${main}core/auth/oauth/AdminBootstrapPolicy.java`;
const moved = oauth.replace("core/auth", "accounts/auth");
const current = typeName(oauth);
const next = typeName(moved);
const auth = `${main}core/auth/`;
const source = `package ${root}.core.auth.oauth;\nclass AdminBootstrapPolicy {}\n`;

void test("a split package keeps its owners on both halves without changing the owner list", () => {
	const generations = `${main}core/authority/spi/`;
	const line = `${generations}  @owner @team`;
	const files = new Map([[owners, `${line}\n`]]);
	for (const type of ["AccountGenerations", "AuthorityGenerations"]) {
		files.set(
			`${generations}${type}.java`,
			`package ${root}.core.authority.spi;\ninterface ${type} {}\n`,
		);
	}
	const move = plan(files);
	const expected = ["accounts", "workspaces"]
		.map((owner) => `${line.replace("core/authority", `${owner}/authority`)}\n`)
		.join("");
	assert.deepEqual(move.names.blocked, []);
	assert.ok(move.external.includes(owners));
	const after = new Map(move.create).set(owners, expected);
	for (const [from, to] of move.paths) {
		after.set(to, (files.get(from) ?? "").replace(packageName(from), packageName(to)));
	}
	const proof = prove(files, after, move);
	assert.ok(proof.ok, proof.remainder.join("\n"));
	for (const body of [
		`${line}\n`,
		`${expected.split("\n")[0] ?? ""}\n`,
		expected.replace("@team", "@other"),
		`${expected}* @other\n`,
	]) {
		after.set(owners, body);
		assert.equal(prove(files, after, move).ok, false, body);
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
	const move = plan(files);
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
		assert.match(plan(files).names.blocked.join("\n"), /custom\/no-extension/u);
	}
});

void test("ServiceLoader needs the moved interface name in the descriptor path", () => {
	const descriptor = `server/application/src/main/resources/META-INF/services/${root}.account.Api`;
	const files = new Map([
		[`${main}account/Api.java`, `package ${root}.account;\npublic interface Api {}`],
		[`${main}account/Impl.java`, `package ${root}.account;\npublic class Impl implements Api {}`],
		[descriptor, `${root}.account.Impl\n`],
	]);
	const move = plan(files);
	assert.equal(
		move.names.edits.get(descriptor)?.get(`${root}.account.Impl`),
		`${root}.accounts.Impl`,
	);
	assert.deepEqual(move.names.blocked, [`service descriptor ${root}.account.Api in ${descriptor}`]);
});

void test("coverage floors follow every production package, fail on empty coverage and ignore subpackages", () => {
	const from = `${root}.agent.context`;
	const files = new Map([
		[`${main}agent/context/HistoryCopy.java`, "class HistoryCopy {}"],
		[
			`${main}agent/context/providers/ReviewHistoryContentSource.java`,
			"class ReviewHistoryContentSource {}",
		],
		[
			gradle,
			`tasks.jacocoTestCoverageVerification {\n includes = listOf("${from}", "${from}.providers")\n}`,
		],
	]);
	const move = plan(files);
	assert.deepEqual(move.names.blocked, []);
	const edits = [...(move.names.edits.get(gradle)?.values() ?? [])].join("\n");
	assert.match(edits, /agentruns\.context/u);
	assert.match(edits, /reviews\.context\.providers/u);
	const build = files.get(gradle) ?? "";
	for (const floor of ['"agent.context" to 0.7', '"agent.*" to "0.7"', 'CONTEXT to "0.7"']) {
		files.set(gradle, build.replace("\n}", `\n mapOf(${floor})\n}`));
		assert.match(plan(files).names.blocked.join("\n"), /unresolved coverage floor/u, floor);
	}
	files.set(
		gradle,
		build.replace("\n}", '\n mapOf(\n  "agent.context" to "0.7", // up to here\n )\n}'),
	);
	assert.deepEqual(plan(files).names.blocked, []);
	files.set(gradle, build);
	files.delete(`${main}agent/context/HistoryCopy.java`);
	assert.match(plan(files).names.blocked.join("\n"), /coverage/u);
	files.set(gradle, `pitest { targetClasses.set(setOf("${current}")) }`);
	assert.match(plan(files).names.blocked.join("\n"), /mutation/u);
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
	const move = plan(input);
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
	assert.match(plan(files).names.blocked.join("\n"), /unresolved source path/u);
});

void test("Windows source paths use the same keys as the Git snapshot", () => {
	const file = repositoryPath(path.win32.join(main, "agent", "gateway", "AgentGatewayErrors.java"));
	const move = plan(new Map([[file, ""]]));
	assert.equal(
		move.paths.get(`${main}agent/gateway/AgentGatewayErrors.java`),
		`${main}agentruns/gateway/AgentGatewayErrors.java`,
	);
});

void test("both CI filters still qualify every sandbox and gateway source after the move", () => {
	const workflow = ".github/workflows/cicd.yml";
	let body = readFileSync(workflow, "utf8");
	const files = new Map([[workflow, body]]);
	const sources = globSync(`${main}{agent,agentruns}/{sandbox,gateway}/**/*.java`).map(
		repositoryPath,
	);
	for (const file of sources) {
		files.set(file, "");
	}
	const move = plan(files);
	assert.deepEqual(move.names.blocked, []);
	for (const [from, to] of move.names.edits.get(workflow) ?? []) {
		body = body.replaceAll(from, to);
	}
	const filters = pathFilters(body);
	for (const branch of ["sandbox", "gateway"]) {
		const paths = sources.filter((file) => file.includes(`/${branch}/`));
		assert.ok(paths.length > 0, branch);
		for (const file of paths) {
			const target = move.paths.get(file) ?? file;
			for (const name of ["kubernetes", "sandbox-qualification"]) {
				assert.ok(
					filters[name]?.some((glob) => path.posix.matchesGlob(target, glob)) === true,
					`${name}: ${target}`,
				);
			}
		}
	}
});

void test("a relative filter follows each branch of a split and the proof requires them all", () => {
	const workflow = ".github/workflows/qualify.yml";
	const glob = ["**", "agent", "job", "**"].join("/");
	const line = `  - '${glob}'`;
	const files = new Map([[workflow, line]]);
	for (const name of ["AgentProperties", "PreparationFailure", "FeedbackRepairWake"]) {
		files.set(`${main}agent/job/${name}.java`, `package ${root}.agent.job;\nclass ${name} {}\n`);
	}
	const move = plan(files);
	assert.deepEqual(move.names.blocked, []);
	const after = new Map(move.create);
	for (const [from, to] of move.paths) {
		after.set(to, (files.get(from) ?? "").replace(packageName(from), packageName(to)));
	}
	const projected = move.names.edits.get(workflow)?.get(line);
	assert.ok(projected !== undefined && projected !== "");
	const lines = projected.split("\n");
	assert.equal(lines.length, 3);
	for (const target of move.paths.values()) {
		assert.ok(
			lines.some((entry) => path.posix.matchesGlob(target, entry.slice(5, -1))),
			target,
		);
	}
	after.set(workflow, projected);
	assert.ok(prove(files, after, move).ok);
	for (const missing of lines) {
		after.set(workflow, lines.filter((entry) => entry !== missing).join("\n"));
		assert.equal(prove(files, after, move).ok, false);
	}
	files.set(workflow, `paths: ['${glob}']`);
	assert.match(plan(files).names.blocked.join("\n"), /unresolved source path/u);
});

void test("relative globs in unknown files or with incoming matches stop the move", () => {
	const sandbox = `${main}agent/sandbox/SandboxProperties.java`;
	const workflow = ".github/workflows/qualify.yml";
	const suffix = ["agent", "sandbox", "**"].join("/");
	for (const glob of [
		suffix,
		`**/${suffix}`,
		`src/**/java/**/${suffix}`,
		`server/**/${suffix}`,
		`src/main/java/**/${suffix}/*.java`,
	]) {
		const files = new Map([
			[sandbox, ""],
			["custom/filters", glob],
		]);
		assert.match(plan(files).names.blocked.join("\n"), /custom\/filters/u);
		files.delete("custom/filters");
		files.set(workflow, `  - "${glob}"`);
		assert.equal(
			plan(files).names.edits.get(workflow)?.get(glob),
			glob.replace("agent/", "agentruns/"),
		);
		files.set(`${main}agentruns/sandbox/Other.java`, "");
		assert.match(plan(files).names.blocked.join("\n"), /unresolved source path/u);
	}
});

void test("a scoped relative glob excludes test-only branches and refuses ambiguous alternatives", () => {
	const workflow = ".github/workflows/qualify.yml";
	const directory = "agent/job";
	const scope = "src/main/java/**/";
	const glob = `${scope}${directory}/**`;
	const files = new Map([
		[`${main}${directory}/AgentProperties.java`, ""],
		[`${testRoot}${directory}/PreparationFailureTest.java`, ""],
		[workflow, `  - '${glob}'`],
	]);
	const move = plan(files);
	assert.deepEqual(move.names.blocked, []);
	assert.equal(move.names.edits.get(workflow)?.get(glob), `${scope}agentruns/job/**`);
	files.set(workflow, `  - '${scope}{agent,other}/job/**'`);
	assert.match(plan(files).names.blocked.join("\n"), /unresolved source path/u);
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
	const move = plan(files);
	assert.deepEqual(move.names.blocked, []);
	assert.equal(
		move.names.edits.get(filter)?.get(pathPattern),
		pathPattern.replace("/agent/", "/mentor/"),
	);
	assert.equal(
		move.names.edits.get(gradle)?.get(criteria),
		criteria.replace(".agent.", ".agentruns."),
	);
	assert.equal(
		move.names.edits.get(gradle)?.get('"agent.handler" to "0.73"'),
		'"reviews.handler" to "0.73"',
	);
});

void test("a relative filter without a literal moved root cannot gain or lose sources", () => {
	const workflow = ".github/workflows/qualify.yml";
	const files = new Map([
		[`${main}agent/sandbox/Example.java`, ""],
		[`${main}agentruns/sandbox/Other.java`, ""],
		[`${main}productfeedback/Feedback.java`, ""],
	]);
	for (const suffix of [
		["agen?", "sandbox", "**"].join("/"),
		["agen?", "sandbox", "Example.java"].join("/"),
		["age*t", "sandbox", "**"].join("/"),
		["agen[t]", "sandbox", "**"].join("/"),
		["agentruns", "**"].join("/"),
		["operations", "**"].join("/"),
	]) {
		for (const prefix of ["", "**/", "src/main/java/**/", "server/**/", "src/**/java/**/"]) {
			const glob = prefix + suffix;
			files.set(workflow, `  - '!${glob}'`);
			assert.deepEqual(plan(files).names.blocked, [
				`unresolved source path ${glob} in ${workflow}`,
			]);
		}
		files.set(workflow, `  - 'src/test/java/**/${suffix}'`);
		assert.deepEqual(plan(files).names.blocked, []);
	}
	files.set("scripts/sql.test.ts", String.raw`/* nested */\n*/`);
	files.set(`${main}notification/Notice.java`, "");
	files.set(workflow, `  - '${["**", "agen*", "sandbox", "**"].join("/")}'`);
	assert.deepEqual(plan(files).names.blocked, []);
});

void test("the CI guide follows the composer package and keeps the adjacent resource filters", () => {
	const doc = "docs/contributor/ci-cd.mdx";
	const workflow = ".github/workflows/cicd.yml";
	const glob = ["agent", "composer", "**"].join("/");
	const conversation = ["agent", "conversation", "**"].join("/");
	const practices = ["practices", "**"].join("/");
	const text = `The composer package \`${glob}\`, \`${conversation}\` and \`${practices}\`.`;
	const files = new Map([
		[doc, text],
		[
			workflow,
			`  - 'server/application/src/main/resources/${conversation}'\n  - 'server/application/src/main/resources/${practices}'`,
		],
	]);
	for (const pkg of ["agent.composer", "agent.conversation", "practices.feedback"]) {
		files.set(
			`${main}${pkg.replaceAll(".", "/")}/Example.java`,
			`package ${root}.${pkg};\nclass Example {}\n`,
		);
	}
	const move = plan(files);
	assert.deepEqual(move.names.blocked, []);
	assert.deepEqual(move.names.edits.get(doc), new Map([[glob, "mentor/composer/**"]]));
	const after = new Map(move.create);
	for (const [file, body] of files) {
		const target = move.paths.get(file) ?? file;
		after.set(target, body.replace(packageName(file), packageName(target)));
	}
	assert.equal(prove(files, after, move).ok, false);
	after.set(doc, text.replace(glob, "mentor/composer/**"));
	assert.ok(prove(files, after, move).ok);
	files.set("docs/other.mdx", `See \`${["agent", "**"].join("/")}\`.`);
	files.set(`${main}agent/sandbox/Worker.java`, "");
	assert.match(plan(files).names.blocked.join("\n"), /unresolved source path .*docs\/other/u);
});
