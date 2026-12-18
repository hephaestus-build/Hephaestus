// Runs the built plugin over each map of a REST file of FigJam boards, such as the private journey maps, and prints
// counts and ids only. The file never enters the repository: pass its path.
//   FIGMA_JOURNEY_MAPS=<file.json> [HARNESS_BUILD=<build folder>] node journey-maps.ts
// A map is each section or frame at the top of the page. For each, the preview must not fail, the panel must count
// what the preview sends, and each captured table must have the size of the REST table.
import { readFileSync } from "node:fs";
import path from "node:path";

import type { NodeSpec } from "./src/figma-fake.ts";
import { buildFolder } from "./src/harness-build.ts";
import { countDisagreements, preview, type Counts } from "./src/harness-checks.ts";
import { figmaHost } from "./src/harness-host.ts";
import { restBoard } from "./src/rest-board.ts";

/**
 * Rows × columns of each table below the node that Figma shows, by id. A hidden node or the contents of a hidden
 * section are not shown, so the preview leaves their tables out.
 */
function tablesBelow(node: NodeSpec, into = new Map<string, string>()): Map<string, string> {
	if (node.visible === false) {
		return into;
	}
	if (node.type === "TABLE" && node.cells !== undefined) {
		into.set(node.id, `${node.cells.length} × ${node.cells[0]?.length ?? 0}`);
	}
	if (node.sectionContentsHidden !== true) {
		for (const child of node.children ?? []) {
			tablesBelow(child, into);
		}
	}
	return into;
}

function count(counts: Counts | string): string {
	return typeof counts === "string"
		? counts
		: `${counts.elements} elements, ${counts.hidden} hidden`;
}

/** The line for one map, and its problems. */
async function check(
	board: readonly NodeSpec[],
	map: NodeSpec,
	code: string,
): Promise<{ line: string; problems: string[] }> {
	const host = figmaHost({ board });
	try {
		host.run(code);
		const selected = host.node(map.id);
		const previewed = await preview(host, selected === undefined ? [] : [selected]);
		const problems = countDisagreements(previewed);
		for (const [id, size] of tablesBelow(map)) {
			const captured = previewed.tables.get(id);
			if (captured === undefined) {
				problems.push(`table ${id} is ${size} in REST, and the preview does not send it`);
			} else if (captured !== size) {
				problems.push(`table ${id} is ${size} in REST, ${captured} in the preview`);
			}
		}
		problems.push(
			...[...host.missing].map((member) => `the bundle read ${member}, which the harness lacks`),
		);
		const line = `${map.type}, ${previewed.tables.size} tables: the panel ${count(previewed.summary)}; sent ${count(previewed.preview)}`;
		return { line, problems };
	} catch (error) {
		return { line: map.type, problems: [error instanceof Error ? error.message : String(error)] };
	}
}

async function main(): Promise<number> {
	const file = process.env.FIGMA_JOURNEY_MAPS ?? "";
	if (file === "") {
		console.log(
			"journey maps: checked nothing. Set FIGMA_JOURNEY_MAPS to a REST file (GET /v1/files/:key).",
		);
		return 0;
	}
	const board = restBoard(JSON.parse(readFileSync(file, "utf8")));
	const code = readFileSync(path.join(buildFolder(), "code.js"), "utf8");
	const maps = board.filter((node) => node.type === "SECTION" || node.type === "FRAME");
	let failed = 0;
	for (const [position, map] of maps.entries()) {
		const { line, problems } = await check(board, map, code);
		console.log(`map ${position + 1} (${line}): ${problems.length === 0 ? "ok" : "FAIL"}`);
		for (const problem of problems) {
			console.log(`  ${problem}`);
		}
		failed += problems.length > 0 ? 1 : 0;
	}
	console.log(`journey maps: ${maps.length - failed} of ${maps.length} maps pass.`);
	return failed === 0 ? 0 : 1;
}

process.exitCode = await main();
