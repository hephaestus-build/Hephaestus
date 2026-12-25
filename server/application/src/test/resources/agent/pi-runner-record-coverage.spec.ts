import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { after, test } from "node:test";
import { executionReportSchema } from "../../../../../../docker/agents/practice-scripts/lib/core/contract.ts";
import { z } from "../../../../../../docker/agents/practice-scripts/lib/core/practice-script.ts";
import { buildBrief } from "../../../main/resources/agent/pi-review-brief.ts";
import {
	capturedLines,
	field,
	toldTheModel,
	readJsonFile,
	runRunner,
	SESSION_CANDIDATE,
	type StagedPractice,
	stagePractices,
} from "./program-host-runner.ts";

const fixture = z
	.object({
		contents: z.record(z.string(), z.string()),
		manifest: z.object({
			files: z.array(z.unknown()),
			sources: z.array(z.unknown()),
			citableTexts: z.array(z.unknown()),
		}),
	})
	.parse(
		JSON.parse(readFileSync(new URL("record-coverage-capture.json", import.meta.url), "utf8")),
	);
const manifestSchema = z.looseObject({
	files: z.array(z.looseObject({ kind: z.string(), file: z.object({ path: z.string() }) })),
	sources: z.array(z.looseObject({ kind: z.string() })),
});

const TREE = "scm.repository.tree";
const LINKED = "scm.linked-work-items";
const LINKED_WITNESS = "evidence/linked_work_items.json";
const sha256 = (text: string) => createHash("sha256").update(text).digest("hex");

/** The MET that a session submits with this one citation. */
const metWith = (citation: Record<string, unknown>) => ({
	...SESSION_CANDIDATE,
	problems: undefined,
	outcome: "MET",
	evidence: {},
	citations: [citation],
});

const SHELL_READS = [
	"cat evidence/shell.txt",
	"head -n 1 evidence/shell.txt",
	"tail -n 1 evidence/shell.txt",
	"sed -n '2,2p' evidence/shell.txt",
	"cat evidence/shell.txt | head -n 1",
];
const EXPLORATIONS = [
	"ls",
	"find . -name '*.json' | head -10",
	"git -C repos/primary log --oneline -5 2>/dev/null",
	"pwd",
	"cat .gitignore 2>/dev/null",
	"echo ---; ls; echo ---",
];
const citesRecord = (command: string, slug: string): StagedPractice => ({
	slug,
	session: {
		submits: [metWith({ path: "evidence/metadata.json", startLine: 1, quote: "Add login" })],
		bash: command,
	},
});

/** Each has its own repository file, so that what one case's capture holds says nothing about another's. */
const CITED_FILES = [
	{ slug: "cited-file-head", name: "Head.java", shell: "head -n 1", complete: false, extra: "" },
	{ slug: "cited-file-cat", name: "Whole.java", shell: "cat", complete: true, extra: "" },
	{
		slug: "cited-file-other-bytes",
		name: "Changed.java",
		shell: "cat",
		complete: false,
		extra: "extra captured context\n",
	},
].map((file) => ({
	...file,
	path: `src/${file.name}`,
	stagedPath: `evidence/${file.name}.txt`,
	command: `${file.shell} repos/primary/src/${file.name}`,
}));
const citesFile = (file: { slug: string; path: string; command: string }): StagedPractice => ({
	slug: file.slug,
	session: {
		submits: [
			metWith({
				sourceKind: TREE,
				sourcePath: "repos/primary/.git/HEAD",
				path: file.path,
				startLine: 2,
				quote: "  checked(token);",
			}),
		],
		bash: file.command,
	},
});

const LINKED_QUOTE = "The linked issue describes the intended authentication behavior.";
const linkedText = [
	LINKED_QUOTE,
	...Array.from({ length: 13 }, (_, i) => `Captured detail ${i + 1}.`),
].join("\n");
/** Each text differs: a session that saw one file whole has also seen every captured copy with the same bytes. */
const LINKED_SOURCES = [
	{ mode: "supplied", path: "evidence/linked_work_items/3.md", text: linkedText },
	{
		mode: "omitted",
		path: "evidence/linked_work_items/4.md",
		text: `${linkedText}\n${"omitted detail ".repeat(2000)}`,
	},
	{
		mode: "not-in-brief",
		path: "evidence/other.md",
		text: `${linkedText}\nCaptured beside the linked issues.`,
	},
] as const;

interface CitableFile {
	source: string;
	path: string;
	commit: string | null;
	stagedPath: string;
	text: string;
}

/** Adds captured sources, with the texts that a result can cite from them, to a staged workspace. */
function capture(
	cwd: string,
	kinds: readonly { kind: string; citation: object; files: readonly string[] }[],
	texts: readonly CitableFile[],
): void {
	const manifestPath = path.join(cwd, "evidence/manifest.json");
	const manifest = manifestSchema.parse(JSON.parse(readFileSync(manifestPath, "utf8")));
	for (const { stagedPath, text } of texts) {
		mkdirSync(path.dirname(path.join(cwd, stagedPath)), { recursive: true });
		writeFileSync(path.join(cwd, stagedPath), text);
	}
	writeFileSync(
		manifestPath,
		JSON.stringify({
			...manifest,
			files: [
				...manifest.files,
				...kinds.flatMap(({ kind, files }) =>
					files.map((witness) => ({ kind, file: { path: witness } })),
				),
			],
			sources: [
				...manifest.sources,
				...kinds.map(({ kind, citation }) => ({
					kind,
					citation,
					state: { availability: "AVAILABLE" },
				})),
			],
			citableTexts: texts.map(({ text, ...cited }) => ({
				...cited,
				side: "NEW",
				sha256: sha256(text),
			})),
		}),
	);
}

const TREE_CAPTURE = {
	kind: TREE,
	citation: { side: "OPTIONAL", commit: "OPTIONAL" },
	files: ["repos/primary/.git/HEAD", "repos/primary/.git/hephaestus-captured-refs"],
};
const captured = (cited: { path: string; stagedPath: string }, text: string): CitableFile => ({
	source: TREE,
	path: cited.path,
	commit: "a".repeat(40),
	stagedPath: cited.stagedPath,
	text,
});

// One practice for each case: the runner measures what each session read, and judges each result, alone.
// Node calls `after` as soon as no registered test is left, so this run ends before the first test is registered.
const cwd = mkdtempSync(path.join(tmpdir(), "pi-coverage-replay-"));
after(() => rmSync(cwd, { recursive: true, force: true }));
stagePractices(cwd, [
	...SHELL_READS.map((command, index) => citesRecord(command, `shell-read-${index}`)),
	...EXPLORATIONS.map((command, index) => citesRecord(command, `exploration-${index}`)),
	...CITED_FILES.map(citesFile),
	...LINKED_SOURCES.map((source): StagedPractice => ({
		slug: `linked-${source.mode}`,
		readsSources: ["scm.pull-request.core", "scm.pull-request.diff", LINKED],
		session: {
			submits: [
				metWith({
					sourceKind: LINKED,
					sourcePath: LINKED_WITNESS,
					path: source.path,
					startLine: 1,
					endLine: 1,
					quote: LINKED_QUOTE,
				}),
			],
		},
	})),
	// It cites the pull request record, which a diff-only practice does not declare.
	{
		slug: "diff-only",
		readsSources: ["scm.pull-request.diff"],
		session: { submits: [SESSION_CANDIDATE] },
	},
]);
writeFileSync(path.join(cwd, "evidence/shell.txt"), "first fact\nsecond fact\nthird fact");
const checkedText = readFileSync(path.join(cwd, "repos/primary/src/Checked.java"), "utf8");
for (const file of CITED_FILES) {
	writeFileSync(path.join(cwd, "repos/primary", file.path), checkedText);
}
// This unrelated omission is outside every practice's required sources and is never cited.
writeFileSync(path.join(cwd, "evidence/general_comments.json"), " ".repeat(30_000));
writeFileSync(
	path.join(cwd, LINKED_WITNESS),
	JSON.stringify({ workItems: [{ number: 3 }, { number: 4 }] }),
);
capture(
	cwd,
	[
		TREE_CAPTURE,
		{
			kind: LINKED,
			citation: { side: "FORBIDDEN", commit: "FORBIDDEN" },
			files: [LINKED_WITNESS],
		},
	],
	[
		...CITED_FILES.map((file) => captured(file, checkedText + file.extra)),
		...LINKED_SOURCES.map((source) => ({
			source: LINKED,
			path: source.path,
			commit: null,
			stagedPath: source.path,
			text: source.text,
		})),
	],
);
const exit = await runRunner(cwd, {});

/** The outcomes that the run kept for one practice. */
function outcomesOf(slug: string): unknown[] {
	const results = field(readJsonFile(cwd, "out/result.json"), "results");
	assert.ok(Array.isArray(results), exit.stderr);
	return results
		.filter((result: unknown) => field(result, "practiceSlug") === slug)
		.map((result: unknown) => field(field(result, "candidate"), "outcome"));
}
const submissionsOf = (slug: string) =>
	capturedLines(cwd, "submitted").filter((line) => field(line, "slug") === slug);

for (const gap of [false, true]) {
	void test(`a Java capture manifest with extracted record copies and aliases ${gap ? "retains a real unread gap" : "permits MET from the complete parent record"}`, async (t) => {
		const workspace = mkdtempSync(path.join(tmpdir(), "pi-record-coverage-"));
		t.after(() => rmSync(workspace, { recursive: true, force: true }));
		stagePractices(workspace, [{ slug: "test-practice" }]);
		const manifestPath = path.join(workspace, "evidence/manifest.json");
		const manifest = manifestSchema.parse(JSON.parse(readFileSync(manifestPath, "utf8")));
		for (const [file, text] of Object.entries(fixture.contents)) {
			mkdirSync(path.dirname(path.join(workspace, file)), { recursive: true });
			writeFileSync(path.join(workspace, file), text);
		}
		const files = [
			...manifest.files.filter((file) => file.kind !== "scm.pull-request.core"),
			...fixture.manifest.files,
		];
		if (gap) {
			writeFileSync(
				path.join(workspace, "evidence/unseen.json"),
				'{"body":"Independent evidence"}',
			);
			files.push({ kind: "scm.pull-request.core", file: { path: "evidence/unseen.json" } });
		}
		writeFileSync(
			manifestPath,
			JSON.stringify({
				...manifest,
				files,
				sources: [
					...manifest.sources.filter((source) => source.kind !== "scm.pull-request.core"),
					...fixture.manifest.sources,
				],
				citableTexts: fixture.manifest.citableTexts,
			}),
		);
		const candidate = {
			...SESSION_CANDIDATE,
			problems: undefined,
			outcome: "MET",
			citations: [
				{
					sourceKind: "scm.pull-request.core",
					sourcePath: "evidence/metadata.json",
					path: "evidence/metadata.json",
					startLine: 1,
					endLine: 1,
					quote: fixture.contents["evidence/metadata.json"],
				},
			],
		};
		const ended = await runRunner(
			workspace,
			{},
			{ PI_HOST_SESSION_CANDIDATE: JSON.stringify(candidate) },
		);
		assert.equal(ended.status, gap ? 1 : 0, ended.stderr);
		if (gap) {
			assert.match(toldTheModel(workspace), /unseen\.json/u);
		} else {
			assert.equal(capturedLines(workspace, "submitted").length, 1);
		}
	});
}

void test("a run whose practices each end with a result or a refusal completes", () => {
	assert.equal(exit.status, 0, exit.stderr);
});

for (const [index, command] of SHELL_READS.entries()) {
	void test(`the runner ignores incidental partial shell reads for ${command}`, () => {
		const slug = `shell-read-${index}`;
		assert.equal(submissionsOf(slug).length, 1, toldTheModel(cwd, slug));
		assert.deepEqual(outcomesOf(slug), ["MET"], exit.stderr);
	});
}

for (const [index, command] of EXPLORATIONS.entries()) {
	void test(`the runner admits MET after incidental exploration: ${command}`, () => {
		const slug = `exploration-${index}`;
		assert.equal(submissionsOf(slug).length, 1, toldTheModel(cwd, slug));
		assert.deepEqual(outcomesOf(slug), ["MET"], exit.stderr);
	});
}

for (const { slug, command, complete, extra, stagedPath } of CITED_FILES) {
	void test(`a cited repository file needs complete coverage (sameBytes=${extra === ""}): ${command}`, () => {
		const told = toldTheModel(cwd, slug);
		assert.deepEqual(outcomesOf(slug), complete ? ["MET"] : [], exit.stderr);
		if (complete) {
			assert.equal(submissionsOf(slug).length, 1, told);
		} else {
			// Reading the checkout cannot cover a captured copy with other bytes, so the repair names the copy.
			const limit = (checkedText + extra).split("\n").length;
			assert.ok(
				told.includes(`read(${JSON.stringify({ path: stagedPath, offset: 1, limit })})`),
				told,
			);
			assert.doesNotMatch(told, /coverage is unknown|bash: head/u);
		}
	});
}

void test("a cited repository file that the host cannot read again is no refusal of the result", async (t) => {
	const failing = mkdtempSync(path.join(tmpdir(), "pi-cited-shell-replay-"));
	t.after(() => rmSync(failing, { recursive: true, force: true }));
	// The checkout file is read whole, but the host cannot read it again to compare it with the captured copy.
	const file = {
		slug: "test-practice",
		path: "src/Checked.java",
		stagedPath: "evidence/checked.java",
		command: "cat repos/primary/src/Checked.java",
	};
	stagePractices(failing, [citesFile(file)]);
	capture(
		failing,
		[TREE_CAPTURE],
		[captured(file, readFileSync(path.join(failing, "repos/primary", file.path), "utf8"))],
	);
	const failed = await runRunner(
		failing,
		{},
		{
			// The citation is checked against the captured copy, so the coverage read is the checkout's only read.
			PI_HOST_FAILING_READ: JSON.stringify({ path: "repos/primary/src/Checked.java", skip: 0 }),
		},
	);
	assert.equal(failed.status, 1, failed.stderr);
	// The model hears that the check did not finish.
	assert.deepEqual(
		capturedLines(failing, "refused").map((line) =>
			JSON.stringify(field(field(line, "reply"), "content")),
		),
		[
			JSON.stringify([
				{
					type: "text",
					text: "test-practice: refused — host_check_failed (measure_coverage). The host could not finish this check.",
				},
			]),
		],
		failed.stderr,
	);
	assert.match(
		failed.stderr,
		/practice\.result_refused practice=0 reason_chars=\d+ reason=host_check_failed verification_step=measure_coverage/u,
	);
});

void test("a practice's brief shows a linked source only when it is small enough and belongs to it", () => {
	const { sources } = buildBrief(
		cwd,
		{ contextRoot: "evidence", repositoryRoot: "repos/primary" },
		{
			declared: new Set([LINKED]),
			fileKinds: new Map([[LINKED_WITNESS, LINKED]]),
			available: new Set([LINKED]),
		},
	);
	const supplied = (file: string) => sources.find((source) => source.path === file)?.supplied;
	assert.deepEqual(
		LINKED_SOURCES.map((source) => [source.mode, supplied(source.path)]),
		[
			["supplied", true],
			["omitted", false],
			["not-in-brief", undefined],
		],
	);
	// A source the practice does not declare is not in its brief at all.
	assert.equal(
		sources.find((source) => source.path === "evidence/general_comments.json"),
		undefined,
	);
});

for (const { mode, path: canonical } of LINKED_SOURCES) {
	void test(`a cited canonical linked source outside the file inventory gets only actual brief credit: ${mode}`, () => {
		const slug = `linked-${mode}`;
		const told = toldTheModel(cwd, slug);
		const complete = mode === "supplied";
		const entry = executionReportSchema
			.parse(readJsonFile(cwd, "out/practice-scripts.json"))
			.practices.find(({ practiceSlug }) => practiceSlug === slug);
		assert.ok(entry);
		assert.deepEqual(outcomesOf(slug), complete ? ["MET"] : [], exit.stderr);
		if (complete) {
			assert.equal(submissionsOf(slug).length, 1, told);
			assert.deepEqual(entry.reviewSessions, {
				modelCalls: 1,
				evidenceRefusals: 0,
				formatRefusals: 0,
			});
			assert.doesNotMatch(told, /Read the unread file lines/u);
		} else {
			assert.equal(entry.status, "failed");
			assert.ok((entry.reviewSessions?.evidenceRefusals ?? 0) > 0);
			assert.ok(told.includes(canonical), told);
		}
	});
}

void test("a session that cites a source its practice does not declare is refused with what it may cite", () => {
	assert.match(
		toldTheModel(cwd, "diff-only"),
		/cites or consulted `scm\.pull-request\.core`, which diff-only does not declare\. Cite only: scm\.pull-request\.diff, scm\.repository\.tree\./u,
	);
	assert.deepEqual(submissionsOf("diff-only"), []);
	assert.deepEqual(outcomesOf("diff-only"), [], exit.stderr);
});

void test("a runner that cannot start records why for the server, which reads no log", async (t) => {
	const crashing = mkdtempSync(path.join(tmpdir(), "pi-setup-crash-"));
	t.after(() => rmSync(crashing, { recursive: true, force: true }));
	stagePractices(crashing, [{ slug: "test-practice" }]);
	const crashed = await runRunner(crashing, {}, { AGENT_BUDGET_MS: "not-a-number" });
	assert.equal(crashed.status, 2, crashed.stderr);
	assert.deepEqual(readJsonFile(crashing, "out/runner-debug.json"), {
		end: { event: "review.fatal", error: "Error" },
	});
});
