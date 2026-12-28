import assert from "node:assert/strict";
import { mkdirSync, mkdtempSync, realpathSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { test } from "node:test";

import {
	declaredRoots,
	refusedContextRead,
} from "../../../main/resources/agent/pi-declared-sources.ts";
import { folderCitationIndex } from "../../../main/resources/agent/pi-folder-index.ts";
import { normalizeCitation } from "../../../main/resources/agent/pi-result-normalize.ts";
import { parseCandidate } from "../../../main/resources/agent/work/practice-scripts/lib/core/contract.ts";
import { z } from "../../../main/resources/agent/work/practice-scripts/lib/core/practice-script.ts";
import { PRACTICES_DIR } from "./golden-review-workspace.ts";
import {
	field,
	readJsonFile,
	runRunner,
	stagePractices,
	stagedRequest,
} from "./program-host-runner.ts";
import { recordCapture } from "./record-capture.ts";

const cases = [
	["document", "document.md"],
	["thread", "conversation_thread.json"],
	["board", "snapshot/main.txt"],
] as const;

for (const [name, record] of cases) {
	void test(`a script reads and cites a captured ${name} with the task's context root`, async (t) => {
		const cwd = realpathSync(mkdtempSync(path.join(tmpdir(), "captured-records-")));
		t.after(() => rmSync(cwd, { recursive: true, force: true }));
		const { contents, manifest, texts } = recordCapture(name);
		const { sourceFileSources, citationCapabilities } = folderCitationIndex(manifest);
		const proof = texts.find((text) => text.path === `context/${record}`);
		assert.ok(proof);
		const scope = {
			fileKinds: sourceFileSources,
			readable: new Set([proof.source]),
			contextRoot: "context",
			repositoryRoot: "repos/primary",
		};
		assert.ok(declaredRoots(scope).includes(proof.stagedPath));
		assert.equal(refusedContextRead("grep", proof.stagedPath, cwd, scope), undefined);
		assert.notEqual(
			refusedContextRead("grep", proof.stagedPath, cwd, { ...scope, readable: new Set() }),
			undefined,
		);
		const files = [
			record,
			...[...sourceFileSources.keys()]
				.map((file) => path.posix.relative("inputs/context", file))
				.filter((file) => file !== record),
		];
		const read =
			name === "board"
				? `
			const board = team(ctx);
			const [note] = await board.elements();
			await ctx.evidence.record("supporting/research.txt");
			const citation = await board.cite(note);`
				: `
			for (const file of ${JSON.stringify(files)}) {
				const result = await ctx.evidence.record(file);
				if (result.status !== "FOUND") throw new Error(file + " is absent");
			}
			const citation = await ctx.evidence.citeRecord("${record}", 1);`;
		const program = `import { definePracticeScript } from "@hephaestus/practice-scripts";
			${name === "board" ? 'import { team } from "@hephaestus/practice-scripts/team";' : ""}
			export default definePracticeScript({
				meta: {},
				async run(ctx) {
					${read}
					return { outcome: "MET", summary:"The record contains text", explanation:"The first line contains the quoted text.", citations:[citation], evidence:{} };
				}
			});`;
		const slug = "check-record";
		stagePractices(cwd, [
			{
				slug,
				program,
				itemKind: manifest.itemKind,
				readsSources: [...new Set(sourceFileSources.values())],
			},
		]);
		const update = (file: string, fields: Record<string, unknown>) => {
			const data = z.looseObject({}).parse(readJsonFile(cwd, file));
			writeFileSync(path.join(cwd, file), JSON.stringify({ ...data, ...fields }));
		};
		update("task.json", { contextRoot: "context" });
		if (name === "board") {
			update(`${PRACTICES_DIR}/${slug}.inputs.json`, {
				item: {
					id: "3",
					sourceId: "11",
					kind: manifest.itemKind,
					versionId: "0b6cf3a5-3e4e-4c3f-9d0a-6d2f1b8e1c11",
					sequence: 1,
				},
			});
		}
		writeFileSync(path.join(cwd, "evidence/manifest.json"), JSON.stringify(manifest));
		for (const [file, text] of Object.entries(contents)) {
			mkdirSync(path.dirname(path.join(cwd, file)), { recursive: true });
			writeFileSync(path.join(cwd, file), text);
		}
		const run = await runRunner(cwd, {});
		assert.equal(
			run.status,
			0,
			readFileSync(path.join(cwd, "out/practice-scripts.json"), "utf8") + run.stderr,
		);
		const { results } = stagedRequest(cwd);
		assert.ok(Array.isArray(results) && results.length === 1);
		const parsed = parseCandidate(field(results[0], "candidate"));
		assert.ok(parsed.ok);
		const { citations, coverage } = parsed.candidate;
		const expected = field(
			JSON.parse(readFileSync(new URL("script-record-citations.json", import.meta.url), "utf8")),
			name,
		);
		assert.deepEqual(citations, [expected]);
		assert.deepEqual(
			normalizeCitation(citations[0], "", {
				sources: {
					sourceFiles: sourceFileSources,
					capturedTexts: texts,
					citationCapabilities,
					sandboxRoot: cwd,
					repositoryRoot: "repos/primary",
					headRevision: null,
				},
			}),
			expected,
		);
		assert.equal(coverage.receipts.length, texts.length);
		for (const text of texts) {
			assert.ok(
				coverage.receipts.some(
					(receipt) =>
						receipt.status === "COMPLETE" &&
						receipt.sourcePath === text.stagedPath &&
						receipt.path === text.path &&
						receipt.contentDigest === text.sha256,
				),
			);
		}
	});
}
