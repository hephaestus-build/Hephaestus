import assert from "node:assert/strict";
import { mkdtemp, readFile, rm } from "node:fs/promises";
import { stripTypeScriptTypes } from "node:module";
import { tmpdir } from "node:os";
import path from "node:path";
import test from "node:test";
import { fileURLToPath } from "node:url";

import { createClient } from "@hey-api/openapi-ts";

import { discriminatedUnionDates } from "./discriminated-union-dates.ts";

function isTransformer(value: unknown): value is (input: unknown) => unknown {
	return typeof value === "function";
}

await test("generated evidence converts the date of its source state", async () => {
	const directory = await mkdtemp(path.join(tmpdir(), "hephaestus-union-dates-"));
	try {
		await createClient({
			input: fileURLToPath(new URL("../../server/openapi.yaml", import.meta.url)),
			output: directory,
			logs: { level: "silent", file: false },
			plugins: [
				"@hey-api/typescript",
				{
					name: "@hey-api/transformers",
					dates: true,
					bigInt: false,
					transformers: [discriminatedUnionDates],
				},
			],
		});
		const emitted = await readFile(path.join(directory, "transformers.gen.ts"), "utf8");
		assert.doesNotMatch(emitted, /value: any/u);
		const source = stripTypeScriptTypes(emitted);
		const generated: unknown = await import(
			`data:text/javascript;base64,${Buffer.from(source).toString("base64")}`
		);
		const at = "2026-10-14T12:00:00Z";
		assert.match(emitted, /['"]state['"] in value\.source/u);
		assert.ok(
			generated !== null &&
				typeof generated === "object" &&
				"getBoardEvidenceResponseTransformer" in generated,
		);
		const evidence = generated.getBoardEvidenceResponseTransformer;
		assert.ok(isTransformer(evidence));
		const turns = [{ message: { availability: "UNAVAILABLE" } }];
		assert.deepEqual(
			await evidence({
				kind: "THREAD",
				source: { availability: "AVAILABLE", state: { observedAt: at } },
				turns,
			}),
			{
				kind: "THREAD",
				source: { availability: "AVAILABLE", state: { observedAt: new Date(at) } },
				turns: [{ message: { availability: "UNAVAILABLE" } }],
			},
		);
	} finally {
		await rm(directory, { recursive: true, force: true });
	}
});

await test("generated card alternatives convert dates, also an alternative that serves two states", async () => {
	const directory = await mkdtemp(path.join(tmpdir(), "hephaestus-card-dates-"));
	try {
		await createClient({
			input: fileURLToPath(new URL("../../server/openapi.yaml", import.meta.url)),
			output: directory,
			logs: { level: "silent", file: false },
			plugins: [
				"@hey-api/typescript",
				{
					name: "@hey-api/transformers",
					dates: true,
					bigInt: false,
					transformers: [discriminatedUnionDates],
				},
			],
		});
		const emitted = await readFile(path.join(directory, "transformers.gen.ts"), "utf8");
		assert.doesNotMatch(emitted, /value: any/u);
		const source = stripTypeScriptTypes(emitted);
		const generated: unknown = await import(
			`data:text/javascript;base64,${Buffer.from(source).toString("base64")}`
		);
		assert.ok(
			generated !== null &&
				typeof generated === "object" &&
				"getOwnPracticePageFeedbackResponseTransformer" in generated,
		);
		const { getOwnPracticePageFeedbackResponseTransformer: transform } = generated;
		assert.ok(isTransformer(transform));
		const at = "2026-10-14T12:00:00Z";
		const date = new Date(at);
		for (const kind of ["FEEDBACK", "REPLACED"]) {
			assert.deepEqual(
				await transform([
					{ kind, preparedAt: at, closedAt: null, evidence: [{ recordedAt: at }], cleanWork: [] },
				]),
				[
					{
						kind,
						preparedAt: date,
						closedAt: null,
						evidence: [{ recordedAt: date }],
						cleanWork: [],
					},
				],
				kind,
			);
		}
		assert.deepEqual(
			await transform([{ kind: "COMMENT_ONLY", preparedAt: at, comment: { postedAt: at } }]),
			[{ kind: "COMMENT_ONLY", preparedAt: date, comment: { postedAt: date } }],
		);
	} finally {
		await rm(directory, { recursive: true, force: true });
	}
});
