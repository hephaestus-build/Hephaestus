import assert from "node:assert/strict";
import { test } from "node:test";
import { inputOf, requireInput, samePath } from "#src/evaluation/runs/calibration/replay.ts";
import { read, start, target } from "#src/platform/runtime/schema.ts";

const pin = {
	work: "1",
	revision: "revision",
	asOf: "2026-01-02T00:00:00Z",
	manifest: { id: "manifest", digest: "digest" },
};
const practice = target.parse({
	id: crypto.randomUUID(),
	practice: {
		key: "p",
		version: "2",
		name: "Tests",
		text: "Look for a test.",
		whatCountsHere: "",
		required: ["change"],
	},
	about: { kind: "account", id: "4", role: "author" },
	problems: [],
});
const version = { id: "3", workflow: "example", digest: "a".repeat(64) };
const trial = { mode: "full", version, pin, caseId: "case" };
const request = {
	mode: "trial",
	review: "review",
	run: "run",
	cause: { source: "event", id: "e1", at: "2026-01-01T00:00:00.000Z" },
	targets: [practice],
	roles: { id: "roles", digest: "role" },
	version,
	pin,
	dependencies: [],
	trial,
};
const evidence = read.parse({
	receipt: {
		id: "receipt",
		pin,
		query: { op: "open", item: "work", partType: "changed_file" },
		scope: "changed_file",
		status: "partial",
		omitted: [{ source: "other", reason: "INCOMPLETE" }],
		matches: 1,
		total: 2,
		scanned: 1,
	},
	pages: [
		{
			id: "page",
			receipt: "receipt",
			source: "file",
			revision: "revision",
			path: "example.ts",
			partType: "changed_file",
			partKey: "example.ts",
			version: "revision",
			from: 1,
			to: 1,
			text: "example",
			plain: "example",
		},
	],
});
const saved = {
	kind: "agent",
	path: ["group", practice.id, "check", "1"],
	target: practice.id,
	role: "judge",
	prompt: "Read the change.",
	input: inputOf(practice, [evidence], null),
	output: {},
	round: 1,
	tools: [],
	turns: [],
} as const;

await test("trial assignments exclude private expectations and reject another pin", () => {
	assert.ok(start.safeParse(request).success);
	for (const extra of [
		{ expected: "NOT_MET" },
		{ note: "private" },
		{ pin: { ...pin, revision: "other" } },
	]) {
		assert.equal(start.safeParse({ ...request, trial: { ...trial, ...extra } }).success, false);
	}
	assert.equal(start.safeParse({ ...request, mode: "official" }).success, false);
});
await test("a new run may rebind the same target, never a sibling or another path", () => {
	const next = { ...practice, id: crypto.randomUUID() };
	const path = ["group", next.id, "check", "1"];
	const packet = { ...saved, tools: [], turns: [], path: [...saved.path] };
	assert.ok(samePath(path, packet, next));
	assert.equal(
		samePath(path, packet, { ...next, about: { kind: "account", role: "author", id: "5" } }),
		false,
	);
	assert.equal(samePath(["group", next.id, "other", "1"], packet, next), false);
	assert.equal(samePath(["group", next.id, "check", "2"], packet, next), false);
});
await test("refuse a stale step when gathering changed, including a lost omission", () => {
	const packet = { ...saved, tools: [], turns: [], path: [...saved.path] };
	requireInput(packet, inputOf(practice, [evidence], null));
	for (const changed of [
		{ ...evidence, pages: [] },
		{
			...evidence,
			receipt: {
				...evidence.receipt,
				omitted: [],
				status: "complete" as const,
				cursor: undefined,
			} as const,
		},
		{ ...evidence, receipt: { ...evidence.receipt, pin: { ...pin, revision: "other" } } },
	]) {
		assert.throws(() => requireInput(packet, inputOf(practice, [changed], null)), /UNAVAILABLE/u);
	}
});
