/**
 * An oracle independent of the plugin API: Figma's REST API reads the same fixture file, and each recorded capture
 * must agree with it. The REST API gives a FigJam table as its `TABLE_CELL` children, each with `characters` and
 * `absoluteBoundingBox`, and no row or column count (`@figma/rest-api-spec`, `TableNode` and `TableCellNode`).
 */

import { appendFile, readdir, readFile } from "node:fs/promises";
import path from "node:path";

import type { CapturedElement } from "./capture.ts";
import { parseRecording, type Recording } from "./recording.ts";

/** The REST node fields the oracle reads, validated from the response. */
export interface RestNode {
	readonly id: string;
	readonly type: string;
	readonly name: string;
	readonly visible: boolean;
	readonly sectionContentsHidden: boolean;
	readonly characters: string | undefined;
	readonly box:
		| { readonly x: number; readonly y: number; readonly width: number; readonly height: number }
		| undefined;
	readonly connectorStart: string | undefined;
	readonly connectorEnd: string | undefined;
	readonly children: readonly RestNode[];
}

/** The recording fields the oracle reads: where the selection is, and what the plugin captured from it. */
export interface RecordedCapture {
	/**
	 * The id of each selected node. A selected table cell has no id, and the plugin reads it as its whole table, so its
	 * table's id stands for it.
	 */
	readonly roots: readonly string[];
	readonly elements: readonly CapturedElement[];
}

export function recordedCapture(recording: Recording): RecordedCapture {
	const roots = recording.selection.map((node) => ("parentId" in node ? node.parentId : node.id));
	return { roots: [...new Set(roots)], elements: recording.capture.elements };
}

function isRecord(value: unknown): value is Record<string, unknown> {
	return typeof value === "object" && value !== null && !Array.isArray(value);
}

function stringField(value: Record<string, unknown>, key: string): string | undefined {
	const field = value[key];
	return typeof field === "string" ? field : undefined;
}

function endpoint(value: unknown): string | undefined {
	return isRecord(value) ? stringField(value, "endpointNodeId") : undefined;
}

/** One REST node and its subtree, or an error that names the first field that does not match the spec. */
export function parseRestNode(value: unknown, at = "document"): RestNode {
	if (!isRecord(value)) {
		throw new Error(`${at}: not a node`);
	}
	const id = stringField(value, "id");
	const type = stringField(value, "type");
	if (id === undefined || type === undefined) {
		throw new Error(`${at}: a node needs an id and a type`);
	}
	const box = value.absoluteBoundingBox;
	const children = value.children ?? [];
	if (!Array.isArray(children)) {
		throw new Error(`${at} (${id}): children is not a list`);
	}
	return {
		id,
		type,
		name: stringField(value, "name") ?? "",
		visible: value.visible !== false,
		sectionContentsHidden: value.sectionContentsHidden === true,
		characters: stringField(value, "characters"),
		box:
			isRecord(box) &&
			typeof box.x === "number" &&
			typeof box.y === "number" &&
			typeof box.width === "number" &&
			typeof box.height === "number"
				? { x: box.x, y: box.y, width: box.width, height: box.height }
				: undefined,
		connectorStart: endpoint(value.connectorStart),
		connectorEnd: endpoint(value.connectorEnd),
		children: children.map((child: unknown, index) =>
			parseRestNode(child, `${at} (${id})/${index}`),
		),
	};
}

/** The document of each requested node in a `GET /v1/files/:key/nodes` response. A node Figma did not find is null. */
export function parseNodesResponse(value: unknown): ReadonlyMap<string, RestNode | null> {
	if (!isRecord(value) || !isRecord(value.nodes)) {
		throw new Error("The response has no nodes");
	}
	return new Map(
		Object.entries(value.nodes).map(([id, entry]) => [
			id,
			isRecord(entry) ? parseRestNode(entry.document, id) : null,
		]),
	);
}

/** The same line breaks as the capture: every break that Java's `\R` matches becomes `\n`. */
function lines(value: string): string {
	return value.split(/\r\n|[\n\v\f\r\u0085\u2028\u2029]/u).join("\n");
}

interface Placed {
	readonly node: RestNode;
	readonly hidden: boolean;
}

/** Each node below the roots, and whether Figma shows it: a hidden node or the contents of a hidden section do not. */
function placeAll(roots: readonly RestNode[]): ReadonlyMap<string, Placed> {
	const placed = new Map<string, Placed>();
	const walk = (node: RestNode, hidden: boolean) => {
		const self = hidden || !node.visible;
		placed.set(node.id, { node, hidden: self });
		for (const child of node.children) {
			walk(child, self || node.sectionContentsHidden);
		}
	};
	for (const root of roots) {
		walk(root, false);
	}
	return placed;
}

/** Cells of one row or column can sit a fraction of a canvas unit apart. */
const TOLERANCE = 1;

/** Each band of values whose neighbours lie within the tolerance, as its least value, in ascending order. */
function bands(values: readonly number[]): number[] {
	const sorted = [...values];
	sorted.sort((a, b) => a - b);
	const starts: number[] = [];
	let previous = Number.NEGATIVE_INFINITY;
	for (const value of sorted) {
		if (value - previous > TOLERANCE) {
			starts.push(value);
		}
		previous = value;
	}
	return starts;
}

/** The position of the band that holds the value. */
function bandOf(starts: readonly number[], value: number): number {
	return starts.filter((start) => start <= value).length - 1;
}

export interface Grid {
	readonly rows: number;
	readonly columns: number;
	readonly at: ReadonlyMap<string, RestNode>;
}

/**
 * A table's cells by `row/column`, with the row and column counts read from where the cells sit. Null when a cell
 * has no box or the table has no cells.
 */
export function grid(table: RestNode): Grid | null {
	const cells = table.children.filter((child) => child.type === "TABLE_CELL");
	const placed = cells.flatMap((cell) => (cell.box === undefined ? [] : [{ cell, box: cell.box }]));
	if (placed.length !== cells.length || cells.length === 0) {
		return null;
	}
	const rows = bands(placed.map(({ box }) => box.y));
	const columns = bands(placed.map(({ box }) => box.x));
	const at = new Map(
		placed.map(({ cell, box }) => [`${bandOf(rows, box.y)}/${bandOf(columns, box.x)}`, cell]),
	);
	return { rows: rows.length, columns: columns.length, at };
}

const KINDS: Readonly<Record<string, string>> = {
	section: "SECTION",
	table: "TABLE",
	sticky: "STICKY",
	shape: "SHAPE_WITH_TEXT",
	text: "TEXT",
	connector: "CONNECTOR",
};

type Element<K extends CapturedElement["kind"]> = Extract<CapturedElement, { kind: K }>;

function checkCell(element: Element<"cell">, placed: ReadonlyMap<string, Placed>): string[] {
	const table = placed.get(element.parent);
	const cell =
		table === undefined ? undefined : grid(table.node)?.at.get(`${element.row}/${element.column}`);
	if (cell === undefined) {
		return [`${element.id}: REST has no cell at row ${element.row}, column ${element.column}`];
	}
	const text = lines(cell.characters ?? "");
	return text === element.text ? [] : [`${element.id}: REST has ${JSON.stringify(text)}`];
}

function checkTable(element: Element<"table">, node: RestNode): string[] {
	const shape = grid(node);
	if (shape !== null && shape.rows === element.rows && shape.columns === element.columns) {
		return [];
	}
	const rest = shape === null ? "no cells it can place" : `${shape.rows} × ${shape.columns} cells`;
	return [`${element.id}: REST has ${rest}, the capture ${element.rows} × ${element.columns}`];
}

/** An end outside the capture is written as null, so REST may name any node there. */
function checkEnds(
	element: Element<"connector">,
	node: RestNode,
	ids: ReadonlySet<string>,
): string[] {
	const ends = [
		["start", element.from, node.connectorStart],
		["end", element.to, node.connectorEnd],
	] as const;
	return ends.flatMap(([end, captured, rest]) => {
		const expected = rest !== undefined && ids.has(rest) ? rest : null;
		return captured === expected
			? []
			: [
					`${element.id}: its ${end} is ${rest ?? "unattached"} in REST, ${captured ?? "null"} in the capture`,
				];
	});
}

function checkNode(
	element: Exclude<CapturedElement, Element<"cell">>,
	found: Placed,
	ids: ReadonlySet<string>,
): string[] {
	const { node, hidden } = found;
	const problems: string[] = [];
	if (hidden) {
		problems.push(`${element.id}: REST marks it hidden, and the capture has it`);
	}
	if (node.type !== KINDS[element.kind]) {
		problems.push(`${element.id}: a ${element.kind} in the capture is a ${node.type} in REST`);
	}
	switch (element.kind) {
		case "section": {
			return lines(node.name) === element.name
				? problems
				: [...problems, `${element.id}: REST names it ${JSON.stringify(node.name)}`];
		}
		case "table": {
			return [...problems, ...checkTable(element, node)];
		}
		case "connector": {
			problems.push(...checkEnds(element, node, ids));
			break;
		}
		case "sticky":
		case "shape":
		case "text": {
			break;
		}
	}
	const text = lines(node.characters ?? "");
	return text === element.text
		? problems
		: [...problems, `${element.id}: REST has the text ${JSON.stringify(text)}`];
}

function checkElement(
	element: CapturedElement,
	placed: ReadonlyMap<string, Placed>,
	ids: ReadonlySet<string>,
): string[] {
	if (element.kind === "cell") {
		return checkCell(element, placed);
	}
	const found = placed.get(element.id);
	return found === undefined
		? [`${element.id}: REST has no such node below the selection`]
		: checkNode(element, found, ids);
}

/**
 * Each disagreement between a recorded capture and the REST tree of the same selection. The capture must have every
 * shown node of a kind it reads, with REST's text, table size and connector ends, and nothing that REST marks hidden.
 * A recording leaves nothing out by choice, so a missing node is a disagreement.
 */
export function disagreements(
	recording: RecordedCapture,
	rest: ReadonlyMap<string, RestNode | null>,
): string[] {
	const roots = recording.roots.map((id) => rest.get(id) ?? null);
	const missing = recording.roots.filter((_, position) => roots[position] === null);
	if (missing.length > 0) {
		return missing.map((id) => `${id}: REST has no such node in the file`);
	}
	const placed = placeAll(roots.flatMap((root) => (root === null ? [] : [root])));
	const ids = new Set(recording.elements.map((element) => element.id));
	const problems = recording.elements.flatMap((element) => checkElement(element, placed, ids));
	for (const { node, hidden } of placed.values()) {
		if (!hidden && Object.values(KINDS).includes(node.type) && !ids.has(node.id)) {
			problems.push(`${node.id}: REST shows a ${node.type}, and the capture lacks it`);
		}
	}
	return problems;
}

/** Figma's REST API. */
export const FIGMA_API = "https://api.figma.com";

/**
 * The REST tree of each node, from `GET /v1/files/:key/nodes`. The call follows no redirect: fetch would send the
 * custom token header on to the other host. A failure throws a message that names the status and never the body.
 */
export async function fetchNodes(
	api: string,
	fileKey: string,
	ids: readonly string[],
	token: string,
): Promise<ReadonlyMap<string, RestNode | null>> {
	const url = new URL(`/v1/files/${encodeURIComponent(fileKey)}/nodes`, api);
	url.searchParams.set("ids", ids.join(","));
	let response: Response;
	try {
		response = await fetch(url, {
			headers: { "X-Figma-Token": token },
			redirect: "error",
			signal: AbortSignal.timeout(60_000),
		});
	} catch (error) {
		const cause =
			error instanceof Error && error.cause instanceof Error ? `: ${error.cause.message}` : "";
		throw new Error(`The REST API call failed (${String(error)}${cause}).`, { cause: error });
	}
	if (!response.ok) {
		throw new Error(
			`The REST API answered ${response.status} ${response.statusText}. Check that FIGMA_TOKEN is current and has ` +
				"the file_content:read scope, and that FIGMA_FIXTURE_FILE_KEY names the fixture file.",
		);
	}
	return parseNodesResponse(await response.json());
}

const TITLE = "Figma REST oracle";

export interface OracleRun {
	readonly env: Readonly<Record<string, string | undefined>>;
	/** The directory of the recordings. */
	readonly fixtures: string;
	readonly api: string;
	readonly log: (line: string) => void;
}

/**
 * Checks each recording against the REST API, and gives the exit code. A run that checks nothing fails in CI, so that
 * a scheduled run without its secrets or recordings is red. A local run without them exits 0.
 */
export async function runOracle({ env, fixtures, api, log }: OracleRun): Promise<number> {
	const ci = env.GITHUB_ACTIONS === "true";
	const summary = async (text: string) => {
		const file = env.GITHUB_STEP_SUMMARY;
		if (ci && file !== undefined && file !== "") {
			await appendFile(file, `## ${TITLE}\n\n${text}\n`);
		}
	};
	const fail = async (text: string) => {
		log(ci ? `::error title=${TITLE}::${text}` : `${TITLE}: ${text}`);
		await summary(text);
		return ci ? 1 : 0;
	};
	const token = env.FIGMA_TOKEN ?? "";
	const fileKey = env.FIGMA_FIXTURE_FILE_KEY ?? "";
	const missing = [
		token === "" ? "FIGMA_TOKEN" : [],
		fileKey === "" ? "FIGMA_FIXTURE_FILE_KEY" : [],
	].flat();
	if (missing.length > 0) {
		return fail(
			`Checked nothing. Missing: ${missing.join(", ")}. test-fixtures/README.md says how to set them.`,
		);
	}
	const entries = await readdir(fixtures);
	const files = entries.filter((file) => file.endsWith(".json"));
	files.sort();
	if (files.length === 0) {
		return fail("Checked nothing. test-fixtures/ has no recording yet.");
	}
	let recordings: { file: string; capture: RecordedCapture }[];
	let rest: ReadonlyMap<string, RestNode | null>;
	try {
		recordings = await Promise.all(
			files.map(async (file) => {
				const value: unknown = JSON.parse(await readFile(path.join(fixtures, file), "utf8"));
				return { file, capture: recordedCapture(parseRecording(value, file)) };
			}),
		);
		const ids = [...new Set(recordings.flatMap(({ capture }) => capture.roots))];
		rest = await fetchNodes(api, fileKey, ids, token);
	} catch (error) {
		await fail(error instanceof Error ? error.message : String(error));
		return 1;
	}
	const report: string[] = [];
	let failed = 0;
	for (const { file, capture } of recordings) {
		const problems = disagreements(capture, rest);
		report.push(
			`${problems.length === 0 ? "ok" : "FAIL"} ${file}`,
			...problems.map((problem) => `  ${problem}`),
		);
		failed += problems.length > 0 ? 1 : 0;
	}
	const result = `${recordings.length - failed} of ${recordings.length} recordings agree with REST.`;
	for (const line of report) {
		log(line);
	}
	log(`${TITLE}: ${result}`);
	await summary(`${result}\n\n\`\`\`\n${report.join("\n")}\n\`\`\``);
	return failed === 0 ? 0 : 1;
}
