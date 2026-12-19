import assert from "node:assert/strict";
import { test } from "node:test";

import { captureSelection } from "./capture.ts";
import { figmaNode } from "./figma-fake.ts";

const UNBOUND = { message: "in cellAt: Expected node, got undefined" };

function table() {
	return figmaNode({
		id: "1:2",
		type: "TABLE",
		cells: [
			["A", { text: "B", width: 100, height: 40 }],
			["C", "D"],
		],
	});
}

await test("a method taken off its node throws Figma's error, and runs on its node", () => {
	const node = table();
	const { cellAt } = node;
	assert.ok(cellAt);
	assert.throws(() => cellAt(0, 0), UNBOUND);
	assert.throws(() => cellAt.call(table(), 0, 0), /Expected node/u);
	assert.equal(node.cellAt?.(0, 1).text.characters, "B");
	const { getPluginDataKeys } = node;
	assert.throws(() => getPluginDataKeys(), /in getPluginDataKeys: Expected node/u);
});

await test("a table gives its cells only through cellAt, and refuses a cell out of range", () => {
	const node = table();
	assert.equal(node.children, undefined);
	assert.equal(node.numRows, 2);
	assert.equal(node.numColumns, 2);
	assert.throws(() => node.cellAt?.(2, 0), { message: "in cellAt: no cell at row 2, column 0" });
	assert.throws(() => node.cellAt?.(0, -1), /no cell/u);
	assert.throws(() => node.cellAt?.(0.5, 0), /no cell/u);
});

await test("a table cell has no id, no visibility and no plugin-data or relaunch methods", () => {
	const node = table();
	const cell = node.cellAt?.(0, 1);
	assert.ok(cell);
	assert.deepEqual(
		{ type: cell.type, row: cell.rowIndex, column: cell.columnIndex, width: cell.width },
		{ type: "TABLE_CELL", row: 0, column: 1, width: 100 },
	);
	assert.equal(cell.parent, node);
	for (const member of [
		"id",
		"visible",
		"getPluginData",
		"getSharedPluginData",
		"setRelaunchData",
		"getRelaunchData",
	]) {
		assert.equal(member in cell, false, member);
	}
	assert.notEqual(node.cellAt?.(0, 1), cell);
});

await test("a node is read-only, and its children know their parent", () => {
	const section = figmaNode({
		id: "1:1",
		type: "SECTION",
		children: [{ id: "1:3", type: "STICKY", text: "Note" }],
	});
	assert.throws(() => {
		Object.assign(section, { name: "Renamed" });
	}, TypeError);
	const sticky = section.children?.[0];
	assert.ok(sticky);
	assert.equal(sticky.parent, section);
	assert.equal(sticky.text?.characters, "Note");
	assert.equal(section.sectionContentsHidden, false);
	assert.equal(section.parent, null);
});

await test("a getter that dynamic-page makes write-only throws", () => {
	const instance = figmaNode({ id: "1:4", type: "INSTANCE" });
	assert.throws(() => Reflect.get(instance, "mainComponent"), /dynamic-page/u);
	const component = figmaNode({ id: "1:5", type: "COMPONENT" });
	assert.throws(() => Reflect.get(component, "instances"), /dynamic-page/u);
});

await test("a removed node gives its id and removed flag, and throws on every other member", () => {
	const sticky = figmaNode({ id: "1:6", type: "STICKY", text: "Gone", removed: true });
	assert.equal(sticky.id, "1:6");
	assert.equal(sticky.removed, true);
	assert.throws(() => sticky.text, { message: 'The node with id "1:6" does not exist' });
});

await test("the fake refuses a member that Figma never gives a node of that type", () => {
	assert.throws(() => figmaNode({ id: "1:7", type: "STICKY", cells: [["x"]] }), /no cells/u);
	assert.throws(() => figmaNode({ id: "1:8", type: "TABLE", children: [] }), /no children/u);
	assert.throws(() => figmaNode({ id: "1:9", type: "CONNECTOR", fills: [] }), /no fills/u);
	assert.throws(
		() => figmaNode({ id: "1:10", type: "TABLE", cells: [["a"], ["b", "c"]] }),
		/same/u,
	);
});

await test("plugin data and relaunch data stay on their node", () => {
	const sticky = figmaNode({ id: "1:11", type: "STICKY", pluginData: { key: "value" } });
	assert.equal(sticky.getPluginData("key"), "value");
	assert.deepEqual(sticky.getPluginDataKeys(), ["key"]);
	sticky.setSharedPluginData("hephaestus", "source", "shared");
	assert.equal(sticky.getSharedPluginData("hephaestus", "source"), "shared");
	assert.equal(sticky.getSharedPluginData("another", "source"), "");
	sticky.setSharedPluginData("hephaestus", "source", "");
	assert.equal(sticky.getSharedPluginData("hephaestus", "source"), "");
	sticky.setRelaunchData({ review: "" });
	assert.deepEqual(sticky.getRelaunchData(), { review: "" });
});

await test("the capture reads a fake as it reads a Figma node, and calls cellAt on its table", () => {
	// Before #6834, the capture took `cellAt` off the table to measure its cells, and FigJam threw
	// "in cellAt: Expected node, got undefined" on every table. A plain object literal did not.
	const document = captureSelection([
		figmaNode({
			id: "1:2",
			type: "TABLE",
			absoluteBoundingBox: { x: 0, y: 0, width: 200, height: 80 },
			cells: [
				[
					{ text: "A", width: 100, height: 40 },
					{ text: "B", width: 100, height: 40 },
				],
				[
					{ text: "C", width: 100, height: 40 },
					{ text: "D", width: 100, height: 40 },
				],
			],
		}),
		figmaNode({
			id: "1:3",
			type: "STICKY",
			text: "On D",
			absoluteBoundingBox: { x: 140, y: 50, width: 20, height: 20 },
		}),
	]);
	assert.deepEqual(
		document.elements.map((element) => ("cell" in element ? element.cell : element.id)),
		["1:2", "1:2/0/0", "1:2/0/1", "1:2/1/0", "1:2/1/1", "1:2/1/1"],
	);
});
