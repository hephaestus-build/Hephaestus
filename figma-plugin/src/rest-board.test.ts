import assert from "node:assert/strict";
import { test } from "node:test";

import { figmaNode } from "./figma-fake.ts";
import { restBoard, restNode } from "./rest-board.ts";

const box = (x: number, y: number, width = 100, height = 40) => ({ x, y, width, height });
const cell = (id: string, x: number, y: number, characters: string) => ({
	id,
	type: "TABLE_CELL",
	characters,
	absoluteBoundingBox: box(x, y),
});

/** A synthetic map, as `GET /v1/files/:key` gives it: a section with a 2 × 2 table, a note, a connector and a group. */
function file() {
	return {
		document: {
			children: [
				{
					id: "0:1",
					type: "CANVAS",
					children: [
						{
							id: "1:1",
							type: "SECTION",
							name: "Map",
							sectionContentsHidden: false,
							absoluteBoundingBox: box(0, 0, 600, 400),
							children: [
								{
									id: "1:2",
									type: "TABLE",
									absoluteBoundingBox: box(10, 20, 200, 80),
									children: [
										cell("1:2a", 110.5, 20, "South"),
										cell("1:2b", 10, 20, "North"),
										cell("1:2c", 10, 60, "East"),
										cell("1:2d", 110.49999, 60, "West"),
									],
								},
								{
									id: "1:3",
									type: "STICKY",
									characters: "On a cell",
									absoluteBoundingBox: box(120, 70, 20, 20),
								},
								{
									id: "1:4",
									type: "CONNECTOR",
									characters: "",
									connectorStart: { endpointNodeId: "1:3", magnet: "AUTO" },
									connectorEnd: { position: { x: 1, y: 2 } },
								},
								{ id: "1:5", type: "GROUP", children: [{ id: "1:6", type: "VECTOR" }] },
							],
						},
					],
				},
			],
		},
	};
}

await test("a REST board becomes harness nodes that keep the table grid, the texts and the connector ends", () => {
	const [section] = restBoard(file());
	assert.ok(section);
	const [table, sticky, connector, group] = section.children ?? [];
	assert.deepEqual(table?.cells, [
		[
			{ text: "North", width: 100, height: 40 },
			{ text: "South", width: 100, height: 40 },
		],
		[
			{ text: "East", width: 100, height: 40 },
			{ text: "West", width: 100, height: 40 },
		],
	]);
	assert.deepEqual(table.absoluteTransform, [
		[1, 0, 10],
		[0, 1, 20],
	]);
	assert.equal(sticky?.text, "On a cell");
	assert.deepEqual(connector?.connectorStart, { endpointNodeId: "1:3" });
	assert.deepEqual(connector.connectorEnd, { position: { x: 1, y: 2 } });
	assert.deepEqual(
		group?.children?.map(({ type }) => type),
		["VECTOR"],
	);
	// The fakes accept every node, so the harness can run the plugin over it.
	assert.equal(figmaNode(section).id, "1:1");
});

function restTable(children: unknown[]) {
	return { id: "1:2", type: "TABLE", children };
}

await test("a table whose cells form no full grid is refused", () => {
	assert.throws(() => restNode(restTable([cell("a", 0, 0, ""), cell("b", 100, 40, "")])), {
		message: "Table 1:2: the grid has a hole",
	});
	assert.throws(() => restNode(restTable([cell("a", 0, 0, ""), cell("b", 0.5, 0, "")])), {
		message: "Table 1:2: two cells share a place",
	});
	assert.throws(() => restNode(restTable([{ id: "a", type: "TABLE_CELL" }])), {
		message: "Table 1:2: a cell has no box",
	});
	assert.throws(() => restNode(restTable([{ id: "a" }])), {
		message: "table (1:2)/0: a node needs an id and a type",
	});
	assert.throws(() => restNode(restTable([{ id: "a", type: "TABLE_CELL", children: {} }])), {
		message: "table (1:2)/0 (a): children is not a list",
	});
	assert.throws(() => restBoard({ document: { children: [] } }), {
		message: "The file needs exactly one page",
	});
});
