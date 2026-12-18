import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { once } from "node:events";
import { mkdtempSync, readFileSync, writeFileSync } from "node:fs";
import { createServer, type IncomingMessage, type ServerResponse } from "node:http";
import { tmpdir } from "node:os";
import path from "node:path";
import { test } from "node:test";

import type { CapturedElement } from "./capture.ts";
import { parseRecording, RECORDING_FORMAT } from "./recording.ts";
import {
	disagreements,
	fetchNodes,
	parseNodesResponse,
	recordedCapture,
	runOracle,
} from "./rest-oracle.ts";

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

/** The response with a change to each node whose id it names. */
function changed(changes: Record<string, Record<string, unknown>>) {
	const visit = (node: Record<string, unknown>): Record<string, unknown> => ({
		...node,
		...(typeof node.id === "string" ? changes[node.id] : {}),
		...(Array.isArray(node.children)
			? { children: node.children.map((child: Record<string, unknown>) => visit(child)) }
			: {}),
	});
	return { nodes: { "1:1": { document: visit(response().nodes["1:1"].document) } } };
}

/** A recording of the section, in the recording format. */
function recording(
	capture: { elements?: unknown[] } = {},
	selection: unknown[] = [{ id: "1:1", type: "SECTION" }],
) {
	return {
		format: RECORDING_FORMAT,
		editorType: "figjam",
		selection,
		surfaces: { SECTION: { members: ["id", "type"], reads: { id: "string", type: "string" } } },
		errors: {},
		capture: {
			normalizer: "figma-selection/1",
			elements: capture.elements ?? captured(),
			limitations: [{ code: "HIDDEN", count: 2, nodeTypes: { STICKY: 2 } }],
		},
	};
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
	const columns = captured().map((element) =>
		element.kind === "table" ? { ...element, columns: 1 } : element,
	);
	assert.deepEqual(check(columns), ["1:2: REST has 2 × 2 cells, the capture 2 × 1"]);
});

await test("the oracle finds a wrong section name, shape text and text node text", () => {
	const elements = captured().map((element): CapturedElement => {
		if (element.kind === "section" && element.id === "1:1") {
			return { ...element, name: "table in section" };
		}
		return element.kind === "shape" ? { ...element, text: "decision" } : element;
	});
	assert.deepEqual(check(elements), [
		'1:1: REST names it "table-in-section"',
		'1:4: REST has the text "Decision"',
	]);
	const text = captured().map((element) =>
		element.kind === "shape" ? { ...element, kind: "text" as const, text: "Decisions" } : element,
	);
	assert.deepEqual(check(text, changed({ "1:4": { type: "TEXT" } })), [
		'1:4: REST has the text "Decision"',
	]);
});

await test("the oracle finds a node whose type differs from its kind", () => {
	assert.deepEqual(check(captured(), changed({ "1:4": { type: "STICKY" } })), [
		"1:4: a shape in the capture is a STICKY in REST",
	]);
});

await test("the oracle finds a table that REST cannot place and a cell that REST lacks", () => {
	const unplaced = changed({ "1:2a": { absoluteBoundingBox: null } });
	assert.deepEqual(check(captured(), unplaced), [
		"1:2: REST has no cells it can place, the capture 2 × 2",
		"1:2/0/0: REST has no cell at row 0, column 0",
		"1:2/0/1: REST has no cell at row 0, column 1",
		"1:2/1/0: REST has no cell at row 1, column 0",
		"1:2/1/1: REST has no cell at row 1, column 1",
	]);
	const elements: CapturedElement[] = [
		...captured(),
		{ id: "1:2/2/0", kind: "cell", parent: "1:2", row: 2, column: 0, text: "" },
	];
	assert.deepEqual(check(elements), ["1:2/2/0: REST has no cell at row 2, column 0"]);
});

function box(x: number, y: number) {
	return { absoluteBoundingBox: { x, y, width: 100, height: 40 } };
}

await test("cells a fraction of a canvas unit apart sit in one column", () => {
	const rest = changed({
		"1:2a": box(100.5, 0),
		"1:2b": box(200, 0),
		"1:2c": box(100.49999, 40),
		"1:2d": box(200, 40),
	});
	assert.deepEqual(check(captured(), rest), []);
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

await test("a node in a hidden group is hidden too", () => {
	const rest = changed({ "1:7": { type: "GROUP", visible: false, sectionContentsHidden: false } });
	const elements: CapturedElement[] = [
		...captured().filter((element) => element.id !== "1:7"),
		{ id: "1:8", kind: "sticky", parent: "1:1", text: "Hidden one" },
	];
	assert.deepEqual(check(elements, rest), ["1:8: REST marks it hidden, and the capture has it"]);
});

await test("the oracle reports a selected node that the file no longer has", () => {
	const rest = { nodes: { "1:1": null } };
	assert.deepEqual(check(captured(), rest), ["1:1: REST has no such node in the file"]);
});

await test("a selected cell stands for its whole table", () => {
	const table = { document: response().nodes["1:1"].document.children[0] };
	const rest = parseNodesResponse({ nodes: { "1:2": table } });
	const selectedCell = { type: "TABLE_CELL", parentId: "1:2", rowIndex: 1, columnIndex: 1 };
	const whole = captured()
		.filter((element) => element.id.startsWith("1:2"))
		.map((element) => (element.kind === "table" ? { ...element, parent: null } : element));
	const selected = recordedCapture(parseRecording(recording({ elements: whole }, [selectedCell])));
	assert.deepEqual(selected.roots, ["1:2"]);
	assert.deepEqual(disagreements(selected, rest), []);
	const empty = recordedCapture(parseRecording(recording({ elements: [] }, [selectedCell])));
	assert.deepEqual(disagreements(empty, rest), [
		"1:2: REST shows a TABLE, and the capture lacks it",
	]);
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

await test("a recording that does not match the format is refused with the field that fails", () => {
	assert.equal(parseRecording(recording()).capture.elements.length, captured().length);
	const refusals: [unknown, string][] = [
		[
			{ ...recording(), format: "hephaestus-figma-recording/0" },
			"recording.format: not hephaestus-figma-recording/1",
		],
		[{ ...recording(), editorType: "figma" }, "recording.editorType: not figjam"],
		[{ ...recording(), note: "" }, "recording.note: not part of the format"],
		[recording({}, []), "recording.selection: empty"],
		[
			recording({}, [{ id: "1:1", type: "SECTION", pluginData: {} }]),
			"recording.selection[0].pluginData: not part of the format",
		],
		[
			recording({}, [{ type: "TABLE_CELL", parentId: "1:2", rowIndex: -1, columnIndex: 0 }]),
			"recording.selection[0].rowIndex: not a count or an index",
		],
		[
			recording({
				elements: [
					{
						id: "1:2",
						kind: "table",
						parent: null,
						columns: 2,
						headerRow: true,
						headerColumn: false,
					},
				],
			}),
			"recording.capture.elements[0].rows: not a number",
		],
		[
			recording({ elements: [{ id: "1:9", kind: "image", parent: null }] }),
			"recording.capture.elements[0].kind: not a kind that the capture writes",
		],
	];
	for (const [value, message] of refusals) {
		assert.throws(() => parseRecording(value), { message });
	}
});

/** A local HTTP server that answers each request with `answer`, and the requests it saw. */
async function server(answer: (request: IncomingMessage, reply: ServerResponse) => void) {
	const requests: IncomingMessage[] = [];
	const http = createServer((request, reply) => {
		requests.push(request);
		answer(request, reply);
	});
	http.listen(0, "127.0.0.1");
	await once(http, "listening");
	const address = http.address();
	if (address === null || typeof address === "string") {
		throw new Error("The test server has no port");
	}
	return {
		url: `http://127.0.0.1:${address.port}`,
		requests,
		close: async () => {
			http.close();
			await once(http, "close");
		},
	};
}

await test("the REST call follows no redirect, so the token never reaches another host", async () => {
	const other = await server((_, reply) => {
		reply.end("{}");
	});
	const figma = await server((_, reply) => {
		reply.writeHead(302, { location: `${other.url}/v1/files/key/nodes` }).end();
	});
	try {
		await assert.rejects(fetchNodes(figma.url, "key", ["1:1"], "secret"), {
			message: /^The REST API call failed \(.*redirect/u,
		});
		assert.equal(figma.requests[0]?.headers["x-figma-token"], "secret");
		assert.equal(other.requests.length, 0);
	} finally {
		await Promise.all([figma.close(), other.close()]);
	}
});

await test("a refused REST call names the status and what to check, and not the body", async () => {
	const figma = await server((_, reply) => {
		reply.writeHead(403, "Forbidden").end('{"err":"Invalid token","secret":"body"}');
	});
	try {
		await assert.rejects(fetchNodes(figma.url, "key", ["1:1"], "secret"), (error: Error) => {
			assert.match(error.message, /^The REST API answered 403 Forbidden\. .*file_content:read/u);
			assert.doesNotMatch(error.message, /body/u);
			return true;
		});
	} finally {
		await figma.close();
	}
});

function scratch(): string {
	return mkdtempSync(path.join(tmpdir(), "figma-oracle-"));
}

async function run(env: Record<string, string>, fixtures: string, api = "http://127.0.0.1:9") {
	const lines: string[] = [];
	const summary = path.join(scratch(), "summary.md");
	writeFileSync(summary, "");
	const code = await runOracle({
		env: { GITHUB_STEP_SUMMARY: summary, ...env },
		fixtures,
		api,
		log: (line) => {
			lines.push(line);
		},
	});
	return { code, output: lines.join("\n"), summary: readFileSync(summary, "utf8") };
}

const SECRETS = { FIGMA_TOKEN: "secret", FIGMA_FIXTURE_FILE_KEY: "key" };

await test("a run that checks nothing fails in CI and passes locally, and says why", async () => {
	const empty = scratch();
	const ci = await run({ GITHUB_ACTIONS: "true" }, empty);
	assert.equal(ci.code, 1);
	assert.match(
		ci.output,
		/^::error title=Figma REST oracle::Checked nothing\. Missing: FIGMA_TOKEN, FIGMA_FIXTURE_FILE_KEY\./u,
	);
	assert.match(ci.summary, /Checked nothing\. Missing: FIGMA_TOKEN/u);
	const local = await run({}, empty);
	assert.equal(local.code, 0);
	assert.equal(local.summary, "");
	const unrecorded = await run({ ...SECRETS, GITHUB_ACTIONS: "true" }, empty);
	assert.equal(unrecorded.code, 1);
	assert.match(unrecorded.output, /no recording yet/u);
});

await test("a run checks each recording against the REST API and reports in the job summary", async () => {
	const fixtures = scratch();
	writeFileSync(path.join(fixtures, "table-in-section.json"), JSON.stringify(recording()));
	let body: unknown = response();
	const figma = await server((request, answer) => {
		assert.equal(request.url, "/v1/files/key/nodes?ids=1%3A1");
		answer.end(JSON.stringify(body));
	});
	try {
		const agreed = await run({ ...SECRETS, GITHUB_ACTIONS: "true" }, fixtures, figma.url);
		assert.equal(agreed.code, 0);
		assert.match(agreed.summary, /1 of 1 recordings agree with REST\./u);
		body = changed({ "1:4": { characters: "Choice" } });
		const differed = await run({ ...SECRETS, GITHUB_ACTIONS: "true" }, fixtures, figma.url);
		assert.equal(differed.code, 1);
		assert.match(
			differed.summary,
			/FAIL table-in-section\.json\n {2}1:4: REST has the text "Choice"/u,
		);
	} finally {
		await figma.close();
	}
	writeFileSync(
		path.join(fixtures, "table-in-section.json"),
		JSON.stringify({ ...recording(), format: "x" }),
	);
	const malformed = await run({ ...SECRETS, GITHUB_ACTIONS: "true" }, fixtures);
	assert.equal(malformed.code, 1);
	assert.match(
		malformed.output,
		/^::error title=Figma REST oracle::table-in-section\.json\.format: not /u,
	);
});

await test("the command runs the oracle with the process environment", () => {
	const summary = path.join(scratch(), "summary.md");
	const result = spawnSync(
		process.execPath,
		[path.join(import.meta.dirname, "../rest-oracle.ts")],
		{
			env: { PATH: process.env.PATH, GITHUB_ACTIONS: "true", GITHUB_STEP_SUMMARY: summary },
			encoding: "utf8",
		},
	);
	assert.equal(result.status, 1);
	assert.match(
		result.stdout,
		/^::error title=Figma REST oracle::Checked nothing\. Missing: FIGMA_TOKEN/mu,
	);
});
