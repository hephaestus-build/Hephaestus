import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { cp, mkdir, mkdtemp, readFile, realpath, rm, symlink, writeFile } from "node:fs/promises";
import path from "node:path";
import { after, before, test } from "node:test";
import { pathToFileURL } from "node:url";

import { z } from "zod";

const install = path.resolve(import.meta.dirname, "../..");
const repository = path.resolve(install, "../../..");
let root = "";
let source = "";
let artifact = "";
let dependencies = "";

function runNode(entry: string, flags: string[] = [], args: string[] = []) {
	const result = spawnSync(process.execPath, [...flags, entry, ...args], {
		cwd: repository,
		encoding: "utf8",
		timeout: 20_000,
		env: { COMPILED_PARENT_SENTINEL: "parent-only" },
	});
	assert.ifError(result.error);
	return result;
}

before(async () => {
	await mkdir(path.join(repository, "tmp"), { recursive: true });
	root = await mkdtemp(path.join(repository, "tmp/compiled-toolkit-"));
	dependencies = await realpath(path.join(repository, "node_modules"));
	source = path.join(root, "source");
	await cp(install, source, {
		recursive: true,
		filter: (file) => !["node_modules", "dist"].includes(path.basename(file)),
	});
	await symlink(path.join(repository, "node_modules"), path.join(source, "node_modules"));
	const built = runNode(
		path.join(source, "build.ts"),
		[],
		[path.join(repository, "node_modules/typescript/bin/tsc")],
	);
	assert.equal(built.status, 0, built.stderr);
	artifact = path.join(source, "dist");
});

after(async () => {
	if (root !== "") {
		await rm(root, { recursive: true, force: true });
	}
});

void test("the image build removes obsolete JavaScript before rebuilding", async () => {
	await writeFile(path.join(artifact, "obsolete.js"), "obsolete");
	const built = runNode(
		path.join(source, "build.ts"),
		[],
		[path.join(repository, "node_modules/typescript/bin/tsc")],
	);
	assert.equal(built.status, 0, built.stderr);
	await assert.rejects(readFile(path.join(artifact, "obsolete.js")), { code: "ENOENT" });
});

void test("compiled public imports work and private imports remain refused", async () => {
	const manifest: unknown = JSON.parse(await readFile(path.join(artifact, "package.json"), "utf8"));
	const { exports } = z.object({ exports: z.record(z.string(), z.string()) }).parse(manifest);
	const allowed = Object.keys(exports).map((name) =>
		name === "." ? "@hephaestus/practice-scripts" : `@hephaestus/practice-scripts/${name.slice(2)}`,
	);
	const guard = pathToFileURL(path.join(artifact, "lib/core/script-imports.js")).href;
	const privateFile = path.join(artifact, "lib/core/script-run.js");
	const specifiers = [
		...allowed,
		"node:fs",
		"@hephaestus/practice-scripts/lib/core/script-run.js",
		path.relative(root, privateFile),
		pathToFileURL(privateFile).href,
	];
	for (const [index, specifier] of specifiers.entries()) {
		const entry = path.join(root, `import-${index}.mjs`);
		const code = {
			"workflow.ts": `await import(${JSON.stringify(specifier)}); console.log("public import loaded");`,
		};
		await writeFile(
			entry,
			`import { guardWorkflowImports, workflowFile } from ${JSON.stringify(guard)}; guardWorkflowImports(${JSON.stringify(code)}); await import(workflowFile());\n`,
		);
		const result = runNode(entry, [
			"--permission",
			`--allow-fs-read=${root}`,
			`--allow-fs-read=${path.join(repository, "node_modules")}`,
			`--allow-fs-read=${dependencies}`,
		]);
		if (allowed.includes(specifier)) {
			assert.equal(result.status, 0, result.stderr);
			assert.match(result.stdout, /public import loaded/u);
		} else {
			assert.notEqual(result.status, 0);
			assert.match(result.stderr, /A workflow package can import only/u);
		}
	}
});

void test("the compiled toolkit runs a workflow package that reaches nothing outside its context", async () => {
	const outside = path.join(root, "outside.txt");
	await writeFile(outside, "private");
	const code = {
		"lib/step.ts": `export const step: string = "check-practice";\n`,
		"workflow.ts": `import { defineWorkflow } from "@hephaestus/practice-scripts";
import { step } from "./lib/step.ts";
const { spawnSync } = process.getBuiltinModule("node:child_process");
const { readFileSync, writeFileSync } = process.getBuiltinModule("node:fs");
const net = process.getBuiltinModule("node:net");
const attempt = (action: () => unknown) => { try { action(); return "allowed"; } catch (error) { return (error as { code: string }).code; } };
export default defineWorkflow(async (ctx) => {
  const network = await new Promise((resolve) => net.connect({ host: "127.0.0.1", port: 1 })
    .on("error", (error: { code: string }) => resolve(error.code)).on("connect", () => resolve("allowed")));
  ctx.log(JSON.stringify({
    environment: Object.keys(process.env).filter((name) => name !== "__CF_USER_TEXT_ENCODING"),
    network,
    read: attempt(() => readFileSync(${JSON.stringify(outside)})),
    write: attempt(() => writeFileSync(${JSON.stringify(outside)}, "changed")),
    program: attempt(() => spawnSync("true")),
  }));
  await ctx.each(ctx.assignments, async (each) => await ctx.review(step, each));
});\n`,
	};
	const entry = path.join(root, "workflow.mjs");
	await writeFile(
		entry,
		`import { forkedProgram } from ${JSON.stringify(pathToFileURL(path.join(artifact, "lib/core/script-run.js")).href)};
import { runWorkflow } from ${JSON.stringify(pathToFileURL(path.join(artifact, "lib/core/workflow-host.js")).href)};
const logs = [];
const { outcomes, failure } = await runWorkflow(
  { code: ${JSON.stringify(code)}, kind: "scm.issue", item: {}, files: null, assignments: [{ key: "k", practice: "p" }], deadline: Date.now() + 15000 },
  { start: forkedProgram, signal: new AbortController().signal, log: (line) => logs.push(line.trim().replace("[workflow] ", "")), read: async () => {}, review: async ({ name, assignment }) => ({ summary: name + " " + assignment.practice }) },
);
console.log(JSON.stringify([failure ?? null, [...outcomes], logs.map((line) => JSON.parse(line))]));\n`,
	);
	const result = runNode(entry);
	assert.equal(result.status, 0, result.stderr);
	assert.deepEqual(JSON.parse(result.stdout), [
		null,
		[["k", { status: "answered", candidate: { summary: "check-practice p" } }]],
		[
			{
				// macOS can add its own marker to an empty environment; the program leaves that one out.
				environment: [],
				network: "ERR_ACCESS_DENIED",
				read: "ERR_ACCESS_DENIED",
				write: "ERR_ACCESS_DENIED",
				program: "ERR_ACCESS_DENIED",
			},
		],
	]);
});
