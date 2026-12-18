import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { mkdtempSync, readFileSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { test } from "node:test";

import type { CapturedElement } from "./capture.ts";
import { disagreements, parseNodesResponse } from "./rest-oracle.ts";

/** A REST table cell, as `GET /v1/files/:key/nodes` gives it. */
function cell(id: string, x: number, y: number, characters: string) {
	return {
		id,
		type: "TABLE_CELL",
		name: "",
		characters,
		absoluteBoundingBox: { x, y, width: 100, height: 40 },
	};
}

/** A synthetic section, as the REST API gives it: a 2 × 2 table, two notes, a connector and a hidden note. */
function response() {
	return {
		name: "Fixtures",
		nodes: {
			"1:1": {
				document: {
					id: "1:1",
					type: "SECTION",
					name: "table-in-section",
					sectionContentsHidden: false,
					children: [
						{
							id: "1:2",
							type: "TABLE",
							name: "Table",
							children: [
								cell("1:2a", 0, 0, "North"),
								cell("1:2b", 100, 0, "South"),
								cell("1:2c", 0, 40, "East"),
								cell("1:2d", 100, 40, "West\r\nSide"),
							],
						},
						{ id: "1:3", type: "STICKY", name: "", characters: "On a cell" },
						{ id: "1:4", type: "SHAPE_WITH_TEXT", name: "", characters: "Decision" },
						{
							id: "1:5",
							type: "CONNECTOR",
							name: "",
							characters: "leads to",
							connectorStart: { endpointNodeId: "1:3" },
							connectorEnd: { endpointNodeId: "9:9" },
						},
						{ id: "1:6", type: "STICKY", name: "", visible: false, characters: "Draft" },
						{
							id: "1:7",
							type: "SECTION",
							name: "Hidden",
							sectionContentsHidden: true,
							children: [{ id: "1:8", type: "STICKY", name: "", characters: "Hidden one" }],
						},
					],
				},
			},
		},
	};
}

/** What the plugin captures from that section. */
function captured(): CapturedElement[] {
	return [
		{ id: "1:1", kind: "section", parent: null, name: "table-in-section" },
		{
			id: "1:2",
			kind: "table",
			parent: "1:1",
			rows: 2,
			columns: 2,
			headerRow: true,
			headerColumn: false,
		},
		{ id: "1:2/0/0", kind: "cell", parent: "1:2", row: 0, column: 0, text: "North" },
		{ id: "1:2/0/1", kind: "cell", parent: "1:2", row: 0, column: 1, text: "South" },
		{ id: "1:2/1/0", kind: "cell", parent: "1:2", row: 1, column: 0, text: "East" },
		{ id: "1:2/1/1", kind: "cell", parent: "1:2", row: 1, column: 1, text: "West\nSide" },
		{ id: "1:3", kind: "sticky", parent: "1:1", text: "On a cell", cell: "1:2/1/1" },
		{ id: "1:4", kind: "shape", parent: "1:1", text: "Decision" },
		{ id: "1:5", kind: "connector", parent: "1:1", text: "leads to", from: "1:3", to: null },
		{ id: "1:7", kind: "section", parent: "1:1", name: "Hidden" },
	];
}

function check(elements: CapturedElement[], rest: unknown = response()) {
	return disagreements({ roots: ["1:1"], elements }, parseNodesResponse(rest));
}

await test("a capture that agrees with the REST tree has no disagreement", () => {
	assert.deepEqual(check(captured()), []);
});

await test("the oracle finds a wrong table size, a wrong cell text and a wrong note text", () => {
	const elements = captured().map((element): CapturedElement => {
		if (element.kind === "table") {
			return { ...element, rows: 3 };
		}
		if (element.kind === "cell" && element.id === "1:2/0/1") {
			return { ...element, text: "" };
		}
		return element.kind === "sticky" ? { ...element, text: "On a cel" } : element;
	});
	assert.deepEqual(check(elements), [
		"1:2: REST has 2 × 2 cells, the capture 3 × 2",
		'1:2/0/1: REST has "South"',
		'1:3: REST has the text "On a cell"',
	]);
});

await test("the oracle finds a connector end that the capture got wrong", () => {
	const elements = captured().map((element) =>
		element.kind === "connector" ? { ...element, from: null, to: "1:4" } : element,
	);
	assert.deepEqual(check(elements), [
		"1:5: its start is 1:3 in REST, null in the capture",
		"1:5: its end is 9:9 in REST, 1:4 in the capture",
	]);
});

await test("the oracle finds a hidden node in the capture and a shown node missing from it", () => {
	const elements: CapturedElement[] = [
		...captured().filter((element) => element.id !== "1:4"),
		{ id: "1:6", kind: "sticky", parent: "1:1", text: "Draft" },
		{ id: "1:8", kind: "sticky", parent: "1:7", text: "Hidden one" },
	];
	assert.deepEqual(check(elements), [
		"1:6: REST marks it hidden, and the capture has it",
		"1:8: REST marks it hidden, and the capture has it",
		"1:4: REST shows a SHAPE_WITH_TEXT, and the capture lacks it",
	]);
});

await test("the oracle reports a selected node that the file no longer has", () => {
	const rest = { nodes: { "1:1": null } };
	assert.deepEqual(check(captured(), rest), ["1:1: REST has no such node in the file"]);
});

await test("a response that does not match the REST spec is refused with the field that fails", () => {
	assert.throws(() => parseNodesResponse({}), { message: "The response has no nodes" });
	assert.throws(() => parseNodesResponse({ nodes: { "1:1": { document: { id: "1:1" } } } }), {
		message: "1:1: a node needs an id and a type",
	});
	assert.throws(
		() =>
			parseNodesResponse({
				nodes: { "1:1": { document: { id: "1:1", type: "SECTION", children: {} } } },
			}),
		{ message: "1:1 (1:1): children is not a list" },
	);
});

await test("without its secrets, the oracle checks nothing and says so in the job summary", () => {
	const summary = path.join(mkdtempSync(path.join(tmpdir(), "figma-oracle-")), "summary.md");
	const output = execFileSync(
		process.execPath,
		[path.join(import.meta.dirname, "../rest-oracle.ts")],
		{
			env: { PATH: process.env.PATH, GITHUB_ACTIONS: "true", GITHUB_STEP_SUMMARY: summary },
			encoding: "utf8",
		},
	);
	assert.match(
		output,
		/^::warning title=Figma REST oracle::Checked nothing\. Missing: FIGMA_TOKEN, FIGMA_FIXTURE_FILE_KEY\./mu,
	);
	assert.match(readFileSync(summary, "utf8"), /Checked nothing\. Missing: FIGMA_TOKEN/u);
});
