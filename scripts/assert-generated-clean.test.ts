import assert from "node:assert/strict";
import { execFileSync, spawnSync } from "node:child_process";
import {
	accessSync,
	chmodSync,
	constants,
	existsSync,
	mkdirSync,
	mkdtempSync,
	readFileSync,
	renameSync,
	rmSync,
	symlinkSync,
	writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { test } from "node:test";

import { isMap, isSeq, parseDocument } from "yaml";

import { environmentForGitFixture } from "./lib/git-environment.ts";

const checker = path.join(import.meta.dirname, "assert-generated-clean.ts");
const apiPaths = [
	"server/openapi.yaml",
	"server/agent-gateway.yaml",
	"webapp/src/api",
	"extension/src/api",
	"figma-plugin/src/api",
];
const erdPath = "docs/contributor/erd";
const erdFile = `${erdPath}/integration.mmd`;
const configurationPaths = [
	"docs/admin/configuration-reference.mdx",
	"docs/admin/_configuration-reference",
];
/** The generated paths of each step of the job. */
const generators = {
	openapi: apiPaths,
	"configuration-reference": configurationPaths,
	schema: [erdPath],
};

function fixture() {
	const repo = mkdtempSync(path.join(tmpdir(), "generated-clean-"));
	const env = environmentForGitFixture();
	const git = (...args: string[]) =>
		execFileSync("git", args, {
			cwd: repo,
			env,
			encoding: "utf8",
			stdio: ["ignore", "pipe", "pipe"],
		});
	git("init", "--quiet", "--initial-branch=main");
	git("config", "user.name", "Test");
	git("config", "user.email", "test@example.invalid");
	for (const file of [
		"server/openapi.yaml",
		"server/agent-gateway.yaml",
		"webapp/src/api/client.ts",
		"extension/src/api/client.ts",
		"figma-plugin/src/api/client.ts",
		erdFile,
		"unrelated.txt",
	]) {
		mkdirSync(path.dirname(path.join(repo, file)), { recursive: true });
		writeFileSync(path.join(repo, file), "original\n");
	}
	git("add", ".");
	git("commit", "--quiet", "-m", "initial");
	return {
		repo,
		git,
		check: (paths: string[], subdirectory = ".") =>
			spawnSync(process.execPath, [checker, ...paths], {
				cwd: path.join(repo, subdirectory),
				env,
				encoding: "utf8",
			}),
		shell: (script: string, runnerTemp: string, more: Record<string, string> = {}) =>
			spawnSync("bash", ["--noprofile", "--norc", "-eo", "pipefail", "-c", script], {
				cwd: repo,
				env: { ...env, RUNNER_TEMP: runnerTemp, ...more },
				encoding: "utf8",
			}),
		index: () => readFileSync(path.join(repo, ".git/index")),
	};
}

for (const file of [
	"server/openapi.yaml",
	"server/agent-gateway.yaml",
	"webapp/src/api/client.ts",
	"extension/src/api/client.ts",
	erdFile,
]) {
	for (const change of ["modified", "deleted", "staged"]) {
		void test(`rejects ${change} ${file} without changing the index`, (t) => {
			const { repo, git, check, index } = fixture();
			t.after(() => rmSync(repo, { recursive: true, force: true }));
			if (change === "deleted") {
				rmSync(path.join(repo, file));
			} else {
				writeFileSync(path.join(repo, file), "generated change\n");
			}
			if (change === "staged") {
				git("add", file);
			}
			const before = index();
			const result = check(file === erdFile ? [erdPath] : apiPaths, "server");
			assert.equal(result.status, 1, result.stderr);
			assert.ok(result.stderr.includes(file.split("/").at(-1) ?? file));
			assert.deepEqual(index(), before);
		});
	}
}

for (const change of ["added", "renamed"]) {
	void test(`rejects a generated client file that is ${change} without staging it`, (t) => {
		const { repo, check, index } = fixture();
		t.after(() => rmSync(repo, { recursive: true, force: true }));
		const added = path.join(repo, "webapp/src/api/new.ts");
		if (change === "renamed") {
			renameSync(path.join(repo, "webapp/src/api/client.ts"), added);
		} else {
			writeFileSync(added, "new client\n");
		}
		const before = index();
		assert.equal(check(apiPaths).status, 1);
		assert.deepEqual(index(), before);
	});
}

void test("API and ERD verdicts ignore unrelated drift and remain independent", (t) => {
	const { repo, git, check, index } = fixture();
	t.after(() => rmSync(repo, { recursive: true, force: true }));
	writeFileSync(path.join(repo, "unrelated.txt"), "unrelated staged change\n");
	git("add", "unrelated.txt");
	writeFileSync(path.join(repo, "untracked.txt"), "unrelated new file\n");
	const before = index();
	assert.equal(check(apiPaths).status, 0);
	assert.equal(check([erdPath]).status, 0);
	writeFileSync(path.join(repo, "server/openapi.yaml"), "API drift\n");
	assert.equal(check(apiPaths).status, 1);
	assert.equal(check([erdPath]).status, 0);
	writeFileSync(path.join(repo, erdFile), "ERD drift\n");
	assert.equal(check(apiPaths).status, 1);
	assert.equal(check([erdPath]).status, 1);
	assert.deepEqual(index(), before);
});

void test("a missing path argument is an error rather than a whole-tree check", (t) => {
	const { repo, check } = fixture();
	t.after(() => rmSync(repo, { recursive: true, force: true }));
	const result = check([]);
	assert.notEqual(result.status, 0);
	assert.match(result.stderr, /Name the generated paths/u);
});

void test("both workflow checks are path-scoped and keep independent outcomes and the packaged JAR", () => {
	const workflow = parseDocument(readFileSync(".github/workflows/ci-build.yml", "utf8"));
	const steps = workflow.getIn(["jobs", "server-api", "steps"]);
	assert.ok(isSeq(steps));
	for (const [id, paths] of [
		["openapi", apiPaths],
		["schema", [erdPath]],
	] as const) {
		const step: unknown = steps.items.find((item) => isMap(item) && item.get("id") === id);
		assert.ok(isMap(step));
		assert.equal(step.get("continue-on-error"), true);
		const run = String(step.get("run"));
		assert.ok(run.includes(`node scripts/assert-generated-clean.ts ${paths.join(" ")}`));
		assert.doesNotMatch(run, /git add|git diff --cached/u);
		if (id === "openapi") {
			assert.equal(
				step.getIn(["env", "HEPHAESTUS_APPLICATION_JAR"]),
				`\${{ steps.server.outputs.executable-jar }}`,
			);
			assert.match(run, /vp run generate:api/u);
		} else {
			// Independent of the generator above, but not of the setup: ci-contract-server.test.ts has the reason.
			assert.equal(step.get("if"), `\${{ !cancelled() && steps.postgres.outcome == 'success' }}`);
			assert.match(run, /vp run db:check-drift/u);
			assert.match(run, /vp run db:generate-erd-docs/u);
			assert.match(run, /trap 'docker stop postgres-db.*docker rm postgres-db/u);
		}
	}
	const verdict = steps.items.find(
		(item) => isMap(item) && item.get("name") === "Evaluate generated artifacts",
	);
	assert.ok(isMap(verdict));
	assert.equal(verdict.get("if"), "always()");
	assert.equal(verdict.getIn(["env", "OPENAPI"]), `\${{ steps.openapi.outcome }}`);
	assert.equal(verdict.getIn(["env", "SCHEMA"]), `\${{ steps.schema.outcome }}`);
});

function executable(file: string): boolean {
	try {
		accessSync(file, constants.X_OK);
		return true;
	} catch {
		return false;
	}
}

for (const state of ["matching base", "different generated base", "dirty generated file"]) {
	void test(
		`apply the patch of the generated files with a ${state}`,
		{ skip: process.platform === "win32" },
		(t) => {
			const { repo, git, index, shell } = fixture();
			t.after(() => rmSync(repo, { recursive: true, force: true }));
			const workflow = parseDocument(readFileSync(".github/workflows/ci-build.yml", "utf8"));
			const steps = workflow.getIn(["jobs", "server-api", "steps"]);
			assert.ok(isSeq(steps));
			const { items } = steps;
			const step = items.find((item) => isMap(item) && item.get("id") === "generated-patch");
			assert.ok(isMap(step));
			// A tool that a later step cannot set up must not cost the author the patch.
			assert.match(String(step.get("if")), /^always\(\) && \(/u);
			for (const [id, paths] of Object.entries(generators)) {
				const generator = items.find((item) => isMap(item) && item.get("id") === id);
				assert.ok(isMap(generator));
				assert.ok(String(generator.get("run")).includes(`echo "drift=${paths.join(" ")}" >>`), id);
				assert.ok(String(step.get("if")).includes(`steps.${id}.outputs.drift`), id);
				assert.ok(String(step.getIn(["env", "DRIFT"])).includes(`steps.${id}.outputs.drift`), id);
			}
			const docs = readFileSync("docs/contributor/ci-cd.mdx", "utf8");
			const section = docs.split("### Generated file drift\n")[1]?.split("\n### ")[0];
			const repair = section?.match(/```sh\n(?<commands>[^`]*git apply --check[^`]*)```/u)?.groups
				?.commands;
			assert.ok(repair !== undefined && repair !== "", "the repair commands");

			const artifact = path.join(repo, ".context/generated-files");
			mkdirSync(artifact, { recursive: true });
			symlinkSync(path.dirname(checker), path.join(repo, "scripts"), "dir");
			const spec = "server/openapi.yaml";
			const removed = "extension/src/api/client.ts";
			const added = "webapp/src/api/new.bin";
			const unchanged = "webapp/src/api/client.ts";
			const handwritten = "unrelated.txt";
			const binary = Buffer.from([0, 0xff, 0x7f]);
			writeFileSync(path.join(repo, spec), "generated spec\n");
			chmodSync(path.join(repo, spec), 0o755);
			writeFileSync(path.join(repo, added), binary);
			writeFileSync(path.join(repo, erdFile), "generated diagram\n");
			rmSync(path.join(repo, removed));
			writeFileSync(path.join(repo, handwritten), "handwritten edit\n");
			const generated = shell(String(step.get("run")), artifact, {
				DRIFT: `${apiPaths.join(" ")}  ${erdPath}`,
			});
			assert.equal(generated.status, 0, generated.stderr);
			assert.equal(git("diff", "--cached", "--name-only"), "");
			git("restore", "--", spec, removed, erdFile);
			rmSync(path.join(repo, added));
			// A contributor's clone lacks the blobs that `git add` wrote here, so the patch alone must carry them.
			git("prune", "--expire=now");

			if (state !== "matching base") {
				writeFileSync(path.join(repo, unchanged), `${state}\n`);
				if (state === "different generated base") {
					git("add", unchanged);
					git("commit", "--quiet", "-m", "different generated tree");
				}
			}
			const before = index();
			const applied = shell(repair, artifact);
			assert.deepEqual(index(), before);
			assert.deepEqual(
				readFileSync(path.join(repo, handwritten)),
				Buffer.from("handwritten edit\n"),
			);

			if (state === "matching base") {
				assert.equal(applied.status, 0, applied.stderr);
				assert.equal(readFileSync(path.join(repo, spec), "utf8"), "generated spec\n");
				assert.equal(readFileSync(path.join(repo, erdFile), "utf8"), "generated diagram\n");
				assert.equal(executable(path.join(repo, spec)), true);
				assert.deepEqual(readFileSync(path.join(repo, added)), binary);
				assert.equal(existsSync(path.join(repo, removed)), false);
			} else {
				assert.equal(applied.status, 1, applied.stderr);
				assert.equal(readFileSync(path.join(repo, spec), "utf8"), "original\n");
				assert.equal(executable(path.join(repo, spec)), false);
				assert.equal(readFileSync(path.join(repo, removed), "utf8"), "original\n");
				assert.equal(existsSync(path.join(repo, added)), false);
				assert.equal(readFileSync(path.join(repo, unchanged), "utf8"), `${state}\n`);
			}
		},
	);
}

void test("an unmatched generated path fails even when another path matches", (t) => {
	const { repo, check, index } = fixture();
	t.after(() => rmSync(repo, { recursive: true, force: true }));
	const before = index();
	assert.notEqual(check(["server/openapi.yaml", "docs/contributor/erd/missing.mmd"]).status, 0);
	assert.deepEqual(index(), before);
});

void test("no-op regeneration passes without refreshing the index", (t) => {
	const { repo, check, index } = fixture();
	t.after(() => rmSync(repo, { recursive: true, force: true }));
	const before = index();
	writeFileSync(path.join(repo, "server/openapi.yaml"), "original\n");
	assert.equal(check(apiPaths).status, 0);
	assert.deepEqual(index(), before);
});
