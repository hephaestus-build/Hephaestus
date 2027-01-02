import assert from "node:assert/strict";
import test from "node:test";

import { workflowData } from "#src/platform/runtime/schema.ts";
import type { ByCode, CheckKit, Told } from "#src/reviews/workflows/contract/checks.ts";
import { itemKinds } from "#src/reviews/workflows/contract/items.ts";
import type { Page, Pin, PinnedRead } from "#src/reviews/workflows/contract/kit.ts";
import merge from "./methods/merge.ts";
import { catalog as practices } from "./packages.ts";
import { releaseForPractices, releaseOfCriteria } from "./release.ts";

const pin: Pin = {
	work: "work",
	revision: "v",
	asOf: "2026-01-03T00:00:00Z",
	manifest: { id: "pin", digest: "digest" },
};
const described = {
	kind: "github.pull_request",
	common: "change",
	instructions: "",
	filterHelp: "",
	partTypes: {},
	relations: {},
};
function opened(partType: string | undefined, pages: Page[], fields = {}, whole = true) {
	const query = {
		op: "open",
		item: "work",
		...(partType === undefined ? {} : { partType }),
	} as const;
	const counts = { scanned: pages.length, matches: pages.length };
	const receipt = { id: partType ?? "item", pin, scope: partType ?? "items", query, ...counts };
	const result = {
		...described,
		state: "opened" as const,
		item: "work",
		version: "v",
		evidence: "",
	};
	return {
		pages,
		receipt: whole
			? { ...receipt, status: "complete", omitted: [], total: pages.length }
			: { ...receipt, status: "partial", omitted: [{ reason: "INCOMPLETE" }], total: null },
		result: { ...result, content: [], fields },
	} satisfies PinnedRead;
}
const code = { about: { part: { partType: "changed_file", partKey: "src/retry.ts" } } };
function comment(thread: string, time: string, more: Partial<Page> = {}): Page {
	const span = { from: 1, to: 1, revision: "v", source: `part:${thread}` };
	const writer = { serverId: "1", subject: "2", name: "Mara", time };
	const text = { text: "Why?", plain: "Why?", path: thread, partKey: thread, partType: "comment" };
	const { fields, ...facts } = more;
	const page = { id: thread, receipt: "comment", version: "v", writer, ...span, ...text, ...facts };
	return { ...page, fields: { thread, ...fields } };
}
async function counted(sources: readonly PinnedRead[]) {
	let said: Told | undefined;
	const kit = {
		sources: async () => sources,
		model: (role: string) => ({ by: "MODEL", role }),
		rule: (answer: ByCode["answer"]) => ({ by: "RULE", answer }),
		check: async (keys: readonly string[], { by }: { by: { answer?: () => Told } }) => {
			if (keys.includes("open-threads-at-merge")) {
				said = by.answer?.();
			}
			return [];
		},
	};
	// oxlint-disable-next-line typescript/no-unsafe-type-assertion -- The method uses only these.
	await merge(kit as unknown as CheckKit);
	return said;
}

await test("a thread counts as open when nobody had resolved it at the merge", async () => {
	const merged = opened(undefined, [], { mergedAt: "2026-01-02T12:00:00Z" });
	const threads = opened("comment", [
		comment("open", "2026-01-01T08:00:00Z", code),
		comment("before", "2026-01-01T08:00:00Z", {
			...code,
			fields: { resolvedAt: "2026-01-02T11:00:00Z" },
		}),
		comment("after", "2026-01-01T08:00:00Z", {
			...code,
			fields: { resolvedAt: "2026-01-02T13:00:00Z" },
		}),
		comment("later", "2026-01-02T13:00:00Z", code),
		comment("plain", "2026-01-01T08:00:00Z"),
	]);
	const said = await counted([merged, threads]);
	assert.ok(said && "value" in said);
	assert.deepEqual([said.value, said.total], [2, 3]);
	assert.deepEqual(
		said.searched?.map(({ receipt }) => receipt.id),
		["item", "comment"],
	);
	for (const sources of [
		[merged, opened("comment", threads.pages, {}, false)],
		[merged],
		[opened(undefined, []), threads],
	]) {
		const open = await counted(sources);
		assert.ok(open && "inconclusive" in open);
	}
});

await test("each Workflow on criteria is published with its questions", () => {
	assert.equal(new Set(releaseOfCriteria.map(({ workflow }) => workflow)).size, 15);
	for (const { workflow, files, runtimePackage } of releaseOfCriteria) {
		assert.ok(!practices.has(workflow));
		assert.partialDeepStrictEqual(JSON.parse(files["criteria.json"]), {
			name: runtimePackage.graph.name,
		});
	}
});

await test("one package asks about a practice of an admin, for each kind of work", () => {
	assert.deepEqual(
		releaseForPractices.map(({ item }) => item),
		Object.keys(itemKinds),
	);
	assert.equal(
		new Set(releaseForPractices.map(({ runtimePackage }) => runtimePackage.source)).size,
		1,
	);
	for (const { item, files } of releaseForPractices) {
		const data = workflowData.parse(
			JSON.parse(files["criteria.json"].replace("{{key}}", "own-practice")),
		);
		assert.equal(data.on.item, item);
		// The server replaces exactly these. Another mark would reach the model as it is.
		const marks = new Set(files["criteria.json"].match(/\{\{\w+\}\}/gu));
		assert.deepEqual(marks, new Set(["{{name}}", "{{summary}}", "{{page}}", "{{key}}"]));
	}
});
