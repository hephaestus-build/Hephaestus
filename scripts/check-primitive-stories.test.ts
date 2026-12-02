import assert from "node:assert/strict";
import { mkdir, mkdtemp, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";
import { test } from "node:test";

import { measure } from "./check-primitive-stories.ts";

const UI = "webapp/src/components/ui";
const COMPONENT = "function Card() { return null; }\nexport { Card };\n";

async function measureTree(files: Record<string, string>, withoutStory: readonly string[] = []) {
	const root = await mkdtemp(path.join(tmpdir(), "primitive-stories-"));
	try {
		await mkdir(path.join(root, UI), { recursive: true });
		for (const [name, source] of Object.entries(files)) {
			await writeFile(path.join(root, UI, name), source);
		}
		return await measure(root, new Set(withoutStory));
	} finally {
		await rm(root, { recursive: true, force: true });
	}
}

void test("a primitive with its own story passes", async () => {
	const result = await measureTree({ "card.tsx": COMPONENT, "card.stories.tsx": "" });
	assert.deepEqual(result, { primitives: ["card"], missing: [], stale: [] });
});

void test("a primitive with no story fails unless the list names it", async () => {
	const unlisted = await measureTree({ "card.tsx": COMPONENT });
	assert.deepEqual(unlisted.missing, ["card"]);
	const listed = await measureTree({ "card.tsx": COMPONENT }, ["card"]);
	assert.deepEqual(listed.missing, []);
});

void test("a gallery story does not count for a primitive", async () => {
	const result = await measureTree({ "card.tsx": COMPONENT, "motion.stories.tsx": "" });
	assert.deepEqual(result.missing, ["card"]);
});

void test("a module that exports no component is not a primitive", async () => {
	const result = await measureTree({
		"part-class.tsx": "export const PART_CLASS = 'x';\nexport function partClass() {}\n",
	});
	assert.deepEqual(result.primitives, []);
});

void test("a listed primitive that got its story, or a gone file, is stale", async () => {
	const result = await measureTree({ "card.tsx": COMPONENT, "card.stories.tsx": "" }, [
		"card",
		"removed",
	]);
	assert.deepEqual(result.stale, ["card", "removed"]);
});

void test("the repository's list matches its primitives", async () => {
	const { primitives, missing, stale } = await measure(path.resolve(import.meta.dirname, ".."));
	assert.ok(primitives.length > 0);
	assert.deepEqual({ missing, stale }, { missing: [], stale: [] });
});
