import assert from "node:assert/strict";
import test from "node:test";
import type { Kit, ReadResult } from "#src/reviews/workflows/contract/kit.ts";
import { design } from "#src/reviews/runs/design.ts";

const opened = {
	state: "opened",
	common: "design",
	kind: "figma.file",
	item: "32",
	version: "41",
	part: "content",
	evidence: "e1",
	instructions: "",
	filterHelp: "",
	relations: {},
	parts: { image: "Open this frame" },
	content: [
		{ place: "6:7", kind: "frame", content: "Checkout" },
		{ place: "6:8", kind: "text", content: "Pay" },
	],
} satisfies ReadResult<"open">;

function practice(kit: Pick<Kit, "design">, result: ReadResult<"open">) {
	const work = kit.design(result);
	assert.ok(work);
	assert.deepEqual(
		work.content.map((entry) => entry.text),
		["Checkout", "Pay"],
	);
	assert.equal(work.content[1]?.image, undefined);
	return work;
}

void test("one design practice reads a selection and a file in order and opens pictures on demand", () => {
	const file = practice({ design }, opened);
	assert.equal(file.kind, "figma.file");
	assert.deepEqual(file.pages, { item: "32", version: "41", part: "pages" });
	assert.deepEqual(file.content[0]?.image, {
		item: "32",
		version: "41",
		part: "image",
		member: "6:7",
	});
	const board = practice(
		{ design },
		{ ...opened, kind: "design.board", parts: { record: "Elements" } },
	);
	assert.equal(board.kind, "design.board");
	assert.deepEqual(board.elements, { item: "32", version: "41", part: "record" });
	assert.equal(board.content[0]?.image, undefined);
});

void test("a refused open, another part or an unknown native kind supplies no design", () => {
	assert.equal(design({ state: "gap", reason: "refused" }), undefined);
	assert.equal(design({ ...opened, part: "pages" }), undefined);
	assert.equal(design({ ...opened, kind: "other" }), undefined);
	assert.equal(design({ ...opened, common: "document" }), undefined);
	assert.equal(design({ ...opened, parts: {} })?.content[0]?.image, undefined);
});
