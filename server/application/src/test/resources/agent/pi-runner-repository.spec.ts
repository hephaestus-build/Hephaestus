import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { mkdirSync, mkdtempSync, readFileSync, realpathSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { test, type TestContext } from "node:test";

import { isJsonObject } from "../../../../../../docker/agents/practice-scripts/lib/core/json.ts";
import { requested } from "../../../../../../docker/agents/practice-scripts/run-bundled.ts";
import { PRACTICES_DIR } from "./golden-review-workspace.ts";
import {
	capturedLines,
	field,
	runRunner,
	stagePractices,
	toldTheModel,
} from "./program-host-runner.ts";

/**
 * A scan's own pair of the repository: the item itself at the scanned commit. The server captures it as it captures a
 * scan file, without a checkout: the whole tree staged at the repository root, its tree record as the witness, and a
 * pinned text of each file.
 */
const TREE = "scm.repository.tree";
const SOURCE_PATH = "context/item.json";
const REPOSITORY = "repos/reviewed";
const COMMIT = "a".repeat(40);
const README = { path: "README.md", text: "Merges need a passing build.\n" };
const WORKFLOW = { path: ".github/workflows/ci.yml", text: "on: pull_request\n" };
const FILES = [README, WORKFLOW];

function stageRepository(t: TestContext, record: Record<string, string> = {}): string {
	const cwd = realpathSync(mkdtempSync(path.join(tmpdir(), "pi-runner-repository-")));
	t.after(() => rmSync(cwd, { recursive: true, force: true }));
	stagePractices(cwd, [{ slug: "merge-rule", readsSources: [TREE] }]);
	rmSync(path.join(cwd, "evidence"), { recursive: true });
	mkdirSync(path.join(cwd, "context"));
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
		mkdirSync(path.dirname(path.join(cwd, REPOSITORY, file.path)), { recursive: true });
		writeFileSync(path.join(cwd, REPOSITORY, file.path), file.text);
	}
	const item = { repositoryId: "1", providerId: "1", commitId: COMMIT };
	writeFileSync(path.join(cwd, SOURCE_PATH), JSON.stringify({ ...item, ...record }));
	const inputs = requested("scm.repository");
	writeFileSync(
		path.join(cwd, PRACTICES_DIR, "merge-rule.inputs.json"),
		JSON.stringify({
			...inputs,
			item,
			about: null,
			practice: { ...inputs.practice, slug: "merge-rule" },
			scope: { kind: "ITEM", item: { id: "1", kind: "scm.repository" }, version: COMMIT },
		}),
	);
	writeFileSync(
		path.join(cwd, "catalog/practices/index.json"),
		JSON.stringify([
			{
				slug: "merge-rule",
				name: "State how a change merges",
				versionId: "1",
				readsSources: [TREE],
				exhaustiveSources: [TREE],
			},
		]),
	);
	writeFileSync(
		path.join(cwd, "INDEX.json"),
		JSON.stringify({
			itemKind: "scm.repository",
			files: [
				{
					kind: TREE,
					file: {
						path: SOURCE_PATH,
						sha256: createHash("sha256")
							.update(readFileSync(path.join(cwd, SOURCE_PATH)))
							.digest("hex"),
					},
				},
			],
			sources: [
				{
					kind: TREE,
					citation: { side: "FORBIDDEN", commit: "OPTIONAL" },
					state: { availability: "AVAILABLE" },
					files: [{ path: SOURCE_PATH }],
				},
			],
			citableTexts: FILES.flatMap((file) =>
				[COMMIT, null].map((version) => ({
					source: TREE,
					path: file.path,
					side: "NEW",
					commit: version,
					stagedPath: `${REPOSITORY}/${file.path}`,
					sha256: createHash("sha256").update(file.text).digest("hex"),
				})),
			),
		}),
	);
	return cwd;
}

function cite(file: { path: string; text: string }, fields: Record<string, string> = {}) {
	return {
		sourceKind: TREE,
		sourcePath: SOURCE_PATH,
		path: file.path,
		commit: COMMIT,
		startLine: 1,
		endLine: 1,
		quote: file.text.trimEnd(),
		...fields,
	};
}

function notMet(citation: Record<string, unknown>, basis: Record<string, unknown>) {
	return {
		outcome: "NOT_MET",
		summary: "No check guards a merge",
		explanation: "The workflow runs on pull requests, and nothing requires it to pass.",
		citations: [],
		evidence: {},
		problems: [
			{
				severity: "MAJOR",
				summary: "No check guards a merge",
				explanation: "The workflow runs, but no rule requires it.",
				citations: [citation],
				basis,
			},
		],
	};
}

const STATE = { type: "state", explanation: "The repository is in this state at the commit." };

/** Runs one review session that reads {@code read} in the tree, then submits {@code candidate}. */
async function review(cwd: string, candidate: unknown, read: { path: string }) {
	return runRunner(
		cwd,
		{},
		{
			PI_HOST_SESSION_CANDIDATE: JSON.stringify(candidate),
			PI_HOST_READ_PATH: `${REPOSITORY}/${read.path}`,
		},
	);
}

function staged(cwd: string): unknown {
	const [request] = capturedLines(cwd, "staging");
	const results = field(field(request, "body"), "results");
	assert.ok(Array.isArray(results));
	assert.equal(results.length, 1);
	return results[0];
}

void test("a repository's MET cites a file of the pinned tree, with a complete receipt at the commit", async (t) => {
	const cwd = stageRepository(t);
	const candidate = {
		outcome: "MET",
		summary: "The repository states its merge rule",
		explanation: "The README names the check that a merge needs.",
		citations: [cite(README)],
		evidence: {},
	};

	const exit = await review(cwd, candidate, README);

	assert.equal(exit.status, 0, exit.stderr);
	const result = staged(cwd);
	assert.equal(field(result, "itemVersion"), COMMIT);
	assert.partialDeepStrictEqual(field(result, "candidate"), {
		outcome: "MET",
		citations: [cite(README)],
		coverage: {
			complete: true,
			receipts: [
				{
					sourceKind: TREE,
					sourcePath: SOURCE_PATH,
					path: README.path,
					version: COMMIT,
					status: "COMPLETE",
					contentDigest: createHash("sha256").update(README.text).digest("hex"),
				},
			],
		},
	});
});

void test("a repository's NOT_MET rests on the state of the pinned tree", async (t) => {
	const cwd = stageRepository(t);

	const exit = await review(cwd, notMet(cite(WORKFLOW), STATE), WORKFLOW);

	assert.equal(exit.status, 0, exit.stderr);
	assert.partialDeepStrictEqual(field(staged(cwd), "candidate"), {
		outcome: "NOT_MET",
		problems: [{ citations: [cite(WORKFLOW)], basis: STATE }],
		coverage: { complete: true },
	});
});

void test("a repository's COULD_NOT_DETERMINE names what the capture leaves open", async (t) => {
	const cwd = stageRepository(t);
	const candidate = {
		outcome: "COULD_NOT_DETERMINE",
		summary: "The tree does not say which checks a merge needs",
		explanation:
			"The workflow runs on pull requests; the rule that requires it is not in the tree.",
		citations: [cite(WORKFLOW)],
		evidence: {
			openQuestions: [
				{
					openQuestion: "Which checks must pass before a merge?",
					wouldSettleIt: "The merge rule of the default branch.",
				},
			],
		},
	};

	const exit = await review(cwd, candidate, WORKFLOW);

	assert.equal(exit.status, 0, exit.stderr);
	assert.partialDeepStrictEqual(field(staged(cwd), "candidate"), {
		outcome: "COULD_NOT_DETERMINE",
		citations: [cite(WORKFLOW)],
	});
});

for (const [name, candidate, refusal] of [
	[
		"a problem that the change introduced: the repository has no change",
		notMet(cite(WORKFLOW), {
			type: "introduced",
			head: 0,
			explanation: "The workflow adds this.",
		}),
		/a repository at its commit needs state basis/u,
	],
	[
		"a source that the practice does not read",
		notMet(
			{
				sourceKind: "scm.repository.merge-rule",
				sourcePath: "context/merge-rule.json",
				path: "context/merge-rule.json",
				startLine: 1,
				endLine: 1,
				quote: "{}",
			},
			STATE,
		),
		/sourceKind: Invalid input: expected "scm\.repository\.tree"/u,
	],
	[
		"a file at another commit",
		notMet(cite(WORKFLOW, { commit: "b".repeat(40) }), STATE),
		/a repository citation must cite the pinned repository commit/u,
	],
	[
		"a path outside the captured tree",
		notMet(cite({ path: "../../task.json", text: "{\n" }), STATE),
		/a repository citation is outside the captured tree/u,
	],
] as const) {
	void test(`a repository's result is refused when it cites ${name}`, async (t) => {
		const cwd = stageRepository(t);

		const exit = await review(cwd, candidate, WORKFLOW);

		assert.notEqual(exit.status, 0, exit.stderr);
		assert.match(toldTheModel(cwd), refusal);
		assert.deepEqual(capturedLines(cwd, "admission"), []);
		const [request] = capturedLines(cwd, "staging");
		assert.deepEqual(field(field(request, "body"), "results"), []);
	});
}

for (const [fieldName, value] of [
	["commitId", "d".repeat(40)],
	["repositoryId", "2"],
	["providerId", "2"],
	["path", "README.md"],
] as const) {
	void test(`a repository review refuses a captured record with another ${fieldName} before a session starts`, async (t) => {
		const cwd = stageRepository(t, { [fieldName]: value });

		const exit = await review(cwd, notMet(cite(WORKFLOW), STATE), WORKFLOW);

		assert.notEqual(exit.status, 0, exit.stderr);
		assert.match(exit.stderr, /measurement\.stopped error=(?:UnratedError\.unavailable|ZodError)/u);
		assert.deepEqual(capturedLines(cwd, "prompts"), []);
		assert.deepEqual(capturedLines(cwd, "admission"), []);
	});
}

void test("a repository script reads the pinned tree and cites it", async (t) => {
	const cwd = stageRepository(t);
	writeFileSync(
		path.join(cwd, PRACTICES_DIR, "merge-rule.ts"),
		`
import { definePracticeScript } from "@hephaestus/practice-scripts";
import { scm } from "@hephaestus/practice-scripts/scm";
export default definePracticeScript({
	meta: {},
	async run(input) {
		const assert = process.getBuiltinModule("node:assert/strict");
		const work = scm(input, "scm.repository");
		assert.ok(work.head);
		assert.equal(work.head.commit, work.item.commitId);
		assert.equal(work.change, null);
		const file = await work.head.read(${JSON.stringify(README.path)});
		assert.deepEqual(file, { status: "FOUND", text: ${JSON.stringify(README.text)}, truncated: false });

		return {
			outcome: "MET",
			summary: "The repository states its merge rule",
			explanation: "The README names the check that a merge needs.",
			citations: [await work.head.cite(${JSON.stringify(README.path)}, 1)],
			evidence: {},
		};
	},
});
`,
	);

	const exit = await runRunner(cwd, {});

	assert.equal(exit.status, 0, exit.stderr);
	assert.partialDeepStrictEqual(field(staged(cwd), "candidate"), {
		outcome: "MET",
		citations: [{ sourceKind: TREE, sourcePath: SOURCE_PATH, path: README.path, commit: COMMIT }],
		coverage: { complete: true },
	});
});

void test("a repository script that reads outside the captured tree stops without a result", async (t) => {
	const cwd = stageRepository(t);
	writeFileSync(
		path.join(cwd, PRACTICES_DIR, "merge-rule.ts"),
		`
import { definePracticeScript } from "@hephaestus/practice-scripts";
import { scm } from "@hephaestus/practice-scripts/scm";
export default definePracticeScript({
	meta: {},
	async run(input) {
		const work = scm(input, "scm.repository");
		await work.head?.read("../../task.json");
		return {
			outcome: "MET",
			summary: "The repository states its merge rule",
			explanation: "The README names the check that a merge needs.",
			citations: [],
			evidence: {},
		};
	},
});
`,
	);

	const exit = await runRunner(cwd, {});

	assert.notEqual(exit.status, 0, exit.stderr);
	assert.match(exit.stderr, /program_finished practice=0 program=custom status=failed/u);
	assert.deepEqual(capturedLines(cwd, "admission"), []);
	const [request] = capturedLines(cwd, "staging");
	assert.deepEqual(field(field(request, "body"), "results"), []);
});
