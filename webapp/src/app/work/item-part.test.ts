import { assert, expect, it } from "vitest";
import { filePart } from "@/domain/items/file-part";
import { boardPage } from "@/integrations/figma/components/work-fixtures";
import { ownBoard } from "@/integrations/figma/items/board/own-board";
import { ownDocument } from "@/integrations/outline/items/document/own-document";
import { ownThread } from "@/integrations/slack/items/thread/own-thread";
import { threadPage } from "@/integrations/slack/items/thread/work-fixtures";
import { partLabel } from "@/modules/context/queries/work/item-part";
import { exampleReference } from "@/stories/integrations/test-data";

const file = {
	path: "app/save:copy.ts",
	status: "modified",
	partial: true,
	lines: [
		{ oldLine: 4, text: "save()" },
		{ newLine: 4, text: "await save()" },
	],
};
const changes = { baseSha: "b", headSha: "a", partial: true, files: [file] };

it("resolves the selected side and refuses missing lines and ambiguous file names", () => {
	const anchor = "file:app/save:copy.ts:OLD:4";
	expect(filePart(anchor, changes)?.line).toBe(file.lines[0]);
	expect(filePart("file:app/save:copy.ts:NEW:4", changes)?.line).toBe(file.lines[1]);
	expect(filePart("file:app/save:copy.ts", changes)?.file).toBe(file);
	for (const invalid of [
		"OLD:04",
		"NEW:-1",
		"NEW:5",
		"RIGHT:4",
		"OLD:4:5",
		"NEW:9007199254740993",
	]) {
		expect(filePart(`file:app/save:copy.ts:${invalid}`, changes)).toBeUndefined();
	}
	expect(
		filePart(anchor, { ...changes, files: [file, { ...file, path: "app/save:copy.ts:OLD:4" }] }),
	).toBeUndefined();
});

it("names only the part that the reader received, including an id with colons", () => {
	const board = ownBoard(boardPage);
	expect(partLabel("sticky:12:22", board)).toBe("Show the reopening date under the name.");
	// A text is not a sticky note.
	expect(partLabel("sticky:12:5", board)).toBeNull();
	expect(partLabel("section:12:20", board)).toBe("What we try next");
	expect(partLabel("passage:Unseen heading", board)).toBeNull();
	const reply = threadPage.thread.messages[1];
	assert.isDefined(reply);
	expect(partLabel(`message:${reply.id}`, ownThread(threadPage))).toMatch(/^Jonas Weber · /u);
	expect(partLabel("message:0", ownThread(threadPage))).toBeNull();
});

it("only names Outline headings the passage view can open", () => {
	const reference = exampleReference({
		provider: "OUTLINE",
		kind: "outline.document",
		id: "guide",
	});
	const response = ownDocument({
		work: {
			item: { id: "6", kind: reference.kind, reference },
			asOf: new Date(0),
			relations: [],
		},
		document: {
			comments: [],
			revisions: [],
			history: [],
			text: "## Getting started ##\n\n~~~sh\n# private sample\n~~~",
		},
	});
	expect(partLabel("passage:private sample", response)).toBeNull();
	expect(partLabel("passage:Getting started", response)).toBe("Getting started");
});

it("leaves a revision out of the history when Revision history already lists it", () => {
	const reference = exampleReference({
		provider: "OUTLINE",
		kind: "outline.document",
		id: "guide",
	});
	const author = exampleReference({ provider: "OUTLINE", kind: "person", id: "lena" });
	const elsewhere = { ...author, origin: { ...author.origin, sourceKey: "another-source" } };
	const [shown, hidden] = [new Date(1000), new Date(2000)];
	const { history } = ownDocument({
		work: {
			item: { id: "6", kind: reference.kind, reference },
			asOf: new Date(0),
			relations: [],
		},
		document: {
			comments: [],
			revisions: [
				{ id: "a", author, createdAt: shown },
				{ id: "b", author: elsewhere, createdAt: hidden },
			],
			history: [
				{ kind: "PUBLISHED", occurredAt: shown },
				{ kind: "REVISED", occurredAt: shown },
				{ kind: "REVISED", occurredAt: hidden },
			],
		},
	});
	expect(history.map(({ kind, occurredAt }) => [kind, occurredAt])).toStrictEqual([
		["PUBLISHED", shown],
		["REVISED", hidden],
	]);
});
