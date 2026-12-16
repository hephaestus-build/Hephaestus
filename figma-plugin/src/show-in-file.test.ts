import assert from "node:assert/strict";
import { test } from "node:test";

import { createShowInFile, isVisibleOnPage } from "./show-in-file.ts";

await test("Hide section keeps the section selectable and hides even nested visible children", async () => {
	const page = { id: "page", removed: false, parent: null };
	const section = {
		id: "section",
		removed: false,
		visible: true,
		sectionContentsHidden: true,
		parent: page,
	};
	const group = { id: "group", removed: false, visible: true, parent: section };
	const note = { id: "note", removed: false, visible: true, parent: group };
	const visits: string[][] = [];
	const show = createShowInFile(
		async (id) => (id === note.id ? note : section),
		(node) => isVisibleOnPage(node, page.id),
		(nodes) => {
			visits.push(nodes.map(({ id }) => id));
		},
	);
	assert.equal(await show(["note"]), "missing");
	assert.deepEqual(visits, []);
	assert.equal(await show(["section", "note"]), "partial");
	assert.deepEqual(visits, [["section"]]);
	section.sectionContentsHidden = false;
	assert.equal(await show(["note"]), "shown");
	assert.equal(isVisibleOnPage(note, "another page"), false);
	group.visible = false;
	assert.equal(isVisibleOnPage(note, page.id), false);
});

await test("only available nodes move the selection and viewport", async () => {
	const visits: string[][] = [];
	const show = createShowInFile(
		async (id) => (id === "gone" ? null : id),
		(id) => id !== "hidden",
		(nodes) => {
			visits.push(nodes);
		},
	);
	assert.equal(await show(["a", "b"]), "shown");
	assert.equal(await show(["gone", "b", "hidden"]), "partial");
	assert.equal(await show(["gone", "hidden"]), "missing");
	assert.deepEqual(visits, [["a", "b"], ["b"]]);
});

await test("a slower lookup cannot override the next choice, even if Figma refuses it", async () => {
	const show = createShowInFile(
		async (id) => id,
		() => true,
		() => {
			throw new Error("Page changed");
		},
	);
	const first = show(["first"]);
	assert.equal(await show(["second"]), "failed");
	assert.equal(await first, "cancelled");
});
