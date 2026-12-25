import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { mkdirSync, mkdtempSync, readFileSync, realpathSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { after, test } from "node:test";

import { repositoryRecordSchema } from "../../../../../../docker/agents/practice-scripts/kits/scm/records.ts";
import { isJsonObject } from "../../../../../../docker/agents/practice-scripts/lib/core/json.ts";
import { requested } from "../../../../../../docker/agents/practice-scripts/run-bundled.ts";
import { PRACTICES_DIR } from "./golden-review-workspace.ts";
import {
	capturedLines,
	field,
	runRunner,
	type StagedPractice,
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
const ITEM = { repositoryId: "1", providerId: "1", commitId: COMMIT };

function stageRepository(
	practices: readonly StagedPractice[],
	record: Record<string, string> = {},
): string {
	const cwd = realpathSync(mkdtempSync(path.join(tmpdir(), "pi-runner-repository-")));
	after(() => rmSync(cwd, { recursive: true, force: true }));
	stagePractices(
		cwd,
		practices.map((practice) => ({ readsSources: [TREE], ...practice })),
	);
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
	writeFileSync(path.join(cwd, SOURCE_PATH), JSON.stringify({ ...ITEM, ...record }));
	const inputs = requested("scm.repository");
	for (const { slug } of practices) {
		writeFileSync(
			path.join(cwd, PRACTICES_DIR, `${slug}.inputs.json`),
			JSON.stringify({
				...inputs,
				item: ITEM,
				about: null,
				practice: { ...inputs.practice, slug },
				scope: { kind: "ITEM", item: { id: "1", kind: "scm.repository" }, version: COMMIT },
			}),
		);
	}
	writeFileSync(
		path.join(cwd, "catalog/practices/index.json"),
		JSON.stringify(
			practices.map(({ slug }) => ({
				slug,
				name: "State how a change merges",
				versionId: "1",
				readsSources: [TREE],
				exhaustiveSources: [TREE],
			})),
		),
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

/** A practice whose review session reads `read` in the tree, then submits `candidate`. */
const reviewing = (slug: string, candidate: unknown, read: { path: string }): StagedPractice => ({
	slug,
	session: { submits: [candidate], reads: `${REPOSITORY}/${read.path}` },
});

const MET = {
	outcome: "MET",
	summary: "The repository states its merge rule",
	explanation: "The README names the check that a merge needs.",
	citations: [cite(README)],
	evidence: {},
};

const REFUSED = (
	[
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
	] as const
).map(([name, candidate, refusal], index) => ({
	name,
	refusal,
	practice: reviewing(`refused-${index}`, candidate, WORKFLOW),
}));

// One practice for each case: the runner judges each result and each script alone.
const PRACTICES: StagedPractice[] = [
	reviewing("met", MET, README),
	reviewing("not-met", notMet(cite(WORKFLOW), STATE), WORKFLOW),
	reviewing(
		"could-not-determine",
		{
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
		},
		WORKFLOW,
	),
	...REFUSED.map(({ practice }) => practice),
	{
		slug: "script",
		program: `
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
	},
	{
		slug: "script-outside",
		program: `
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
	},
];
const cwd = stageRepository(PRACTICES);
const exit = await runRunner(cwd, {});

/** The one staging request of a practice: its result, or nothing when the run staged it without one. */
function staged(slug: string): unknown {
	const requests = capturedLines(cwd, "staging")
		.map((entry) => field(entry, "body"))
		.filter((body) =>
			[field(body, "results"), field(body, "nonResults")].some(
				(outcomes) =>
					Array.isArray(outcomes) &&
					outcomes.some((outcome: unknown) => field(outcome, "practiceSlug") === slug),
			),
		);
	assert.equal(requests.length, 1, `${slug} is staged once\n${exit.stderr}`);
	const results = field(requests[0], "results");
	assert.ok(Array.isArray(results));
	return results[0];
}

void test("a run whose practices each end with a result or a refusal completes", () => {
	assert.equal(exit.status, 0, exit.stderr);
	assert.equal(capturedLines(cwd, "admission").length, 1);
});

void test("a repository's MET cites a file of the pinned tree, with a complete receipt at the commit", () => {
	const result = staged("met");
	assert.ok(result !== undefined, toldTheModel(cwd, "met"));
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

void test("a repository's NOT_MET rests on the state of the pinned tree", () => {
	const result = staged("not-met");
	assert.ok(result !== undefined, toldTheModel(cwd, "not-met"));
	assert.partialDeepStrictEqual(field(result, "candidate"), {
		outcome: "NOT_MET",
		problems: [{ citations: [cite(WORKFLOW)], basis: STATE }],
		coverage: { complete: true },
	});
});

void test("a repository's COULD_NOT_DETERMINE names what the capture leaves open", () => {
	const result = staged("could-not-determine");
	assert.ok(result !== undefined, toldTheModel(cwd, "could-not-determine"));
	assert.partialDeepStrictEqual(field(result, "candidate"), {
		outcome: "COULD_NOT_DETERMINE",
		citations: [cite(WORKFLOW)],
	});
});

for (const { name, refusal, practice } of REFUSED) {
	void test(`a repository's result is refused when it cites ${name}`, () => {
		assert.match(toldTheModel(cwd, practice.slug), refusal);
		assert.equal(staged(practice.slug), undefined);
	});
}

void test("a repository review refuses a captured record of another repository before a session starts", async () => {
	const conflicting = stageRepository(
		[reviewing("merge-rule", notMet(cite(WORKFLOW), STATE), WORKFLOW)],
		{ repositoryId: "2" },
	);

	const refused = await runRunner(conflicting, {});

	assert.notEqual(refused.status, 0, refused.stderr);
	assert.match(refused.stderr, /measurement\.stopped error=UnratedError\.unavailable/u);
	assert.deepEqual(capturedLines(conflicting, "prompts"), []);
	assert.deepEqual(capturedLines(conflicting, "admission"), []);
});

void test("a repository's record holds its identity alone, not a file of it", () => {
	assert.ok(repositoryRecordSchema.safeParse(ITEM).success);
	assert.equal(repositoryRecordSchema.safeParse({ ...ITEM, path: README.path }).success, false);
});

void test("a repository script reads the pinned tree and cites it", () => {
	const result = staged("script");
	assert.ok(result !== undefined, exit.stderr);
	assert.partialDeepStrictEqual(field(result, "candidate"), {
		outcome: "MET",
		citations: [{ sourceKind: TREE, sourcePath: SOURCE_PATH, path: README.path, commit: COMMIT }],
		coverage: { complete: true },
	});
});

void test("a repository script that reads outside the captured tree stops without a result", () => {
	const index = PRACTICES.findIndex(({ slug }) => slug === "script-outside");
	assert.ok(
		exit.stderr.includes(`program_finished practice=${index} program=custom status=failed`),
		exit.stderr,
	);
	assert.equal(staged("script-outside"), undefined);
});
