// This harness validates pinned evidence and the input of a review without making model calls.
import assert from "node:assert/strict";
import { readdirSync } from "node:fs";
import { mkdir, mkdtemp, readFile, rm, writeFile } from "node:fs/promises";
import { registerHooks } from "node:module";
import { tmpdir } from "node:os";
import path from "node:path";
import { isDeepStrictEqual } from "node:util";

import type { DiffFile } from "./kits/scm/types.ts";
import {
	parseCandidate,
	parseReviewOptions,
	practiceInputsSchema,
	REASONS,
	type Candidate,
	type ReviewOptions,
} from "./lib/core/contract.ts";
import { EvidenceReader, noReceipts, type EvidenceSources } from "./lib/core/evidence-reader.ts";
import type { ProgramJob, ReadRequest } from "./lib/core/ipc.ts";
import { isJsonObject } from "./lib/core/json.ts";
import { resolveLeads } from "./lib/core/leads.ts";
import { UnratedError, z } from "./lib/core/practice-script.ts";
import type { ProgramPort } from "./lib/core/program-context.ts";
import { publicEntries } from "./lib/core/script-imports.ts";
import { forkedProgram } from "./lib/core/script-run.ts";
import { runWorkflow } from "./lib/core/workflow-host.ts";

/** What the host does for a package of this harness. */
interface HarnessPort extends ProgramPort {
	review: (options: ReviewOptions) => Promise<Candidate>;
}

const entries = publicEntries();
registerHooks({
	resolve: (specifier, context, nextResolve) =>
		nextResolve(entries.get(specifier) ?? specifier, context),
});
const packages = path.resolve(
	import.meta.dirname,
	"../../../server/application/src/main/resources/workflows/bundled",
);
export const packageSlugs = readdirSync(packages).toSorted();

const manifestSchema = z.object({
	steps: z.array(z.object({ name: z.string(), kind: z.string() })),
	practices: z.record(z.string(), z.object({ itemKind: z.string() })),
});

export async function packageFile(slug: string, name: "workflow.ts" | "workflow.json") {
	return readFile(path.join(packages, slug, name), "utf8");
}

export async function itemKindOf(slug: string): Promise<string | undefined> {
	const manifest = manifestSchema.parse(JSON.parse(await packageFile(slug, "workflow.json")));
	return manifest.practices[slug]?.itemKind;
}

const ADMITTED_AT = "2026-01-01T00:00:00Z";

export const COMMIT = "a".repeat(40);

export function pullRequestRecord(fields: Record<string, unknown> = {}): Record<string, unknown> {
	return {
		basis: { admission_fields: [], other_fields: "CAPTURE" },
		pr_number: 1,
		pr_url: "https://example.org/team/project/pull/1",
		repository_full_name: "team/project",
		source_branch: "feature",
		target_branch: "main",
		commit_sha: COMMIT,
		about_role: "AUTHOR",
		is_draft: false,
		is_merged: false,
		additions: 0,
		deletions: 0,
		changed_files: 0,
		labels: [],
		assignees: [],
		...fields,
	};
}

export function issueRecord(fields: Record<string, unknown> = {}): Record<string, unknown> {
	return {
		issue_number: 1,
		title: null,
		body: "",
		state: "OPEN",
		state_reason: null,
		html_url: null,
		repository_full_name: "team/project",
		author: null,
		author_id: null,
		issue_type: null,
		is_locked: false,
		sub_issues_total: null,
		sub_issues_completed: null,
		milestone: null,
		closed_at: null,
		labels: [],
		assignees: [],
		...fields,
	};
}

export function requested(kind = "scm.pull_request", state: Record<string, string> = {}) {
	return {
		contractVersion: 3,
		kind,
		item: kind === "scm.issue" ? issueRecord() : pullRequestRecord(),
		about: { role: "AUTHOR", developerId: "1" },
		practice: {
			id: "1",
			versionId: "1",
			reviewDigest: "v6:test",
			slug: "fixture",
			criteria: "Review the captured work.",
		},
		scope: { kind: "ITEM", item: { id: "1", kind }, version: COMMIT },
		review: {
			id: "11111111-1111-4111-8111-111111111111",
			origin: "REQUEST",
			startedAt: ADMITTED_AT,
			...(Object.keys(state).length === 0 ? {} : { event: { name: `${kind}.updated`, state } }),
		},
	};
}
export function event(name: string, origin: "EVENT" | "REQUEST" = "EVENT") {
	const kind = name.split(".").slice(0, 2).join(".");
	const inputs = requested(kind);
	return { ...inputs, review: { ...inputs.review, origin, event: { name, state: {} } } };
}
export function scan(filePath: string) {
	const inputs = requested("scm.file");
	return {
		...inputs,
		item: { repositoryId: "1", providerId: "1", path: filePath, blobId: COMMIT, commitId: COMMIT },
		about: null,
		scope: {
			kind: "SCAN",
			item: { id: "2", kind: "scm.file", parentId: "1", path: filePath },
			version: `scm.file:v1:${COMMIT}:${"b".repeat(64)}`,
		},
	};
}

export const REVIEWED: Candidate = {
	outcome: "COULD_NOT_DETERMINE",
	summary: "The fake review leaves the practice open",
	explanation: "The test harness answers every review with this result.",
	citations: [
		{
			sourceKind: "scm.pull-request.core",
			sourcePath: "context/metadata.json",
			path: "context/metadata.json",
			startLine: 1,
			endLine: 1,
			quote: "{",
		},
	],
	evidence: {
		openQuestions: [
			{ openQuestion: "What would the review decide?", wouldSettleIt: "A review session." },
		],
	},
	coverage: {
		source: "host",
		reads: 0,
		truncatedReads: 0,
		failedReads: 0,
		receipts: [],
		complete: true,
	},
};

/** Files by their path in a folder: a string is the text of the file, and any other value is JSON. */
export type Files = Record<string, unknown>;

export interface RunInputs {
	/**
	 * The record of the work, which the program reads as `ctx.item`. For a pull request or an issue,
	 * these fields go over a record that holds every required field.
	 */
	item?: Record<string, unknown>;
	/** The practice inputs, as `practiceInputsSchema` reads them. The default is a requested pull request review. */
	inputs?: unknown;
	/** The checkout: a folder, or the files of a new one. The default is an empty checkout. */
	repo?: string | Files;
	/** The captured change. The default is a captured empty change; null is a change that was not captured. */
	change?: ReadonlyMap<string, DiffFile> | null;
	/** The context folder: a folder, or the files of a new one. The default is no folder. */
	context?: string | Files;
	contextReference?: string;
	reviewed?: Candidate;
}

export interface BundledRun {
	reads: ReadRequest[];
	reviews: ReviewOptions[];
	outcome: { candidate: Candidate } | { error: unknown };
}

export interface BundledReview {
	review: ReviewOptions;
	candidate: Candidate;
}

async function writeFiles(dir: string, files: Files): Promise<void> {
	for (const [name, value] of Object.entries(files)) {
		const file = path.join(dir, name);
		await mkdir(path.dirname(file), { recursive: true });
		await writeFile(file, typeof value === "string" ? value : JSON.stringify(value));
	}
}

async function folder(root: string, name: string, given: string | Files | undefined) {
	if (typeof given === "string") {
		return given;
	}
	const dir = path.join(root, name);
	await mkdir(dir, { recursive: true });
	await writeFiles(dir, given ?? {});
	return dir;
}

function recordOf(kind: unknown, item: Record<string, unknown> | undefined): unknown {
	if (kind === "scm.issue") {
		return issueRecord(item);
	}
	return kind === "scm.pull_request" ? pullRequestRecord(item) : item;
}

/** What the code of a bundled package exports, for a test of a helper that it holds. */
export async function bundledExports<T>(slug: string): Promise<T> {
	// oxlint-disable-next-line typescript/no-unsafe-type-assertion -- The test names what the code exports; the test fails if it is not there.
	return (await import(path.join(packages, slug, "workflow.ts"))) as T;
}

/**
 * The key that a bundled package's `LABELS` export gives each lead label, so that a test names a
 * lead by its key rather than by its sentence. A label the package does not export fails the test.
 */
export async function leadKeys(slug: string): Promise<(label: string) => string> {
	const { LABELS } = await bundledExports<{ LABELS: Record<string, string> }>(slug);
	const byLabel = new Map(Object.entries(LABELS).map(([key, label]) => [label, key]));
	return (label) => {
		const key = byLabel.get(label);
		if (key === undefined) {
			throw new Error(`${slug} exports no LABELS entry for "${label}"`);
		}
		return key;
	};
}

function fixtureSource(change: DiffFile): string {
	const captured = new Map(change.addedLines);
	for (const hunk of change.hunks) {
		let line = hunk.newStart;
		for (const text of hunk.lines) {
			if (text.startsWith(" ") || text.startsWith("+")) {
				captured.set(line, text.slice(1));
				line += 1;
			}
		}
	}
	const last = Math.max(0, ...captured.keys());
	return Array.from({ length: last }, (_, i) => captured.get(i + 1) ?? "").join("\n");
}

/**
 * Run the bundled package `slug` in its own process on validated inputs with the fake review, and return each review
 * it asked for and what it returned or threw.
 */
export async function runBundledProgram(slug: string, inputs: RunInputs = {}): Promise<BundledRun> {
	const code = await packageFile(slug, "workflow.ts");
	const { steps } = manifestSchema.parse(JSON.parse(await packageFile(slug, "workflow.json")));
	const kinds = new Map(steps.map(({ name, kind }) => [name, kind]));
	return runFixture(slug, inputs, async (job, port) => {
		const assignment = { key: "fixture", practice: slug };
		const { scope } = job.inputs;
		const result = await runWorkflow(
			{
				code: { "workflow.ts": code },
				assignments: [assignment],
				kind: job.inputs.kind,
				scope:
					scope.kind === "SCAN"
						? {
								kind: "SCAN",
								version: scope.version,
								item: { path: scope.item.path },
								commit: job.files?.head.commit,
							}
						: { kind: "ITEM", version: scope.version, baseVersion: scope.baseVersion },
				origin: job.inputs.review.origin,
				event: job.inputs.review.event,
				item: job.inputs.item,
				files: job.files,
				deadline: job.deadline,
			},
			{
				start: forkedProgram,
				signal: new AbortController().signal,
				log: () => undefined,
				read: async (step, work) => {
					assert.equal(kinds.get(step.name), "READ");
					await work({ answer: port.read });
				},
				review: async (step, options) => {
					assert.equal(kinds.get(step.name), "AGENT");
					assert.equal(step.assignment.key, assignment.key);
					assert.equal(step.prompt, undefined);
					return port.review(options);
				},
				workflow: async () => assert.fail("Unexpected nested workflow"),
				decide: async () => assert.fail("Unexpected code decision"),
			},
		);
		const outcome = result.outcomes.get(assignment.key);
		if (outcome?.status === "failed") {
			const { stopReason, error } = outcome.failure;
			const reason = REASONS.find((known) => known === stopReason);
			throw reason === undefined
				? new Error(`${stopReason}: ${error}`)
				: new UnratedError(reason, error);
		}
		assert.equal(result.failure, undefined);
		assert.ok(outcome?.status === "answered");
		return outcome.candidate;
	});
}

async function runFixture(
	slug: string,
	inputs: RunInputs,
	run: (job: ProgramJob, port: HarnessPort) => Promise<unknown>,
): Promise<BundledRun> {
	const root = await mkdtemp(path.join(tmpdir(), "practice-workflow-"));
	try {
		const staged = inputs.inputs ?? requested();
		if (!isJsonObject(staged)) {
			throw new TypeError("the inputs must be an object");
		}
		const parsed = practiceInputsSchema.parse({
			...staged,
			item: inputs.item === undefined ? staged.item : recordOf(staged.kind, inputs.item),
		});
		const testFiles: Files = {};
		if (inputs.repo === undefined && inputs.change !== null) {
			for (const [filePath, change] of inputs.change ?? []) {
				testFiles[filePath] = fixtureSource(change);
			}
		}
		const repo = await folder(root, "repo", inputs.repo ?? testFiles);
		const contextDir =
			inputs.context === undefined ? null : await folder(root, "context", inputs.context);
		const change = inputs.change === undefined ? new Map<string, DiffFile>() : inputs.change;
		const sources: EvidenceSources = {
			repo,
			headRevision: COMMIT,
			treeSourceFile: "repos/reviewed/.git/HEAD",
			contextDir,
			contextReference: inputs.contextReference ?? "",
			change: change === null ? null : { base: "b".repeat(40), head: COMMIT, files: change },
			sourceKindOf: () => "scm.pull-request.core",
		};
		const reader = new EvidenceReader(sources, noReceipts());
		const reviews: ReviewOptions[] = [];
		const reads: ReadRequest[] = [];
		const reviewed = inputs.reviewed ?? REVIEWED;
		const job: ProgramJob = {
			inputs: parsed,
			files:
				parsed.kind === "scm.pull_request" || parsed.kind === "scm.file"
					? {
							head: { commit: COMMIT },
							change:
								change === null
									? null
									: { base: "b".repeat(40), head: COMMIT, files: new Map(change) },
						}
					: null,
			deadline: Date.now() + 60_000,
		};
		const port: HarnessPort = {
			read: async (request) => {
				reads.push(request);
				return reader.answer(request);
			},
			review: async (options) => {
				const checked = parseReviewOptions(options);
				if ("error" in checked) {
					throw new Error(checked.error);
				}
				await resolveLeads(checked.options.leads ?? [], sources);
				reviews.push(checked.options);
				return reviewed;
			},
		};
		try {
			const returned = parseCandidate(await run(job, port));
			if (!returned.ok) {
				throw new Error(
					`${slug} returned no candidate: ${returned.reasonCode}: ${returned.message}`,
				);
			}
			return { reads, reviews, outcome: { candidate: returned.candidate } };
		} catch (error) {
			return { reads, reviews, outcome: { error } };
		}
	} finally {
		await rm(root, { recursive: true, force: true });
	}
}

/**
 * Run the bundled package `slug` and return the input of the one review it asks for. It fails unless
 * the package asks exactly one review and returns that review's result unchanged.
 */
export async function runBundled(slug: string, inputs: RunInputs = {}): Promise<ReviewOptions> {
	const { review } = await runBundledReview(slug, inputs);
	return review;
}

export async function runBundledReview(
	slug: string,
	inputs: RunInputs = {},
): Promise<BundledReview> {
	const { reviews, outcome } = await runBundledProgram(slug, inputs);
	if ("error" in outcome) {
		throw outcome.error;
	}
	const [review, ...more] = reviews;
	if (review === undefined || more.length > 0) {
		throw new Error(`${slug} asked ${reviews.length} reviews; a bundled package asks exactly one`);
	}
	if (!isDeepStrictEqual(outcome.candidate, inputs.reviewed ?? REVIEWED)) {
		throw new Error(`${slug} did not return its review's result unchanged`);
	}
	return { review, candidate: outcome.candidate };
}
