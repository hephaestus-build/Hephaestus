import { expect, it } from "vitest";
import type { GetWorkItemResponse } from "@/api/types.gen";
import { ownDocument } from "@/integrations/outline/items/document/own-document";
import { exampleReference } from "@/stories/integrations/test-data";
import { filePart } from "./file-part";
import { partLabel } from "./item-part";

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
	const reference = exampleReference({ provider: "FIGMA", kind: "design.board", id: "board" });
	const response = {
		item: { id: "5", kind: reference.kind, reference },
		asOf: new Date(0),
		history: [],
		relations: [],
		figma: {
			sections: [
				{
					id: "1:8",
					title: "Rail service",
					notes: [],
					elements: [{ kind: "sticky", id: "1:9", text: "Last train" }],
				},
			],
		},
	} satisfies GetWorkItemResponse;
	expect(partLabel("sticky:1:9", response)).toBe("Last train");
	expect(
		partLabel("sticky:1:9", {
			...response,
			figma: {
				sections: [{ notes: [], elements: [{ kind: "text", id: "1:9", text: "A label" }] }],
			},
		}),
	).toBeNull();
	expect(partLabel("section:1:8", response)).toBe("Rail service");
	expect(partLabel("sticky:1:9", { ...response, figma: undefined })).toBeNull();
	expect(partLabel("passage:Unseen heading", response)).toBeNull();
});

it("only names Outline headings the passage view can open", () => {
	const reference = exampleReference({ provider: "OUTLINE", kind: "docs.document", id: "guide" });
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
	const reference = exampleReference({ provider: "OUTLINE", kind: "docs.document", id: "guide" });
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
