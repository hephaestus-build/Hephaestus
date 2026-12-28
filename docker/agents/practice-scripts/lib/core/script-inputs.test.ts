import assert from "node:assert/strict";
import { mkdtemp, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";
import { test } from "node:test";
import { requested, scan } from "../../run-bundled.ts";
import { practiceInputsSchema } from "./contract.ts";
import { InputReader, parseInputs } from "./script-inputs.ts";

void test("core validates kind grammar without a closed domain list and preserves bigint ids", () => {
	const inputs = requested("new_domain.new_item");
	inputs.scope.item.id = "9007199254740993";
	assert.equal(practiceInputsSchema.parse(inputs).scope.item.id, "9007199254740993");
	assert.equal(practiceInputsSchema.safeParse({ ...inputs, kind: "bad" }).success, false);
});

void test("core refuses retired fields and a different assigned item kind", () => {
	const inputs = requested();
	for (const key of ["work", "cause", "subject", "previous"]) {
		assert.equal(practiceInputsSchema.safeParse({ ...inputs, [key]: {} }).success, false);
		assert.equal(practiceInputsSchema.safeParse({ ...inputs, [key]: null }).success, false);
	}
	assert.equal(
		practiceInputsSchema.safeParse({
			...inputs,
			scope: { ...inputs.scope, item: { id: "1", kind: "scm.issue" } },
		}).success,
		false,
	);
	assert.equal(practiceInputsSchema.safeParse({ ...inputs, contractVersion: 2 }).success, false);
});

void test("scan inputs are developerless and cannot carry a baseVersion", () => {
	const inputs = scan("src/main.ts");
	assert.equal(practiceInputsSchema.safeParse(inputs).success, true);
	assert.equal(
		practiceInputsSchema.safeParse({ ...inputs, about: { role: "AUTHOR", developerId: "1" } })
			.success,
		false,
	);
	assert.equal(
		practiceInputsSchema.safeParse({ ...inputs, scope: { ...inputs.scope, baseVersion: "old" } })
			.success,
		false,
	);
});

void test("the host reads one input record for a practice, and no missing, malformed or mismatched one", async () => {
	const practicesDir = await mkdtemp(path.join(tmpdir(), "practice-inputs-"));
	const file = path.join(practicesDir, "fixture.inputs.json");
	try {
		const reader = new InputReader({ practicesDir });
		assert.ok("error" in (await reader.read("fixture")));
		await writeFile(file, "{");
		assert.ok("error" in (await reader.read("fixture")));
		assert.ok("error" in parseInputs("different", requested()));
		await writeFile(file, JSON.stringify(requested()));
		assert.deepEqual(await reader.read("fixture"), {
			inputs: practiceInputsSchema.parse(requested()),
		});
	} finally {
		await rm(practicesDir, { recursive: true, force: true });
	}
});
