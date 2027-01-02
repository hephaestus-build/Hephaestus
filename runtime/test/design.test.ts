import assert from "node:assert/strict";
import test from "node:test";
import { design } from "#src/reviews/runs/design.ts";
import type { Kit, ReadResult } from "#src/reviews/workflows/contract/kit.ts";

const node = { partType: "node", version: "41", format: "text" } as const;
const opened = {
	state: "opened",
	common: "design",
	kind: "figma.file",
	item: "32",
	version: "41",
	partType: "node",
	evidence: "e1",
	instructions: "",
	filterHelp: "",
	relations: {},
	partTypes: { node: "A page, a frame or what is on it" },
	content: [
		{ ...node, partKey: "6:7", content: "Check", fields: { type: "FRAME" } },
		// A long node comes as several entries. Only the first one has its fields.
		{ ...node, partKey: "6:7", content: "out" },
		{ ...node, partKey: "6:8", content: "Pay", fields: { type: "TEXT" } },
	],
} satisfies ReadResult<"open">;

function practice(kit: Pick<Kit, "design">, result: ReadResult<"open">) {
	const work = kit.design(result);
	assert.ok(work);
	assert.deepEqual(
		work.content.map((entry) => [entry.partKey, entry.text]),
		[
			["6:7", "Checkout"],
			["6:8", "Pay"],
		],
	);
	assert.equal(work.content[1]?.image, undefined);
	return work;
}

void test("one design practice reads a selection and a file as nodes and opens pictures on demand", () => {
	const file = practice({ design }, opened);
	assert.equal(file.kind, "figma.file");
	assert.deepEqual(file.content[0]?.image, {
		item: "32",
		version: "41",
		partType: "node",
		partKey: "6:7",
		as: "picture",
	});
	const board = practice({ design }, { ...opened, kind: "design.board" });
	assert.equal(board.kind, "design.board");
	assert.equal(board.content[0]?.image, undefined);
});

void test("a refused open, another part type or an unknown native kind supplies no design", () => {
	assert.equal(design({ state: "gap", reason: "refused" }), undefined);
	assert.equal(design({ ...opened, partType: "comment" }), undefined);
	const { partType: _, ...item } = opened;
	assert.equal(design(item), undefined);
	assert.equal(design({ ...opened, kind: "other" }), undefined);
	assert.equal(design({ ...opened, common: "document" }), undefined);
});
