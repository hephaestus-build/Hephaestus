import assert from "node:assert/strict";
import { execFileSync, spawnSync } from "node:child_process";
import {
	chmodSync,
	existsSync,
	mkdirSync,
	readFileSync,
	realpathSync,
	writeFileSync,
} from "node:fs";
import { cp, mkdir, mkdtemp, readFile, rm, symlink, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";
import { after, test, type TestContext } from "node:test";

import { type ChangelogSnapshot, LEGACY_OWNER_POLICIES } from "./check-changelog-immutability.ts";
import { NOT_CHECKED } from "./check-java-format.ts";
import {
	changelogProblems,
	failedChecks,
	fileChecks,
	parsePushArguments,
	pushScopeReason,
	pushScopes,
	textChecks,
	toolingScopes,
} from "./check-push.ts";
import { NEXT_CHANGELOG_DIRECTORY } from "./lib/changelog.ts";
import { environmentForGitFixture } from "./lib/git-environment.ts";
import { asRecord, asStringArray } from "./lib/json.ts";
import { pushChecks } from "./lib/push-gates.ts";
import { commandsOf, loadTasks } from "./lib/task-graph.ts";

const repository = path.resolve(import.meta.dirname, "..");
const names = (checks: readonly { name: string }[]) => checks.map(({ name }) => name);

/** Every command that a task runs, with those of the tasks it depends on. */
function allCommands(tasks: Record<string, unknown>, name: string): string[] {
	const task = asRecord(tasks[name], name);
	return [
		...commandsOf(task),
		...asStringArray(task.dependsOn ?? [], `${name}#dependsOn`).flatMap((dependency) =>
			allCommands(tasks, dependency),
		),
	];
}

/** The task that CI runs for the files of a scope. */
const ciTask: Readonly<Record<string, string>> = {
	agents: "ci:tooling",
	apps: "ci:tooling",
	changesets: "ci:tooling",
	docs: "ci:tooling",
	extension: "ci:extension:static",
	server: "ci:server",
	webapp: "ci:webapp:static",
};

/** The checks that another CI job runs, with the step that runs them. */
const ownJob: Readonly<Record<string, { workflow: string; step: RegExp; task?: string }>> = {
	"scripts/verify-changesets.ts --local": {
		workflow: "verify-changesets.yml",
		step: /run: vp run gate:changesets$/mu,
		task: "gate:changesets",
	},
	"scripts/check-openapi-lint.ts": {
		workflow: "ci-build.yml",
		step: /run: vp run gate:openapi-lint$/mu,
		task: "gate:openapi-lint",
	},
	"scripts/check-api-operation-classification.ts": {
		workflow: "ci-build.yml",
		step: /node scripts\/check-api-operation-classification\.ts/u,
	},
};

void test("CI runs every check of the hook", async () => {
	const tasks = await loadTasks();
	const runs = (task: string, check: string) =>
		allCommands(tasks, task)
			.flatMap((command) => command.split(" && "))
			.includes(`node ${check}`);
	for (const [scope, checks] of Object.entries(pushChecks)) {
		const task = ciTask[scope];
		assert.ok(task !== undefined, `${scope} names no CI task`);
		for (const check of checks) {
			const own = ownJob[check];
			if (own === undefined) {
				assert.ok(runs(task, check), `${task} does not run ${check}`);
				continue;
			}
			const workflow = readFileSync(
				path.join(repository, ".github/workflows", own.workflow),
				"utf8",
			);
			assert.match(workflow, own.step, check);
			assert.ok(own.task === undefined || runs(own.task, check), check);
		}
	}
});

void test("a push builds nothing, compiles nothing and runs no test", () => {
	const every = [
		...textChecks(undefined),
		...fileChecks(["server/application/src/main/java/de/tum/cit/aet/hephaestus/Application.java"]),
	];
	for (const { name, args } of every) {
		assert.doesNotMatch(args.join(" "), /gradle|--test\b|\btsc\b|\bbuild\b|generate/u, name);
	}
});

void test("format and lint read only the changed files, each with the configuration of its tree", () => {
	const checks = fileChecks([
		"docs/contributor/ci-cd.mdx",
		"extension/src/deleted.ts",
		"scripts/check-push.ts",
		"server/application/src/main/java/de/tum/cit/aet/hephaestus/Application.java",
		"server/openapi.yaml",
		"webapp/src/main.tsx",
	]);
	const selected = Object.fromEntries(checks.map(({ name, args }) => [name, args]));
	assert.deepEqual(Object.keys(selected), [
		"format (repair: vp run format)",
		"Java format (repair: vp run format)",
		"lint",
		"lint of webapp/",
		"Markdown lint",
	]);
	assert.deepEqual(selected["format (repair: vp run format)"]?.slice(-2), [
		"scripts/check-push.ts",
		"webapp/src/main.tsx",
	]);
	assert.deepEqual(selected["Java format (repair: vp run format)"], [
		"scripts/check-java-format.ts",
		"server/application/src/main/java/de/tum/cit/aet/hephaestus/Application.java",
	]);
	assert.equal(selected.lint?.at(-1), "scripts/check-push.ts");
	assert.deepEqual(selected["lint of webapp/"]?.slice(1), [
		"-C",
		"webapp",
		"lint",
		"--no-error-on-unmatched-pattern",
		"src/main.tsx",
	]);
	assert.equal(selected["Markdown lint"]?.at(-1), "contributor/ci-cd.mdx");
	// Without a merge base the changed files are unknown.
	assert.deepEqual(fileChecks(undefined), []);
});

void test("a check that a signal ends blocks the push", async () => {
	const killed = {
		name: "killed",
		args: ["--eval", 'process.kill(process.pid, "SIGKILL"); setInterval(() => {}, 1000)'],
		maySkip: true as const,
	};
	assert.deepEqual(await failedChecks([killed]), ["killed"]);
});

void test("one process gets at most 200 files, and each file goes to one process", async (t) => {
	const cwd = await mkdtemp(path.join(tmpdir(), "push-files-"));
	t.after(async () => {
		await rm(cwd, { recursive: true, force: true });
	});
	await mkdir(path.join(cwd, "scripts"));
	const files = Array.from({ length: 401 }, (_, index) => `scripts/file-${index}.ts`);
	await Promise.all(files.map(async (file) => writeFile(path.join(cwd, file), "")));
	const processes = fileChecks(files, cwd)
		.filter(({ name }) => name === "lint")
		.map(({ args }) => args.filter((argument) => argument.startsWith("scripts/file-")));
	assert.deepEqual(
		processes.map((selected) => selected.length),
		[200, 200, 1],
	);
	assert.deepEqual(processes.flat(), files);
});

void test("a hidden folder and a dot file at the root are format-checked", () => {
	const [format] = fileChecks([".oxlintrc.json", "webapp/.storybook/preview.tsx"]);
	assert.deepEqual(format?.args.slice(-2), [".oxlintrc.json", "webapp/.storybook/preview.tsx"]);
});

/** A check that ends with this exit status. */
const exits = (status: number, maySkip?: true) => ({
	name: `${status} ${maySkip ?? false}`,
	args: ["--eval", `process.exit(${status})`],
	...(maySkip === undefined ? {} : { maySkip }),
});

void test("only the Java format check may say that it did not check", async () => {
	assert.deepEqual(
		await failedChecks([exits(0), exits(1, true), exits(NOT_CHECKED), exits(NOT_CHECKED, true)]),
		["1 true", `${NOT_CHECKED} false`],
	);
	const skippable = [
		...textChecks(undefined),
		...fileChecks([
			"scripts/check-push.ts",
			"server/application/src/main/java/de/tum/cit/aet/hephaestus/Application.java",
			"webapp/src/main.tsx",
		]),
	].filter(({ maySkip }) => maySkip === true);
	assert.deepEqual(names(skippable), ["Java format (repair: vp run format)"]);
});

void test("a change selects the text checks of the trees that CI runs for it", () => {
	assert.deepEqual(pushScopes(["scripts/reorder-migrations.ts"]), ["agents"]);
	// CI's webapp and extension filters name the story prose gate, so both trees' checks run.
	const story = pushScopes(["scripts/check-story-prose.ts"]);
	assert.ok(story.includes("webapp") && story.includes("extension"), story.join(", "));
	assert.ok(pushScopes(["scripts/run-gradlew.ts"]).includes("server"));
	// Without readable filters, the hook cannot know, so it runs every scope.
	assert.equal(toolingScopes("scripts/reorder-migrations.ts", undefined), undefined);
	assert.deepEqual(
		toolingScopes("scripts/x.ts", { webapp: ["scripts/x.ts"], docs: ["!scripts/**"] }),
		["agents", "webapp"],
	);
	assert.deepEqual(
		pushScopes([
			"server/application/src/main/java/de/tum/cit/aet/hephaestus/learning/practice/Practice.java",
			"server/application/src/main/resources/db/changelog/next/20261115000000-practice.xml",
			"docs/contributor/erd/practices.mmd",
			"docs/contributor/erd/_modules.mdx",
		]),
		["docs", "server"],
	);
	for (const file of ["AGENTS.md", "webapp/CLAUDE.md", ".claude/skills/a/SKILL.md"]) {
		assert.ok(names(textChecks([file])).includes("scripts/check-agent-instructions.ts"), file);
	}
	assert.deepEqual(names(textChecks(["unknown-input.txt"])), names(textChecks(undefined)));
	assert.ok(!names(textChecks(["webapp/src/main.tsx"])).includes("scripts/check-java-nullness.ts"));
});

async function installCli(directory: string): Promise<void> {
	await mkdir(path.join(directory, "node_modules/vite-plus"), { recursive: true });
	for (const dependency of ["yaml", "fast-xml-parser", "fast-xml-validator"]) {
		await symlink(
			path.join(repository, "node_modules", dependency),
			path.join(directory, "node_modules", dependency),
			process.platform === "win32" ? "junction" : "dir",
		);
	}
	await writeFile(
		path.join(directory, "node_modules/vite-plus/package.json"),
		JSON.stringify({ type: "module", exports: { "./bin": "./cli.mjs" } }),
	);
	await writeFile(
		path.join(directory, "node_modules/vite-plus/cli.mjs"),
		`import { appendFileSync } from 'node:fs';
appendFileSync(process.env.CALLS, JSON.stringify({cwd:process.cwd(),args:process.argv.slice(2)})+'\\n');
`,
	);
}

/** The repositories that the tests copy, by name. Each one is built once and does not change after that. */
const templates = new Map<string, Promise<string>>();
after(async () => {
	for (const template of templates.values()) {
		await rm(await template, { recursive: true, force: true });
	}
});

async function copyOf(name: string, build: () => Promise<string>): Promise<string> {
	const template = templates.get(name) ?? build();
	templates.set(name, template);
	const directory = await mkdtemp(path.join(tmpdir(), "check-push-"));
	await cp(await template, directory, { recursive: true });
	return directory;
}

/** The scripts of the hook in one commit, with a recorder in the place of each check. */
async function hookRepository(): Promise<string> {
	const directory = await mkdtemp(path.join(tmpdir(), "check-push-template-"));
	await mkdir(path.join(directory, "scripts/lib"), { recursive: true });
	for (const file of [
		"check-push.ts",
		"check-affected.ts",
		"check-java-format.ts",
		"find-unnamed-paths.ts",
		"check-changelog-immutability.ts",
		"enable-hooks.ts",
		"reorder-migrations.ts",
		"lib/changelog.ts",
		"lib/changelog-xml.ts",
		"lib/env.ts",
		"lib/git-environment.ts",
		"lib/json.ts",
		"lib/model-attribution.ts",
		"lib/process.ts",
		"lib/push-gates.ts",
		"release-note-rules.ts",
		"verify-revert.ts",
	]) {
		await cp(path.join(repository, "scripts", file), path.join(directory, "scripts", file));
	}
	// The checks themselves have their own tests. Here each one records its call.
	for (const check of new Set(Object.values(pushChecks).flat())) {
		const [file = ""] = check.split(" ");
		await writeFile(
			path.join(directory, file),
			`import { appendFileSync } from 'node:fs';
appendFileSync(process.env.CALLS, JSON.stringify({cwd:process.cwd(),args:[${JSON.stringify(file)},...process.argv.slice(2)],offline:process.env.HEPHAESTUS_PUSH_CHECK})+'\\n');
if (${JSON.stringify(check)} === process.env.FAIL_CHECK) { console.log('what is wrong'); process.exit(42); }
`,
		);
	}
	await writeFile(path.join(directory, "package.json"), '{"type":"module"}');
	await writeFile(path.join(directory, ".gitignore"), "node_modules/\n");
	const { git } = commandsIn(directory);
	git("init", "--quiet");
	git("config", "user.name", "Test");
	git("config", "user.email", "test@example.invalid");
	git("add", ".");
	git("-c", "commit.gpgsign=false", "commit", "--quiet", "-m", "fixture");
	return directory;
}

/** What a test does in its copy: `git`, and the hook with a record of its checks. */
function commandsIn(directory: string) {
	const git = (...args: string[]) =>
		execFileSync("git", args, { cwd: directory, env: environmentForGitFixture(), stdio: "pipe" });
	const calls = path.join(directory, ".git/calls");
	const run = (
		cwd = directory,
		base = "HEAD",
		failCheck?: string,
		prBaseSha?: string,
		prBaseRef?: string,
	) =>
		spawnSync(process.execPath, [path.join(cwd, "scripts/check-push.ts"), "--base", base], {
			cwd,
			encoding: "utf8",
			env: environmentForGitFixture({
				CALLS: calls,
				FAIL_CHECK: failCheck,
				NODE_TEST_CONTEXT: undefined,
				PR_BASE_SHA: prBaseSha,
				PR_BASE_REF: prBaseRef,
				GIT_DIR: path.join(directory, ".git"),
				GIT_WORK_TREE: directory,
			}),
		});
	return { directory, git, run, calls };
}

async function fixture() {
	const directory = await copyOf("hook", hookRepository);
	await installCli(directory);
	return commandsIn(directory);
}

/** Commits a migration, and commits what is in the index. */
function migrationsIn({ directory, git }: ReturnType<typeof commandsIn>) {
	const next = path.join(directory, NEXT_CHANGELOG_DIRECTORY);
	const commit = (message: string) => {
		git("-c", "commit.gpgsign=false", "commit", "--quiet", "-m", message);
	};
	const addMigration = async (name: string, xml = "<databaseChangeLog/>\n") => {
		await mkdir(next, { recursive: true });
		await writeFile(path.join(next, name), xml);
		git("add", "--", path.join(next, name));
		commit(name);
	};
	return { next, commit, addMigration };
}

/** A branch `topic` with a release note, on a main or a stacked branch that has its own migration. */
async function migrationRepository(stacked: boolean): Promise<string> {
	const directory = await copyOf("hook", hookRepository);
	const f = commandsIn(directory);
	const { commit, addMigration } = migrationsIn(f);
	f.git("branch", "-M", "main");
	await addMigration("20261103000000-merged.xml");
	f.git("update-ref", "refs/remotes/origin/main", "HEAD");
	f.git("remote", "add", "origin", ".");
	if (stacked) {
		f.git("checkout", "--quiet", "-b", "stack-base", "HEAD^");
		await addMigration("20261101000000-parent.xml");
	}
	f.git("checkout", "--quiet", "-b", "topic");
	await mkdir(path.join(directory, ".changeset"));
	await writeFile(
		path.join(directory, ".changeset/migrations.md"),
		'---\n"hephaestus": patch\n---\n\nApply the new migrations.\n',
	);
	f.git("add", ".changeset");
	commit("release note");
	return directory;
}

async function migrationFixture(t: TestContext, stacked = false) {
	const directory = await copyOf(stacked ? "stacked migrations" : "migrations", async () =>
		migrationRepository(stacked),
	);
	t.after(async () => {
		await rm(directory, { recursive: true, force: true });
	});
	await installCli(directory);
	const f = commandsIn(directory);
	const base = f.git("rev-parse", "HEAD^").toString().trim();
	return { ...f, ...migrationsIn(f), base };
}

/** The checks that a fixture's push started, by their first argument that is not the CLI. */
async function callsOf(
	file: string,
): Promise<{ cwd: unknown; args: readonly string[]; offline: unknown }[]> {
	const text = await readFile(file, "utf8");
	return text
		.trim()
		.split("\n")
		.map((line) => {
			const call = asRecord(JSON.parse(line), "call");
			return {
				...call,
				cwd: call.cwd,
				offline: call.offline,
				args: asStringArray(call.args, "args"),
			};
		});
}

void test("a push from a worktree checks its own change with its own installed CLI", async () => {
	const f = await fixture();
	const worktree = await mkdtemp(path.join(tmpdir(), "check-push-worktree-"));
	try {
		f.git("worktree", "add", "--detach", worktree);
		await installCli(worktree);
		await writeFile(path.join(f.directory, "unknown-parent-input.txt"), "parent");
		await mkdir(path.join(worktree, ".changeset"));
		await writeFile(path.join(worktree, ".changeset/child.md"), "---\n---\n");
		const result = f.run(worktree);
		assert.equal(result.status, 0, result.stdout + result.stderr);
		const calls = await callsOf(f.calls);
		assert.deepEqual(
			calls.map(({ args }) => args.join(" ")).toSorted(),
			pushChecks.changesets.toSorted(),
		);
		for (const { cwd, offline } of calls) {
			assert.equal(cwd, realpathSync(worktree));
			assert.equal(offline, "true", "a push downloads no tool");
		}
	} finally {
		f.git("worktree", "remove", "--force", worktree);
		await rm(f.directory, { recursive: true, force: true });
		await rm(worktree, { recursive: true, force: true });
	}
});

void test("a failed check blocks the push and shows its output, after every other check ran", async () => {
	const f = await fixture();
	try {
		await mkdir(path.join(f.directory, ".changeset"));
		await writeFile(path.join(f.directory, ".changeset/note.md"), "---\n---\n");
		const result = f.run(f.directory, "HEAD", "scripts/check-prose.ts");
		assert.equal(result.status, 1, result.stdout + result.stderr);
		assert.match(result.stdout, /^FAILED {2}scripts\/check-prose\.ts .*\nwhat is wrong$/mu);
		assert.match(result.stderr, /^1 push check failed: scripts\/check-prose\.ts$/mu);
		assert.doesNotMatch(result.stdout, /Push checks passed/u);
		const calls = await callsOf(f.calls);
		assert.equal(calls.length, pushChecks.changesets.length);
	} finally {
		await rm(f.directory, { recursive: true, force: true });
	}
});

void test("a missing base runs every text check and leaves the changed files to CI", async () => {
	const f = await fixture();
	try {
		const result = f.run(f.directory, "missing-reference");
		assert.equal(result.status, 0, result.stdout + result.stderr);
		assert.match(result.stdout, /No usable merge base.*CI formats and lints the changed files/u);
		const calls = await callsOf(f.calls);
		assert.equal(calls.length, new Set(Object.values(pushChecks).flat()).size);
	} finally {
		await rm(f.directory, { recursive: true, force: true });
	}
});

void test("the hook rejects a committed migration collision even if its file is deleted locally", async (t) => {
	const f = await migrationFixture(t, true);
	const collision = "20261103000000-merged.xml";
	await f.addMigration(collision, "<databaseChangeLog><!-- topic --></databaseChangeLog>\n");
	await rm(path.join(f.next, collision));
	assert.equal(
		f.git("status", "--short").toString().trimEnd(),
		` D ${NEXT_CHANGELOG_DIRECTORY}/${collision}`,
	);

	const result = f.run(f.directory, "origin/main", undefined, f.base);
	assert.equal(result.status, 1, result.stdout + result.stderr);
	assert.match(result.stderr, /20261103000000-merged\.xml/u);
	assert.match(result.stderr, /vp run db:reorder/u);
	await assert.rejects(readFile(f.calls, "utf8"), { code: "ENOENT" });
});

void test("on a non-stacked branch, the hook rejects an early migration until its reorder is committed", async (t) => {
	const f = await migrationFixture(t);
	await f.addMigration("20261102000000-mine.xml");
	const assertRejected = () => {
		const result = f.run(f.directory, "origin/main");
		assert.equal(result.status, 1, result.stdout + result.stderr);
		assert.match(result.stderr, /20261102000000-mine\.xml/u);
		assert.match(result.stderr, /vp run db:reorder/u);
	};
	assertRejected();
	await assert.rejects(readFile(f.calls, "utf8"), { code: "ENOENT" });

	const reorder = spawnSync(process.execPath, ["scripts/reorder-migrations.ts"], {
		cwd: f.directory,
		encoding: "utf8",
		env: environmentForGitFixture(),
	});
	assert.equal(reorder.status, 0, reorder.stdout + reorder.stderr);
	assert.match(
		f.git("diff", "--cached", "--name-status", "-M").toString(),
		/^R100\t.*mine\.xml\t.*mine\.xml$/mu,
	);
	assertRejected();

	f.commit("reorder migration");
	const result = f.run(f.directory, "origin/main");
	assert.equal(result.status, 0, result.stdout + result.stderr);
	assert.match(result.stdout, /Push checks passed/u);
});

void test("the hook ignores a staged migration collision that is absent from HEAD", async (t) => {
	const f = await migrationFixture(t, true);
	const collision = path.join(f.next, "20261103000000-merged.xml");
	await writeFile(collision, "<databaseChangeLog><!-- topic --></databaseChangeLog>\n");
	f.git("add", "--", collision);

	const result = f.run(f.directory, "origin/main", undefined, f.base);
	assert.equal(result.status, 0, result.stdout + result.stderr);
	assert.match(result.stdout, /Push checks passed/u);
});

void test("the hook treats identical main content committed on a stacked branch as history", async (t) => {
	const f = await migrationFixture(t, true);
	f.git("merge", "--quiet", "--no-edit", "origin/main");
	await f.addMigration("20261104000000-mine.xml");

	const result = f.run(f.directory, "stack-base", undefined, f.base);
	assert.equal(result.status, 0, result.stdout + result.stderr);
	assert.match(result.stdout, /Push checks passed/u);
});

void test("the hook checks only the stacked branch's own migrations when given its base SHA", async (t) => {
	const f = await migrationFixture(t, true);
	await f.addMigration("20261102000000-mine.xml");
	const early = f.run(f.directory, "origin/main", undefined, f.base);
	assert.equal(early.status, 1, early.stdout + early.stderr);
	assert.match(early.stderr, /20261102000000-mine\.xml/u);
	assert.doesNotMatch(early.stderr, /20261101000000-parent\.xml/u);

	f.git(
		"mv",
		path.join(f.next, "20261102000000-mine.xml"),
		path.join(f.next, "20261104000000-mine.xml"),
	);
	f.commit("reorder migration");

	const withoutBase = f.run(f.directory, "origin/main");
	assert.equal(withoutBase.status, 1, withoutBase.stdout + withoutBase.stderr);
	assert.match(withoutBase.stderr, /20261101000000-parent\.xml/u);

	const withBase = f.run(f.directory, "origin/main", undefined, f.base);
	assert.equal(withBase.status, 0, withBase.stdout + withBase.stderr);
	assert.match(withBase.stdout, /Push checks passed/u);

	const blob = f.git("rev-parse", "HEAD:package.json").toString().trim();
	for (const invalid of ["stack-base", blob]) {
		const result = f.run(f.directory, "origin/main", undefined, invalid);
		assert.equal(result.status, 1, result.stdout + result.stderr);
		assert.match(result.stdout, /Ignoring PR_BASE_SHA/u);
		assert.match(result.stderr, /20261101000000-parent\.xml/u);
	}
});

void test("an integration branch that merged main keeps its earlier migrations, and a new one sorts after its own", async (t) => {
	const f = await migrationFixture(t, true);
	const push = (ref?: string) => f.run(f.directory, "origin/main", undefined, undefined, ref);
	const ref = "integration/one";
	f.git("update-ref", `refs/remotes/origin/${ref}`, "stack-base");
	f.git("-c", "commit.gpgsign=false", "merge", "--quiet", "--no-edit", "origin/main");
	const merged = push(ref);
	assert.equal(merged.status, 0, merged.stdout + merged.stderr);
	assert.match(merged.stdout, /compared with origin\/integration\/one\./u);
	for (const other of [undefined, "main", "feat/layer-below", "integration/unknown"]) {
		const result = push(other);
		assert.equal(result.status, 1, `${other ?? "no base"}: ${result.stdout}`);
		assert.match(result.stdout, /compared with origin\/main\./u);
		assert.match(result.stderr, /20261101000000-parent\.xml/u);
	}

	await f.addMigration("20261031000000-early.xml");
	const early = push(ref);
	assert.equal(early.status, 1, early.stdout + early.stderr);
	assert.match(early.stderr, /sort after 20261101000000-parent\.xml/u);
	f.git("reset", "--quiet", "--hard", "HEAD^");

	await f.addMigration(
		"20261103000000-merged.xml",
		"<databaseChangeLog><!-- edited --></databaseChangeLog>\n",
	);
	const edited = push(ref);
	assert.equal(edited.status, 1, edited.stdout + edited.stderr);
	assert.match(edited.stderr, /Released migration changed/u);
});

void test("a raw SQL change set without a rollback blocks the push before any check runs", async () => {
	const f = await fixture();
	try {
		const db = path.join(f.directory, "server/application/src/main/resources/db");
		await mkdir(path.join(db, "changelog/next"), { recursive: true });
		await writeFile(
			path.join(db, "master.xml"),
			'<databaseChangeLog><includeAll path="./changelog/next" relativeToChangelogFile="true" errorIfMissingOrEmpty="false" endsWithFilter=".xml" maxDepth="1"/></databaseChangeLog>\n',
		);
		f.git("add", ".");
		f.git("-c", "commit.gpgsign=false", "commit", "--quiet", "-m", "main");
		f.git("tag", "main");
		await writeFile(
			path.join(db, "changelog/next/20261122000000-index.xml"),
			'<databaseChangeLog><changeSet id="1794700000000-1" author="hephaestus"><sql>CREATE INDEX i ON t (c);</sql></changeSet></databaseChangeLog>\n',
		);
		f.git("add", ".");
		f.git("-c", "commit.gpgsign=false", "commit", "--quiet", "-m", "mine");
		const result = f.run(f.directory, "main");
		assert.equal(result.status, 1, result.stdout + result.stderr);
		assert.match(result.stderr, /20261122000000-index\.xml.*without a rollback/su);
		await assert.rejects(readFile(f.calls, "utf8"), { code: "ENOENT" });
	} finally {
		await rm(f.directory, { recursive: true, force: true });
	}
});

void test("a branch behind main is judged against the merge base, not blamed for main's newer migrations", async () => {
	const f = await fixture();
	try {
		const db = path.join(f.directory, "server/application/src/main/resources/db");
		await mkdir(path.join(db, "changelog/next"), { recursive: true });
		await writeFile(
			path.join(db, "master.xml"),
			'<databaseChangeLog><includeAll path="./changelog/next" relativeToChangelogFile="true" errorIfMissingOrEmpty="false" endsWithFilter=".xml" maxDepth="1"/></databaseChangeLog>\n',
		);
		f.git("add", ".");
		f.git("-c", "commit.gpgsign=false", "commit", "--quiet", "-m", "fork point");
		f.git("checkout", "--quiet", "-b", "mainline");
		await writeFile(
			path.join(db, "changelog/next/20261121000000-theirs.xml"),
			'<databaseChangeLog><changeSet id="1794600000000-1" author="hephaestus"><sql>UPDATE t SET c = 1;</sql></changeSet></databaseChangeLog>\n',
		);
		f.git("add", ".");
		f.git("-c", "commit.gpgsign=false", "commit", "--quiet", "-m", "main's migration");
		f.git("checkout", "--quiet", "-");
		// Leaving main's commit removed the directory, which held only its migration.
		await mkdir(path.join(db, "changelog/next"), { recursive: true });
		await writeFile(
			path.join(db, "changelog/next/20261122000000-mine.xml"),
			'<databaseChangeLog><changeSet id="1794700000000-1" author="hephaestus"><sql>CREATE INDEX i ON t (c);</sql><rollback>DROP INDEX i;</rollback></changeSet></databaseChangeLog>\n',
		);
		f.git("add", ".");
		f.git("-c", "commit.gpgsign=false", "commit", "--quiet", "-m", "mine");
		const result = f.run(f.directory, "mainline");
		// The guard let the push through to the next rule, which wants a changeset, and named nothing of main's.
		assert.doesNotMatch(result.stderr, /theirs|Released migration/u);
		assert.match(result.stderr, /carries no changeset/u);
	} finally {
		await rm(f.directory, { recursive: true, force: true });
	}
});

void test("a push of shipped code without a changeset stops before any check runs", async () => {
	const f = await fixture();
	try {
		const base = execFileSync("git", ["rev-parse", "HEAD"], {
			cwd: f.directory,
			encoding: "utf8",
		}).trim();
		await mkdir(path.join(f.directory, "server/application"), { recursive: true });
		await writeFile(
			path.join(f.directory, "server/application/integration-test-durations.json"),
			"{}\n",
		);
		f.git("add", ".");
		f.git("-c", "commit.gpgsign=false", "commit", "--quiet", "-m", "test durations");
		// Test data that no image holds needs no release note, so the gates run.
		assert.doesNotMatch(f.run(f.directory, base).stderr, /carries no changeset/u);
		await rm(f.calls, { force: true });

		await mkdir(path.join(f.directory, "webapp/src"), { recursive: true });
		await writeFile(path.join(f.directory, "webapp/src/feature.ts"), "export const feature = 1;\n");
		f.git("add", ".");
		f.git("-c", "commit.gpgsign=false", "commit", "--quiet", "-m", "shipped change");
		const missing = f.run(f.directory, base);
		assert.equal(missing.status, 1, missing.stdout + missing.stderr);
		assert.match(
			missing.stderr,
			/changes shipped code but carries no changeset: webapp\/src\/feature\.ts/u,
		);
		assert.ok(!existsSync(f.calls), "no gate ran");

		await mkdir(path.join(f.directory, ".changeset"));
		await writeFile(
			path.join(f.directory, ".changeset/feature.md"),
			'---\n"hephaestus": patch\n---\n\nA feature.\n',
		);
		f.git("add", ".");
		f.git("-c", "commit.gpgsign=false", "commit", "--quiet", "-m", "release note");
		assert.doesNotMatch(f.run(f.directory, base).stderr, /carries no changeset/u);
	} finally {
		await rm(f.directory, { recursive: true, force: true });
	}
});

void test("a migration fragment selects the changeset checks, and the first line names what escalated", () => {
	// Docs, tooling and a fragment: no file selects every scope.
	const docsDrift = [
		".migration/durable-compose-claim.md",
		"docs/admin/alert-rules.mdx",
		"scripts/check-alert-rules.ts",
		"scripts/check-docs-pages.test.ts",
	];
	assert.deepEqual(pushScopes([".migration/durable-compose-claim.md"]), ["changesets", "docs"]);
	assert.equal(pushScopeReason(docsDrift), "scopes agents, changesets, docs");
	assert.match(
		pushScopeReason([...docsDrift, "README.md"]),
		/^all scopes \(.*\), because README\.md selects them$/u,
	);
	assert.match(pushScopeReason(undefined), /because no merge base was found$/u);
});

void test("a move across every scope need not have a single file that selects all of them", () => {
	const files = [
		"android/build.gradle.kts",
		"extension/src/index.ts",
		"server/application/src/main/java/de/tum/cit/aet/hephaestus/Application.java",
		"webapp/src/lib/clipboard.ts",
		".migration/durable-compose-claim.md",
		"scripts/check-push.ts",
	];
	assert.equal(
		pushScopeReason(files),
		"scopes agents, apps, changesets, docs, extension, server, webapp",
	);
	assert.match(pushScopeReason([...files, "README.md"]), /because README\.md selects them$/u);
});

void test("--plan stands beside --base in any order, and anything else is a usage error", () => {
	assert.deepEqual(parsePushArguments([]), { base: "origin/main", plan: false });
	assert.deepEqual(parsePushArguments(["--plan", "--base", "HEAD~2"]), {
		base: "HEAD~2",
		plan: true,
	});
	assert.deepEqual(parsePushArguments(["--base", "HEAD~2", "--plan"]), {
		base: "HEAD~2",
		plan: true,
	});
	assert.throws(() => parsePushArguments(["--keep-going"]), /Usage/u);
});

void test("--since stands beside the other arguments and needs a commit", () => {
	assert.deepEqual(parsePushArguments(["--since", "abc123", "--plan"]), {
		base: "origin/main",
		plan: true,
		since: "abc123",
	});
	assert.deepEqual(parsePushArguments(["--base", "HEAD~2", "--since", "abc123"]), {
		base: "HEAD~2",
		plan: false,
		since: "abc123",
	});
	assert.throws(() => parsePushArguments(["--since"]), /Usage/u);
	assert.throws(() => parsePushArguments(["--since", "--plan"]), /Usage/u);
});

const changelog = (content: string) => `<databaseChangeLog>${content}</databaseChangeLog>`;

void test("a push that touches a changelog runs the changelog guard of CI, and any other push reads nothing", () => {
	const directory = "server/application/src/main/resources/db/changelog/";
	const master = "server/application/src/main/resources/db/master.xml";
	const masterXml = changelog(
		'<includeAll path="./changelog/next" relativeToChangelogFile="true" errorIfMissingOrEmpty="false" endsWithFilter=".xml" maxDepth="1"/>',
	);
	const added = `${directory}next/20261122000000-index.xml`;
	const snapshots: Record<string, ChangelogSnapshot> = {
		base: { blobs: new Map([[master, "master"]]), master: masterXml, read: () => changelog("") },
		HEAD: {
			blobs: new Map([
				[master, "master"],
				[added, "added"],
			]),
			master: masterXml,
			// Raw SQL, and no rollback: Liquibase derives none.
			read: () =>
				changelog(
					'<changeSet id="1794700000000-1" author="hephaestus"><sql>CREATE INDEX i ON t (c);</sql></changeSet>',
				),
		},
	};
	const reads: string[] = [];
	const read = (revision: string) => {
		reads.push(revision);
		const found = snapshots[revision];
		assert.ok(found !== undefined, revision);
		return found;
	};
	assert.match(changelogProblems([added], "base", read).join("\n"), /without a rollback/u);
	assert.deepEqual(reads, ["base", "HEAD"]);
	assert.notDeepEqual(changelogProblems([master], "base", read), []);
	assert.notDeepEqual(changelogProblems([LEGACY_OWNER_POLICIES], "base", read), []);
	reads.length = 0;
	assert.deepEqual(
		changelogProblems(
			["server/application/src/main/java/de/tum/cit/aet/hephaestus/Application.java", "docs/a.mdx"],
			"base",
			read,
		),
		[],
	);
	assert.deepEqual(reads, []);
});

/** Runs the push checks in a fixture, with a `gh` on PATH that records any call. */
function runHook(directory: string, args: readonly string[]) {
	const gh = path.join(directory, ".git/gh-calls");
	const bin = path.join(directory, ".git/bin");
	mkdirSync(bin, { recursive: true });
	writeFileSync(path.join(bin, "gh"), `#!/bin/sh\necho "$@" >> '${gh}'\n`);
	chmodSync(path.join(bin, "gh"), 0o755);
	const result = spawnSync(
		process.execPath,
		[path.join(directory, "scripts/check-push.ts"), ...args],
		{
			cwd: directory,
			encoding: "utf8",
			env: environmentForGitFixture({
				CALLS: path.join(directory, ".git/calls"),
				NODE_TEST_CONTEXT: undefined,
				GIT_DIR: path.join(directory, ".git"),
				GIT_WORK_TREE: directory,
				PATH: `${bin}${path.delimiter}${process.env.PATH ?? ""}`,
			}),
		},
	);
	return { result, ghCalled: existsSync(gh) };
}

const runPlan = (directory: string, base: string) => runHook(directory, ["--plan", "--base", base]);

const planLine = (output: string, label: string) =>
	new RegExp(`^${label}: (?<value>.*)$`, "mu").exec(output)?.groups?.value ?? "";

/** A fixture whose base is tagged `base`, with a second commit that changes a web component and its test. */
async function webFixture() {
	const f = await fixture();
	f.git("tag", "base");
	const component = path.join(f.directory, "webapp/src/components/widget");
	await mkdir(component, { recursive: true });
	await writeFile(path.join(component, "Widget.tsx"), "export const Widget = () => null;\n");
	await writeFile(path.join(component, "Widget.test.tsx"), "export {};\n");
	f.git("add", ".");
	f.git("-c", "commit.gpgsign=false", "commit", "--quiet", "-m", "widget");
	return f;
}

void test("a push to a branch that the remote has checks what it adds, and still refuses a bad file there", async () => {
	const f = await webFixture();
	try {
		const remoteHead = f.git("rev-parse", "HEAD").toString().trim();
		await mkdir(path.join(f.directory, ".changeset"));
		await writeFile(path.join(f.directory, ".changeset/note.md"), "---\n---\n");
		f.git("add", ".");
		f.git("-c", "commit.gpgsign=false", "commit", "--quiet", "-m", "note");
		const push = (failCheck?: string) =>
			spawnSync(
				process.execPath,
				[path.join(f.directory, "scripts/check-push.ts"), "--base", "base", "--since", remoteHead],
				{
					cwd: f.directory,
					encoding: "utf8",
					env: environmentForGitFixture({
						CALLS: f.calls,
						FAIL_CHECK: failCheck,
						NODE_TEST_CONTEXT: undefined,
						GIT_DIR: path.join(f.directory, ".git"),
						GIT_WORK_TREE: f.directory,
					}),
				},
			);

		// Against the base alone, the widget that the remote branch already has is checked again.
		const whole = runPlan(f.directory, "base").result.stdout;
		assert.equal(planLine(whole, "Changed paths"), "3");
		assert.match(planLine(whole, "Checks"), /lint of webapp\//u);

		const passed = push();
		assert.equal(passed.status, 0, passed.stdout + passed.stderr);
		assert.match(
			passed.stdout,
			/^Push checks for 1 changed path since .+, which the remote branch already has/mu,
		);
		const calls = await callsOf(f.calls);
		assert.deepEqual(
			calls.map(({ args }) => args.join(" ")).toSorted(),
			pushChecks.changesets.toSorted(),
		);

		const refused = push("scripts/check-prose.ts");
		assert.equal(refused.status, 1, refused.stdout + refused.stderr);
		assert.match(refused.stderr, /^1 push check failed: scripts\/check-prose\.ts$/mu);
	} finally {
		await rm(f.directory, { recursive: true, force: true });
	}
});

void test("a remote head that the checkout does not have selects as a first push does", async () => {
	const f = await webFixture();
	try {
		const unknown = runHook(f.directory, [
			"--plan",
			"--base",
			"base",
			"--since",
			"1234567890123456789012345678901234567890",
		]).result;
		assert.equal(unknown.status, 0, unknown.stdout + unknown.stderr);
		assert.equal(planLine(unknown.stdout, "Changed paths"), "2");
		assert.equal(planLine(unknown.stdout, "Remote branch"), "");
	} finally {
		await rm(f.directory, { recursive: true, force: true });
	}
});

void test("a push runs exactly the checks that its plan lists", async () => {
	const f = await webFixture();
	try {
		// A change to shipped code needs a release note, or the push stops before its checks.
		await mkdir(path.join(f.directory, ".changeset"), { recursive: true });
		await writeFile(
			path.join(f.directory, ".changeset/widget.md"),
			"---\n---\n\nNo user-facing effect: a fixture.\n",
		);
		f.git("add", ".");
		f.git("-c", "commit.gpgsign=false", "commit", "--quiet", "-m", "release note");
		const { result: plan, ghCalled } = runPlan(f.directory, "base");
		assert.equal(plan.status, 0, plan.stderr);
		const head = f.git("rev-parse", "HEAD").toString().trim();
		const shared = f.git("rev-parse", "base").toString().trim();
		assert.equal(planLine(plan.stdout, "Base"), `base, merge base ${shared.slice(0, 10)}`);
		assert.equal(planLine(plan.stdout, "Head"), `${head.slice(0, 10)}, clean`);
		assert.equal(planLine(plan.stdout, "Scopes"), "changesets, webapp");
		assert.equal(existsSync(f.calls), false, "the plan ran a check");
		assert.equal(ghCalled, false, "the plan called GitHub");

		const run = f.run(f.directory, "base");
		assert.equal(run.status, 0, run.stdout + run.stderr);
		const reported = [...run.stdout.matchAll(/^passed {2}(?<name>.+) {2}\d+ s$/gmu)].map(
			(match) => match.groups?.name ?? "",
		);
		assert.deepEqual(reported.toSorted(), planLine(plan.stdout, "Checks").split(", ").toSorted());
		assert.ok(reported.includes("lint of webapp/"));
		const calls = await callsOf(f.calls);
		assert.equal(calls.length, reported.length);
	} finally {
		await rm(f.directory, { recursive: true, force: true });
	}
});

void test("a push stops for a commit message that Validate PR refuses", async () => {
	const f = await fixture();
	const commit = (message: string) => {
		f.git("-c", "commit.gpgsign=false", "commit", "--quiet", "--allow-empty", "-m", message);
	};
	try {
		commit("before the base\n\nGenerated with a tool");
		f.git("tag", "base");
		commit("named\n\nCo-Authored-By: Claude Code <noreply@anthropic.com>");
		const allowed = f.run(f.directory, "base");
		assert.equal(allowed.status, 0, allowed.stdout + allowed.stderr);

		commit("marked\n\nGenerated with a tool");
		const marked = f.git("rev-parse", "--short", "HEAD").toString().trim();
		commit("last");
		const refused = f.run(f.directory, "base");
		assert.equal(refused.status, 1, refused.stdout + refused.stderr);
		assert.deepEqual(refused.stderr.match(/^The message of commit .+$/gmu), [
			`The message of commit ${marked} has a "Generated with" marker. Reword it.`,
		]);

		// The rule for this trailer reads the start of a line, also of the first one.
		f.git("tag", "--force", "base");
		commit("Claude-Session: abc");
		const session = f.run(f.directory, "base");
		assert.equal(session.status, 1, session.stdout + session.stderr);
		assert.match(session.stderr, /has a Claude-Session trailer\. Reword it\./u);
	} finally {
		await rm(f.directory, { recursive: true, force: true });
	}
});

void test("a push plan shows uncommitted changes and the checks they add", async () => {
	const f = await webFixture();
	try {
		await mkdir(path.join(f.directory, "docs/contributor"), { recursive: true });
		await writeFile(path.join(f.directory, "docs/contributor/page.mdx"), "# Page\n");
		const { result } = runPlan(f.directory, "base");
		assert.equal(result.status, 0, result.stderr);
		assert.match(planLine(result.stdout, "Head"), /, with uncommitted or untracked changes$/u);
		assert.match(planLine(result.stdout, "Scopes"), /\bdocs\b/u);
	} finally {
		await rm(f.directory, { recursive: true, force: true });
	}
});

void test("a push plan reports a migration's order as checked at push, and never reads the queue", async (t) => {
	if (process.platform === "win32") {
		t.skip("Windows cannot run the POSIX shell stub as gh, so the control call is never recorded");
		return;
	}
	const f = await fixture();
	try {
		f.git("tag", "base");
		// A GitHub origin makes the hook read the merge queue through `gh`.
		f.git("remote", "add", "origin", "https://github.com/example/repository.git");
		const next = path.join(f.directory, "server/application/src/main/resources/db/changelog/next");
		await mkdir(next, { recursive: true });
		await writeFile(path.join(next, "20261202120000_a.xml"), "<databaseChangeLog/>\n");
		// The control: the push itself reads the queue, so the stub sees a call.
		assert.equal(
			runHook(f.directory, ["--base", "base"]).ghCalled,
			true,
			"the push did not read the queue",
		);
		await rm(path.join(f.directory, ".git/gh-calls"), { force: true });
		await rm(f.calls, { force: true });
		const { result, ghCalled } = runPlan(f.directory, "base");
		assert.equal(result.status, 0, result.stderr);
		assert.equal(planLine(result.stdout, "Migration order"), "checked at push");
		assert.equal(ghCalled, false, "the plan read the merge queue");
		assert.equal(existsSync(f.calls), false, "the plan ran a task");
	} finally {
		await rm(f.directory, { recursive: true, force: true });
	}
});

void test("a push plan without a merge base selects every scope, and a no-op selects nothing", async () => {
	const f = await fixture();
	try {
		const missing = runPlan(f.directory, "missing-reference").result;
		assert.equal(missing.status, 0, missing.stderr);
		assert.equal(
			planLine(missing.stdout, "Base"),
			"missing-reference, merge base none (every scope is selected)",
		);
		assert.equal(planLine(missing.stdout, "Checks"), names(textChecks(undefined)).join(", "));
		const noop = runPlan(f.directory, "HEAD").result;
		assert.equal(noop.status, 0, noop.stderr);
		assert.equal(planLine(noop.stdout, "Checks"), "none");
	} finally {
		await rm(f.directory, { recursive: true, force: true });
	}
});
