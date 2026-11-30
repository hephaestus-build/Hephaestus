import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { cp, mkdtemp, readFile, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";
import process from "node:process";
import { test, type TestContext } from "node:test";

const gate = path.resolve("scripts/check-agent-runtime-pins.ts");
const NODE_IMAGE_FILES = [
	"scripts/capacity-fixture.ts",
	"scripts/capacity-bench/post-render.ts",
	"scripts/release-upgrade-test.ts",
];

/** A copy of every file that the gate reads, so a test can move one pin. */
async function pinnedTree(context: TestContext): Promise<string> {
	const root = await mkdtemp(path.join(tmpdir(), "agent-runtime-pins-"));
	context.after(async () => {
		await rm(root, { recursive: true, force: true });
	});
	for (const file of [
		"package.json",
		"docker/agents/pi/Dockerfile",
		"docker/agents/pi/package.json",
		"docker/agents/pi/pnpm-lock.yaml",
		...NODE_IMAGE_FILES,
	]) {
		await cp(file, path.join(root, file), { recursive: true });
	}
	return root;
}

function run(root: string) {
	return spawnSync(process.execPath, [gate], { cwd: root, encoding: "utf8" });
}

void test("the gate accepts the committed pins", async (context) => {
	const result = run(await pinnedTree(context));

	assert.equal(result.status, 0, result.stderr);
});

for (const file of NODE_IMAGE_FILES) {
	for (const [part, pattern, replacement] of [
		["version", /node:[\d.]+-trixie-slim/u, "node:0.0.1-trixie-slim"],
		["digest", /(?<=-trixie-slim@sha256:)[a-f0-9]{64}/u, "0".repeat(64)],
	] as const) {
		void test(`the gate refuses another Node image ${part} in ${file}`, async (context) => {
			const root = await pinnedTree(context);
			const target = path.join(root, file);
			const source = await readFile(target, "utf8");
			const moved = source.replace(pattern, replacement);
			assert.notEqual(moved, source);
			await writeFile(target, moved);

			const result = run(root);

			assert.equal(result.status, 1);
			assert.ok(result.stderr.includes(`${file}: Node version and base digest must match`));
		});
	}
}
