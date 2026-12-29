import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import {
	existsSync,
	mkdirSync,
	mkdtempSync,
	realpathSync,
	readFileSync,
	rmSync,
	writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { after } from "node:test";

import { isJsonObject } from "../../../../../../docker/agents/practice-scripts/lib/core/json.ts";
import { scan } from "../../../../../../docker/agents/practice-scripts/run-bundled.ts";
import { PRACTICES_DIR } from "./golden-review-workspace.ts";
import { type StagedPractice, stagePractices } from "./program-host-runner.ts";

export const FILE = "Auth.ts";
export const TEXT = "insecure();\n";
export const CONTEXT_FILE = "Context.ts";
/** A context file whose repository path also names a file of the session's own folder. */
export const COLLIDING_FILE = "Shared.ts";
const CONTEXT_TEXT = "checked(token);\n";
export const SOURCE_PATH = "context/item.json";
const REPOSITORY = "repos/reviewed";
export const COMMIT = "a".repeat(40);
const FILES = [
	{ path: FILE, text: TEXT },
	{ path: CONTEXT_FILE, text: CONTEXT_TEXT },
	{ path: COLLIDING_FILE, text: CONTEXT_TEXT },
];

function gitBlobId(text: string): string {
	return createHash("sha1")
		.update(`blob ${Buffer.byteLength(text)}\0`)
		.update(text)
		.digest("hex");
}

export const ITEM = { ...scan(FILE).item, commitId: COMMIT, blobId: gitBlobId(TEXT) };

/** A scan's workspace, whose captured record can differ from the item that its practices are assigned. */
export function stageScans(
	practices: readonly StagedPractice[],
	record: Record<string, string> = {},
): string {
	const cwd = realpathSync(mkdtempSync(path.join(tmpdir(), "pi-runner-scan-")));
	after(() => rmSync(cwd, { recursive: true, force: true }));
	stagePractices(cwd, practices);
	rmSync(path.join(cwd, "evidence"), { recursive: true });
	mkdirSync(path.join(cwd, "context"));
	mkdirSync(path.join(cwd, REPOSITORY), { recursive: true });
	const task: unknown = JSON.parse(readFileSync(path.join(cwd, "task.json"), "utf8"));
	assert.ok(isJsonObject(task));
	writeFileSync(
		path.join(cwd, "task.json"),
		JSON.stringify({
			...task,
			contextRoot: "context",
			repositoryRoot: REPOSITORY,
			manifest: "INDEX.json",
		}),
	);
	for (const file of FILES) {
		writeFileSync(path.join(cwd, REPOSITORY, file.path), file.text);
	}
	// A session file with the cited repository path must not shape the governed repair call.
	writeFileSync(path.join(cwd, COLLIDING_FILE), "unrelated\n".repeat(40));
	writeFileSync(path.join(cwd, SOURCE_PATH), JSON.stringify({ ...ITEM, ...record }));

	const inputs = scan(FILE);
	for (const { slug } of practices) {
		writeFileSync(
			path.join(cwd, PRACTICES_DIR, `${slug}.inputs.json`),
			JSON.stringify({
				...inputs,
				item: ITEM,
				practice: { ...inputs.practice, slug },
				scope: { ...inputs.scope, version: `scm.file:v1:${ITEM.blobId}:${"b".repeat(64)}` },
			}),
		);
	}
	writeFileSync(
		path.join(cwd, "catalog/practices/index.json"),
		JSON.stringify(
			practices.map(({ slug, contextPaths = [] }) => ({
				slug,
				name: "Authentication review",
				versionId: "1",
				readsSources: ["scm.repository.tree"],
				exhaustiveSources: ["scm.repository.tree"],
				contextPaths,
			})),
		),
	);
	writeFileSync(
		path.join(cwd, "INDEX.json"),
		JSON.stringify({
			itemKind: "scm.file",
			files: [SOURCE_PATH].map((witness) => ({
				kind: "scm.repository.tree",
				file: {
					path: witness,
					sha256: createHash("sha256")
						.update(readFileSync(path.join(cwd, witness)))
						.digest("hex"),
				},
			})),
			sources: [
				{
					kind: "scm.repository.tree",
					citation: { side: "FORBIDDEN", commit: "OPTIONAL" },
					state: { availability: "AVAILABLE" },
					files: [{ path: SOURCE_PATH }],
				},
			],
			citableTexts: FILES.flatMap((file) =>
				[COMMIT, null].map((version) => ({
					source: "scm.repository.tree",
					path: file.path,
					side: "NEW",
					commit: version,
					stagedPath: `${REPOSITORY}/${file.path}`,
					sha256: createHash("sha256").update(file.text).digest("hex"),
				})),
			),
		}),
	);
	assert.equal(existsSync(path.join(cwd, REPOSITORY, ".git")), false);
	assert.equal(existsSync(path.join(cwd, "context/inventory.json")), false);
	return cwd;
}
