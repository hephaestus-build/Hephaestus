// pi-workflow.ts — runs a workflow package for the practices that one stored run of a review checks.
//
// The program asks for steps, and each one is stored (review-steps.ts). A later attempt runs the program again from its
// start and pays for no model step again that ended well. Each practice that the program finished is staged, also when
// the program then fails. The practices with a technical failure get one retry in the same attempt.

import { createHash } from "node:crypto";
import { existsSync, readdirSync, readFileSync, statSync } from "node:fs";
import nodePath from "node:path";

import { GatewayUnavailableError } from "./gateway-connection.ts";
import { CHANGE_ROOT, readChange } from "./pi-change.ts";
import { diagnose } from "./pi-diagnostics.ts";
import type { StoredAnswer } from "./pi-question-review.ts";
import { validateChangeBasis } from "./pi-result-normalize.ts";
import {
	readAssignedInputs,
	runScope,
	startedPractices,
	type ScopeContext,
	type WorkflowReview,
} from "./pi-runner-scope.ts";
import type { StopReason as TurnStop } from "./pi-runner.ts";
import {
	StepError,
	type Json,
	type ReviewSteps,
	type StepAt,
	type StepDone,
	type StepPath,
	type StepReason,
} from "./review-steps.ts";
import {
	CANDIDATE_LIMITS,
	parseCandidate,
	type Candidate,
	type ReadReceipt,
	type StopReason,
} from "./work/practice-scripts/lib/core/contract.ts";
import {
	EvidenceReader,
	noReceipts,
	type EvidenceSources,
	type Receipts,
} from "./work/practice-scripts/lib/core/evidence-reader.ts";
import type { Assignment, WorkflowJob } from "./work/practice-scripts/lib/core/ipc.ts";
import { canonicalJson, isJsonObject } from "./work/practice-scripts/lib/core/json.ts";
import {
	reasonOf,
	UnratedError,
	z,
	type UnratedReason,
} from "./work/practice-scripts/lib/core/practice-script.ts";
import {
	checkProgramAnswer,
	withProgramReads,
	type ProgramOutcome,
} from "./work/practice-scripts/lib/core/program-host.ts";
import { forkedProgram, RETURN_MS } from "./work/practice-scripts/lib/core/script-run.ts";
import type {
	AssignmentOutcome,
	WorkflowOutcome,
} from "./work/practice-scripts/lib/core/workflow-answers.ts";
import {
	errorOf,
	runWorkflow,
	WorkflowStopError,
	type WorkflowCaller,
	type WorkflowServices,
	type WorkflowStep,
} from "./work/practice-scripts/lib/core/workflow-host.ts";

/** `run.json` of the server (`WorkflowInputs`). */
const runSchema = z.object({
	packageKey: z.string().min(1),
	packageDigest: z.string().regex(/^[0-9a-f]{64}$/u),
	identity: z.string().min(1),
	assignments: z
		.array(z.object({ key: z.string().min(1), practice: z.string().min(1), slug: z.string() }))
		.min(1),
});

const RUN_FILE = "run.json";

/** What the host needs of the package's manifest, `workflow.json`. */
const manifestSchema = z.object({
	steps: z.array(z.object({ name: z.string(), file: z.string().optional() })),
	practices: z.record(z.string(), z.object({ modelPurposes: z.array(z.string()) })),
});

/** The model purpose of an agent step (`PracticeModelPurpose.REVIEW_AGENT`). */
const REVIEW_AGENT = "review-agent";

/** One stored run of a package, with the practices that are still open and the code of the package. */
export interface WorkflowRun extends z.infer<typeof runSchema> {
	code: Readonly<Record<string, string>>;
	prompts: ReadonlyMap<string, string>;
	practices: z.infer<typeof manifestSchema>["practices"];
	/** The file of each step that is a child workflow. */
	files: ReadonlyMap<string, string | undefined>;
}

/**
 * The runs that the server staged. The runner reads them before it opens a session: `inputs/` is read-only by its file
 * modes alone, and a session runs as the same user.
 */
export function readWorkflowRuns(root: string): WorkflowRun[] {
	let places: string[];
	try {
		places = readdirSync(root);
	} catch (error) {
		if (error instanceof Error && "code" in error && error.code === "ENOENT") {
			return [];
		}
		throw error;
	}
	return places
		.toSorted((a, b) => Number(a) - Number(b))
		.map((place) => {
			const folder = nodePath.join(root, place);
			const read = (file: string) => readFileSync(nodePath.join(folder, file), "utf8");
			const files = readdirSync(folder, { recursive: true, encoding: "utf8" });
			const prompts = new Map(
				files
					.filter((path) => path.startsWith("prompts/") && path.endsWith(".md"))
					.map((path) => [path, read(path)]),
			);
			const code = files
				.filter((file) => file.endsWith(".ts"))
				.map((file) => [file.split(nodePath.sep).join("/"), read(file)] as const);
			const manifest = manifestSchema.parse(JSON.parse(read("workflow.json")));
			return {
				...runSchema.parse(JSON.parse(read(RUN_FILE))),
				practices: manifest.practices,
				files: new Map(manifest.steps.map(({ name, file }) => [name, file])),
				code: Object.fromEntries(code),
				prompts,
			};
		});
}

/** What the step of a review stores. A later attempt needs all of it to stage the answer without a session. */
const reviewOutputSchema = z.object({
	candidate: z.unknown(),
	/** The captured files that the sessions got text of, with their digests: as the host saw it, not as a model says. */
	files: z.array(z.object({ path: z.string(), sha256: z.string() })),
	/** Whether `files` names each of them. If not, no later attempt can tell that the work is the same. */
	complete: z.boolean(),
	answers: z.custom<StoredAnswer[]>((value) => Array.isArray(value)).optional(),
});

interface ReviewDone {
	decided?: boolean;
	stepPath: StepPath;
	candidate: Candidate;
	answers: StoredAnswer[] | undefined;
}

interface ReadDone {
	/** The practice that the step worked for; null when it worked for all of them. */
	key: string | null;
	receipts: readonly ReadReceipt[];
	reads: Receipts;
	notCaptured: readonly string[];
}

const STEP_REASONS: Partial<Record<UnratedReason, StepReason>> = {
	"no-access": "SOURCE_UNAVAILABLE",
	refused: "READ_DENIED",
	deadline: "TIMED_OUT",
	budget: "LIMIT",
	"too-large": "LIMIT",
	"off-format": "INVALID_OUTPUT",
	"unchecked-answer": "INVALID_OUTPUT",
};

/** The reason that the program gets. An answer that the host refused is an invalid output, and no denied read. */
export function reasonOfReview(stop: StopReason): UnratedReason {
	if (stop === "invalid-candidate") {
		return "off-format";
	}
	if (stop === "unread-evidence") {
		return "unchecked-answer";
	}
	return stop === "invalid-program" ? "error" : stop;
}

const messageOf = (error: unknown) => (error instanceof Error ? error.message : String(error));
const sha256 = (bytes: Buffer | string) => createHash("sha256").update(bytes).digest("hex");

/** Why a step failed, as the server stores it. */
export function stepReasonOf(kind: StepAt["kind"], error: unknown): StepReason {
	const code = error instanceof UnratedError ? STEP_REASONS[error.reason] : undefined;
	const failed = kind === "READ" ? "SOURCE_UNAVAILABLE" : "MODEL_FAILED";
	return code ?? (reasonOf(error) === "unavailable" ? failed : "PROGRAM_FAILED");
}

/** The value as its JSON text gives it back: without the keys that hold nothing. */
const jsonOf = (value: unknown): Json => z.json().parse(JSON.parse(canonicalJson(value)));

/** What counts for a practice: its own, and what belongs to no practice. */
const visibleTo = <T extends { key: string | null }>(done: readonly T[], key: string | null) =>
	done.filter((each) => each.key === null || each.key === key);

/** What a read step stores: which source it read and how the read ended, with a digest in place of the pattern. */
function readRecord(reader: EvidenceReader): Json {
	return jsonOf({
		reads: reader.readReceipts.map(({ pattern, ...receipt }) => ({
			...receipt,
			...(pattern === undefined ? {} : { patternDigest: sha256(pattern) }),
		})),
		notCaptured: reader.notCapturedRecords,
	});
}

/** What happens to open practices when a refusal ends the run. */
function stopOf(code: StepError["code"]): StopReason {
	return code === "ATTEMPT_ENDED" ? "error" : "refused";
}

/**
 * A place that a practice uses twice says nothing about the steps of another practice. The same is true for a step that
 * the retry of a practice asks for with another input: the server takes one input for each place in an attempt.
 */
function refusedStep(step: WorkflowStep, code: StepError["code"], retrying: boolean) {
	const message = `the server refused a step: ${code}`;
	if (
		step.assignment !== null &&
		(code === "STEP_REPEATED" || (retrying && code === "STEP_REFUSED"))
	) {
		return new UnratedError("refused", message);
	}
	return new WorkflowStopError(stopOf(code), message);
}

/** Runs one stored run of a package. Returns why its last session stopped early, if it did. */
export async function runWorkflowRun(
	context: ScopeContext,
	run: WorkflowRun,
	steps: ReviewSteps,
	turnOf: (slug: string) => { label: string; heading: string },
	hasModel: boolean,
): Promise<TurnStop | null> {
	const { cwd, paths, evidenceSources } = context.job;
	const { sourcesForPractice, jobFiles } = context.practices;
	const { records, persistence } = context;
	const deadline = context.limits.measureEnd - RETURN_MS;

	// Every practice is started first, so the program never sees one that a newer review replaced.
	const started = new Set(
		await startedPractices(
			context,
			run.assignments.map(({ slug }) => slug),
		),
	);
	const open: WorkflowRun["assignments"] = [];
	for (const assignment of run.assignments) {
		if (started.has(assignment.slug) && (await readAssignedInputs(context, assignment.slug))) {
			open.push(assignment);
		}
	}
	const [first] = open;
	const firstInputs = first && records.assignedInputs.get(first.slug);
	if (first === undefined || firstInputs === undefined) {
		return null;
	}
	const inputs = firstInputs;
	// The practices of one run have equal reads, so the sources of one are the sources of all.
	const sources: EvidenceSources = sourcesForPractice(first.slug, evidenceSources);
	const slugOf = new Map(open.map(({ key, slug }) => [key, slug]));
	const files = jobFiles(inputs, sources);
	const startedAt = performance.now();

	const reads: ReadDone[] = [];
	/** The last review of each practice. */
	const reviews = new Map<string, ReviewDone>();
	/** Each candidate that the program got, with what the host knows of it. */
	const given = new Map<Candidate, ReviewDone>();
	/** The reviews that ran in this attempt, by practice. A stored one asked no model. */
	const calls = new Map<string, number>();
	/** The practices whose review session gave no answer, or none that counts in this attempt. */
	const failedReviews = new Set<string>();
	/** Why the first failed step of each practice failed, or of the whole run at null. */
	const stepFailures = new Map<string | null, StepReason>();
	/** The practices that the program checks: all open ones, then only the ones that get their retry. */
	let inWork = open;
	let retrying = false;
	/** What ends the run of the review too: a lost gateway, or a session that did not stop. */
	let fatal: { error: unknown } | undefined;
	let lastStop: TurnStop | null = null;

	/** Whether the failure can pass. A read that failed is no such failure, but a provider that did not answer is. */
	const isTechnical = (slug: string) => {
		const stop = records.executions.get(slug)?.stopReason;
		return stop === "error" || (stop === "unavailable" && failedReviews.has(slug));
	};
	/** The end of the review is no failure of a practice, so it gives no retry and ends none. */
	const measuring = () =>
		fatal === undefined && !context.limits.measuringEnded.aborted && Date.now() < deadline;

	async function stored(
		parent: StepPath,
		step: WorkflowStep,
		at: Pick<StepAt, "kind" | "input">,
		work: (path: StepPath, stepId: string) => Promise<Json>,
	): Promise<StepDone<Json>> {
		const key = step.assignment?.key ?? null;
		try {
			return await steps.step<Json>(
				{
					...at,
					parent,
					workflowDigest: run.packageDigest,
					name: step.name,
					...(step.assignment === null ? {} : { key: step.assignment.practice }),
				},
				async (_signal, path, stepId) => {
					try {
						return await work(path, stepId);
					} catch (error) {
						const own = stepReasonOf(at.kind, error);
						const earlier = stepFailures.get(key);
						// A child workflow failed for the reason of its own step.
						const reason = at.kind === "WORKFLOW" ? (earlier ?? own) : own;
						stepFailures.set(key, earlier ?? reason);
						throw new StepError(reason, messageOf(error), { cause: error });
					}
				},
			);
		} catch (error) {
			if (error instanceof GatewayUnavailableError) {
				fatal ??= { error };
				throw new WorkflowStopError("error", error.message, { cause: error });
			}
			if (!(error instanceof StepError)) {
				throw error;
			}
			if (error.code === "CALL_UNKNOWN" && at.kind === "AGENT" && key !== null) {
				// A program can catch the refusal and ask again. The practice must still end without a result.
				records.workflowStops.set(slugOf.get(key) ?? key, "CALL_UNKNOWN");
				throw new UnratedError("refused", error.message);
			}
			if (error.stops) {
				throw refusedStep(step, error.code, retrying);
			}
			throw error.cause instanceof Error
				? error.cause
				: new UnratedError(error.code === "LIMIT" ? "too-large" : "error", error.message);
		}
	}

	const read =
		(parent: StepPath): WorkflowServices["read"] =>
		async (step, work) => {
			const receipts = noReceipts();
			const reader = new EvidenceReader(sources, receipts);
			await stored(parent, step, { kind: "READ", input: null }, async () => {
				await work({
					answer: async (request, signal) => {
						const value = await reader.answer(request, signal);
						if (
							(request.op === "grep" || request.op === "list") &&
							"truncated" in value &&
							value.truncated
						) {
							throw new UnratedError("too-large", "a search did not return everything");
						}
						return value;
					},
				});
				return readRecord(reader);
			});
			reads.push({
				key: step.assignment?.key ?? null,
				receipts: reader.readReceipts,
				reads: receipts,
				notCaptured: reader.notCapturedRecords,
			});
		};

	/** The digest of a captured file, or null when there is none to compare. */
	function digestOf(file: string): string | null {
		try {
			return sha256(readFileSync(nodePath.join(cwd, file)));
		} catch {
			return null;
		}
	}

	/** A search can name a directory, which has no digest. A path that is gone is no directory. */
	function isDirectory(file: string): boolean {
		try {
			return statSync(nodePath.join(cwd, file)).isDirectory();
		} catch {
			return false;
		}
	}

	/**
	 * Only the captured work: a session's own files in the workspace are gone in the next attempt. The list names only
	 * the files that the host could recognise in the session's calls, so not the ones that a search of a directory read.
	 */
	function capturedFiles(slug: string) {
		const git = `${paths.repositoryRoot}/.git/`;
		const pathsRead = [...(records.sessionFiles.get(slug) ?? [])]
			.filter(
				(file) =>
					[paths.contextRoot, paths.repositoryRoot, CHANGE_ROOT].some((root) =>
						file.startsWith(`${root}/`),
					) &&
					!file.startsWith(git) &&
					!isDirectory(file),
			)
			.toSorted();
		const captured = pathsRead
			.flatMap((path) => {
				const digest = digestOf(path);
				return digest === null ? [] : [{ path, sha256: digest }];
			})
			.slice(0, CANDIDATE_LIMITS.receipts);
		return { files: captured, complete: captured.length === pathsRead.length };
	}

	/** Runs today's review of this one practice, without its staging. */
	async function reviewed(slug: string, request: WorkflowReview, prompt?: string) {
		records.executions.delete(slug);
		records.sessionFiles.delete(slug);
		records.questionAnswers.delete(slug);
		context.turns.forgetRefusals(slug);
		const { label, heading } = turnOf(slug);
		try {
			calls.set(slug, (calls.get(slug) ?? 0) + 1);
			lastStop = await runScope(
				context,
				label,
				prompt === undefined ? heading : `${heading}\n\n${prompt}`,
				[slug],
				request,
			);
		} catch (error) {
			fatal ??= { error };
			throw new WorkflowStopError("error", messageOf(error), { cause: error });
		}
		const execution = records.executions.get(slug);
		if (execution?.candidate !== undefined) {
			return jsonOf({
				candidate: execution.candidate,
				...capturedFiles(slug),
				answers: records.questionAnswers.get(slug),
			});
		}
		// An explicit stop is a finished answer. A resumed run must not ask the model again.
		if (execution?.stopReason === "no-access") {
			return { skipped: "no-access" };
		}
		const stop = execution?.stopReason ?? "deadline";
		failedReviews.add(slug);
		throw new UnratedError(
			reasonOfReview(stop),
			execution?.error ?? "the review ended before it started",
		);
	}

	const review =
		(parent: StepPath): WorkflowServices["review"] =>
		async (step, options, signal) => {
			const { key } = step.assignment;
			const slug = slugOf.get(key);
			if (slug === undefined) {
				throw new Error("this run has no such assignment");
			}
			const { practice } = step.assignment;
			// The review froze no model for it, so the gateway would refuse each call of a session.
			if (!hasModel) {
				throw new UnratedError("refused", "this run has no review model");
			}
			const prompt = step.prompt === undefined ? undefined : run.prompts.get(step.prompt);
			if (step.prompt !== undefined && (prompt?.trim() ?? "") === "") {
				throw new UnratedError("refused", "the package has no such prompt");
			}
			if (run.practices[practice]?.modelPurposes.includes(REVIEW_AGENT) !== true) {
				throw new UnratedError(
					"refused",
					`workflow.json lists no model purpose ${REVIEW_AGENT} for ${practice}`,
				);
			}
			const attempt = { ran: false };
			const done = await stored(
				parent,
				step,
				// The session text is built from the assigned inputs, so they count beside what the program gives.
				{
					kind: "AGENT",
					input: jsonOf({
						assignment: key,
						inputs: records.assignedInputs.get(slug),
						options,
						prompt: step.prompt,
					}),
				},
				async (_path, stepId) => {
					attempt.ran = true;
					return reviewed(slug, { options, signal, stepId }, prompt);
				},
			);
			if (isJsonObject(done.output) && done.output.skipped === "no-access") {
				throw new UnratedError("no-access", "the practice needs an unread issue");
			}
			const unusable = (message: string) => {
				failedReviews.add(slug);
				return new UnratedError("refused", message);
			};
			const output = reviewOutputSchema.parse(done.output);
			const parsed = parseCandidate(output.candidate);
			if (!parsed.ok) {
				throw unusable(`the stored review is not valid: ${parsed.reasonCode}`);
			}
			// No session ran, so what the stored one read counts only while the copy still holds the same files.
			if (
				!attempt.ran &&
				(!output.complete || output.files.some((file) => digestOf(file.path) !== file.sha256))
			) {
				throw unusable(
					output.complete
						? "a file that the stored review read is not the same in the captured work"
						: "the stored review does not name each file that it read",
				);
			}
			const result = {
				stepPath: done.path,
				candidate: parsed.candidate,
				answers: output.answers,
			};
			reviews.set(key, result);
			return shownOf(result);
		};
	function shownOf(result: ReviewDone) {
		const { candidate } = result;
		// The host keeps the receipts: they name files, and the program has no use for them.
		const shown = parseCandidate({
			...candidate,
			coverage: { ...candidate.coverage, receipts: [] },
		});
		if (!shown.ok) {
			throw new UnratedError("refused", `the review is not valid: ${shown.reasonCode}`);
		}
		given.set(shown.candidate, result);
		return shown.candidate;
	}

	function endOf(
		slug: string,
		result: Pick<ProgramOutcome, "status" | "stopReason"> &
			Partial<Pick<ProgramOutcome, "candidate" | "readReceipts" | "error">>,
	): void {
		const { coverage } = result.candidate ?? {};
		records.executions.set(slug, {
			...result,
			program: { kind: "custom", digest: run.packageDigest },
			calls: { review: calls.get(slug) ?? 0 },
			coverageReached: {
				reads: coverage?.reads ?? 0,
				truncatedReads: coverage?.truncatedReads ?? 0,
				failedReads: coverage?.failedReads ?? 0,
			},
			startedAt,
			durationMs: Math.round(performance.now() - startedAt),
		});
	}
	/** Whether the refused answer of the program lacks evidence that nobody read. */
	function noteUnread(slug: string, stopReason: StopReason) {
		if (stopReason === "unread-evidence") {
			records.unreadEvidence.add(slug);
		} else {
			records.unreadEvidence.delete(slug);
		}
	}
	function failed(slug: string, reason: StopReason, error: string) {
		// The server refuses the whole submission for an unread issue that the capture does not name.
		const stopReason =
			reason === "no-access" && !context.practices.canReportUnreadIssue(slug)
				? "invalid-program"
				: reason;
		if (stopReason !== "error" && !failedReviews.has(slug) && !records.workflowStops.has(slug)) {
			records.workflowStops.set(slug, "WORKFLOW_FAILED");
		}
		endOf(slug, { status: "failed", stopReason, error });
	}

	function programReads(key: string) {
		const own = visibleTo(reads, key);
		const total = noReceipts();
		for (const each of own) {
			total.reads += each.reads.reads;
			total.truncatedReads += each.reads.truncatedReads;
			total.failedReads += each.reads.failedReads;
		}
		return { own, total };
	}
	/** Keeps the result of one practice, or why it has none. */
	function keep({ key, slug }: Assignment & { slug: string }, end: AssignmentOutcome | undefined) {
		if (end?.status !== "answered") {
			failed(slug, end?.failure.stopReason ?? "error", end?.failure.error ?? "no outcome");
			return;
		}
		const done = given.get(end.candidate);
		if (done === undefined) {
			failed(slug, "invalid-candidate", "no step returned this candidate");
			return;
		}
		let { candidate } = done;
		if (done.decided !== true) {
			const { own, total } = programReads(key);
			const checked = withProgramReads(
				candidate,
				total,
				own.flatMap(({ receipts }) => receipts),
			);
			if ("error" in checked) {
				noteUnread(slug, checked.stopReason);
				failed(slug, checked.stopReason, checked.error);
				return;
			}
			candidate = checked.candidate;
		}
		const readReceipts = candidate.coverage.receipts;
		endOf(slug, { status: "ok", stopReason: null, candidate, readReceipts });
		if (done.answers === undefined) {
			records.questionAnswers.delete(slug);
		} else {
			records.questionAnswers.set(slug, done.answers);
		}
		records.resultSteps.set(slug, done.stepPath);
		records.assignmentReceipts.set(slug, readReceipts);
		records.reviewState.set(slug, candidate);
	}

	/** Runs `workflow.ts`, or the file of a child workflow for its caller. */
	async function runFile(
		parent: StepPath,
		child?: WorkflowJob["child"],
		caller?: WorkflowCaller,
	): Promise<WorkflowOutcome> {
		return runWorkflow(
			{
				code: run.code,
				child,
				kind: inputs.kind,
				item: inputs.item,
				files,
				scope:
					inputs.scope.kind === "SCAN"
						? {
								kind: "SCAN",
								item: { path: inputs.scope.item.path },
								version: inputs.scope.version,
								commit: files?.head.commit,
							}
						: {
								kind: "ITEM",
								version: inputs.scope.version,
								baseVersion: inputs.scope.baseVersion,
							},
				origin: inputs.review.origin,
				event: inputs.review.event,
				assignments: inWork,
				deadline,
			},
			{
				start: forkedProgram,
				read: read(parent),
				review: review(parent),
				workflow: async (step, input, from) => {
					const { name, file } = step;
					if (run.files.get(name) !== file) {
						throw new UnratedError("refused", "workflow.json names another file for this step");
					}
					let value: unknown;
					await stored(parent, step, { kind: "WORKFLOW", input: null }, async (path) => {
						const outcome = await runFile(path, { file, input }, from);
						if (outcome.failure !== undefined) {
							// The time of the child is the time of its caller, which can stop it first.
							throw Date.now() < deadline
								? errorOf(outcome.failure)
								: new UnratedError("deadline", outcome.failure.error);
						}
						({ value } = outcome);
						return { completed: true };
					});
					return value;
				},
				decide: async (step, value) => {
					const { key } = step.assignment;
					const slug = slugOf.get(key);
					if (slug === undefined) {
						throw new Error("this run has no such assignment");
					}
					const prior = reviews.get(key);
					const done = await stored(parent, step, { kind: "CODE", input: null }, async () => {
						const { own, total } = programReads(key);
						const reader = new EvidenceReader(sources, total);
						const coverage = prior?.candidate.coverage;
						const edited = isJsonObject(value) && "coverage" in value;
						if (
							edited &&
							(coverage === undefined ||
								canonicalJson(value.coverage) !== canonicalJson({ ...coverage, receipts: [] }))
						) {
							throw new UnratedError("off-format", "the program changed the coverage");
						}
						const checked = checkProgramAnswer(
							edited ? { ...value, coverage } : value,
							inputs.scope,
							files,
							{
								reader: {
									readReceipts: own.flatMap((each) => each.receipts),
									notCapturedRecords: own.flatMap((each) => each.notCaptured),
									allowsCitation: (citation) => reader.allowsCitation(citation),
								},
								receipts: total,
								...context.practices.requiredSourcesOf(slug),
							},
							prior ? [prior.candidate] : [],
						);
						if ("error" in checked) {
							noteUnread(slug, checked.stopReason);
							throw new UnratedError(reasonOfReview(checked.stopReason), checked.error);
						}
						const diff = existsSync(`${cwd}/${CHANGE_ROOT}/diff.patch`)
							? readFileSync(`${cwd}/${CHANGE_ROOT}/diff.patch`, "utf8")
							: "";
						const range = readChange(context.job.inputPaths.contextRoot);
						try {
							validateChangeBasis(checked.candidate, diff, range);
						} catch (error) {
							throw new UnratedError("off-format", messageOf(error));
						}
						return jsonOf({ candidate: checked.candidate });
					});
					const storedCandidate = parseCandidate(
						reviewOutputSchema.pick({ candidate: true }).parse(done.output).candidate,
					);
					if (!storedCandidate.ok) {
						throw new UnratedError("off-format", "invalid stored decision");
					}
					return shownOf({
						candidate: storedCandidate.candidate,
						stepPath: done.path,
						answers: prior?.answers,
						decided: true,
					});
				},
				signal: caller?.signal ?? context.limits.measuringEnded,
				// A program can log what it read, so its lines leave the sandbox only as a length.
				log: (line) => {
					diagnose("practice.program_log", { chars: line.length });
				},
			},
			caller,
		);
	}

	/** Runs the program for these practices. Returns the ones with a technical failure while the review goes on. */
	async function check(parent: StepPath, assignments: WorkflowRun["assignments"]) {
		inWork = assignments;
		const outcome = await runFile(parent);
		for (const assignment of assignments) {
			keep(assignment, outcome.outcomes.get(assignment.key));
		}
		const failures =
			outcome.failure?.stops === true || !measuring()
				? []
				: assignments.filter(({ slug }) => isTechnical(slug));
		return { outcome, failures };
	}
	async function runProgram(parent: StepPath): Promise<Json> {
		let { outcome, failures } = await check(parent, open);
		const retried = failures.length;
		if (retried > 0) {
			retrying = true;
			steps.again(parent);
			reads.length = 0;
			reviews.clear();
			failedReviews.clear();
			stepFailures.clear();
			for (const { slug } of failures) {
				records.unreadEvidence.delete(slug);
			}
			({ outcome, failures } = await check(parent, failures));
			for (const { slug } of failures) {
				records.failedAgain.add(slug);
			}
		}
		const answered = open.filter(({ slug }) => records.reviewState.has(slug)).length;
		diagnose("workflow.finished", {
			practices: open.length,
			answered,
			retried,
			program_stop: outcome.failure?.stopReason,
			error_chars: outcome.failure?.error.length,
		});
		persistence.persistReviewState();
		persistence.maybeWriteResultFile();
		persistence.persistPracticeCoverage();
		persistence.persistRecordedNotes();
		await stageAll();
		if (fatal !== undefined) {
			throw fatal.error;
		}
		return { answered };
	}

	/**
	 * The root step succeeds only when each practice of the run has its end, also one whose inputs the host could not
	 * read: then no later attempt runs the program again.
	 */
	async function stageAll(): Promise<void> {
		const left: WorkflowRun["assignments"] = [];
		for (const assignment of run.assignments) {
			try {
				if (!(await persistence.stageEnded(assignment.slug))) {
					left.push(assignment);
				}
			} catch (error) {
				fatal ??= { error };
				throw error;
			}
		}
		const [next] = left;
		if (next !== undefined && fatal === undefined) {
			throw new StepError(openReason(next), `${left.length} practices of this run have no end yet`);
		}
	}
	/** Why a practice stays open: its own failed step, or else the one that ended the program. */
	function openReason({ key, slug }: WorkflowRun["assignments"][number]): StepReason {
		const stop = records.executions.get(slug)?.stopReason;
		if (stop === "deadline") {
			return "TIMED_OUT";
		}
		return (
			stepFailures.get(key) ??
			// A failed read leaves no practice open.
			[...stepFailures.values()].findLast((reason) => reason !== "SOURCE_UNAVAILABLE") ??
			"PROGRAM_FAILED"
		);
	}

	const program = { ended: false };
	try {
		await steps.step<Json>(
			{
				workflowDigest: run.packageDigest,
				name: run.packageKey,
				kind: "WORKFLOW",
				key: run.identity,
				input: null,
			},
			async (_signal, path) => {
				try {
					return await runProgram(path);
				} finally {
					program.ended = true;
				}
			},
		);
	} catch (error) {
		if (fatal !== undefined) {
			throw fatal.error;
		}
		if (program.ended && error instanceof GatewayUnavailableError) {
			// Only the end of the root step was not stored: each practice already has its end, or it stays open.
			return lastStop;
		}
		if (!(error instanceof StepError)) {
			throw error;
		}
		if (error.stops) {
			for (const { slug } of open.filter((each) => !records.executions.has(each.slug))) {
				failed(slug, stopOf(error.code), `the server refused a step: ${error.code}`);
				await persistence.stageEnded(slug);
			}
		}
	}
	for (const { slug } of open.filter((each) => !records.executions.has(each.slug))) {
		failed(slug, "error", "the run of the package had ended before this practice did");
	}
	return lastStop;
}
