// Checks each recording in test-fixtures/ against Figma's REST API for the same fixture file (src/rest-oracle.ts).
// FIGMA_TOKEN is a personal access token with the file_content:read scope; FIGMA_FIXTURE_FILE_KEY names the fixture
// file. Without them, or without a recording, it says so and checks nothing: a skip is never a silent pass.
import { appendFile, readdir, readFile } from "node:fs/promises";
import path from "node:path";

import type { CapturedElement } from "./src/capture.ts";
import { disagreements, parseNodesResponse, type RecordedCapture } from "./src/rest-oracle.ts";

const TITLE = "Figma REST oracle";
const FIXTURES = path.join(import.meta.dirname, "test-fixtures");

/** Says why nothing was checked: on the console, and in CI as a warning and in the job summary. */
async function skip(reason: string): Promise<void> {
	console.log(`${TITLE}: checked nothing. ${reason}`);
	if (process.env.GITHUB_ACTIONS === "true") {
		console.log(`::warning title=${TITLE}::Checked nothing. ${reason}`);
		const summary = process.env.GITHUB_STEP_SUMMARY;
		if (summary !== undefined) {
			await appendFile(summary, `## ${TITLE}\n\nChecked nothing. ${reason}\n`);
		}
	}
}

function isRecord(value: unknown): value is Record<string, unknown> {
	return typeof value === "object" && value !== null && !Array.isArray(value);
}

/** The selection's node ids and the captured elements of one recording. A selected cell stands for its table. */
function recordedCapture(file: string, value: unknown): RecordedCapture {
	if (!isRecord(value) || !Array.isArray(value.selection) || !isRecord(value.capture)) {
		throw new Error(`${file}: not a recording`);
	}
	const roots = value.selection.map((node: unknown, position) => {
		const id = isRecord(node) ? (node.id ?? node.parentId) : undefined;
		if (typeof id !== "string") {
			throw new Error(`${file}: selection ${position} has no id and no parentId`);
		}
		return id;
	});
	const { elements } = value.capture;
	if (!Array.isArray(elements) || !elements.every((element) => isRecord(element))) {
		throw new Error(`${file}: the capture has no elements`);
	}
	// The plugin wrote these elements, and the oracle compares each field it reads with REST.
	const typed: CapturedElement[] = elements.filter(
		(element): element is CapturedElement & Record<string, unknown> =>
			typeof element.id === "string" && typeof element.kind === "string",
	);
	if (typed.length !== elements.length) {
		throw new Error(`${file}: an element has no id or kind`);
	}
	return { roots: [...new Set(roots)], elements: typed };
}

async function main(): Promise<number> {
	const token = process.env.FIGMA_TOKEN ?? "";
	const fileKey = process.env.FIGMA_FIXTURE_FILE_KEY ?? "";
	const missing = [
		token === "" ? "FIGMA_TOKEN" : [],
		fileKey === "" ? "FIGMA_FIXTURE_FILE_KEY" : [],
	].flat();
	if (missing.length > 0) {
		await skip(`Missing: ${missing.join(", ")}. test-fixtures/README.md says how to set them.`);
		return 0;
	}
	const entries = await readdir(FIXTURES);
	const files = entries.filter((file) => file.endsWith(".json"));
	files.sort();
	if (files.length === 0) {
		await skip("test-fixtures/ has no recording yet.");
		return 0;
	}
	const recordings = await Promise.all(
		files.map(async (file) => {
			const value: unknown = JSON.parse(await readFile(path.join(FIXTURES, file), "utf8"));
			return { file, recording: recordedCapture(file, value) };
		}),
	);
	const ids = [...new Set(recordings.flatMap(({ recording }) => recording.roots))];
	const url = new URL(`https://api.figma.com/v1/files/${encodeURIComponent(fileKey)}/nodes`);
	url.searchParams.set("ids", ids.join(","));
	const response = await fetch(url, { headers: { "X-Figma-Token": token } });
	if (!response.ok) {
		console.error(`${TITLE}: the REST API answered ${response.status} ${response.statusText}.`);
		return 1;
	}
	const rest = parseNodesResponse(await response.json());
	let failed = 0;
	for (const { file, recording } of recordings) {
		const problems = disagreements(recording, rest);
		console.log(`${problems.length === 0 ? "ok" : "FAIL"} ${file}`);
		for (const problem of problems) {
			console.log(`  ${problem}`);
		}
		failed += problems.length > 0 ? 1 : 0;
	}
	console.log(
		`${TITLE}: ${recordings.length - failed} of ${recordings.length} recordings agree with REST.`,
	);
	return failed === 0 ? 0 : 1;
}

process.exitCode = await main();
