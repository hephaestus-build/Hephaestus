// pi-workflow.ts — runs a workflow package for the practices that one stored run of a review checks.
//
// The program asks for steps. Each one is stored (review-steps.ts), so a later attempt goes on after the steps that
// ended well and pays for none of them again. What the program hands over with `ctx.answer` is staged practice by
// practice, also when the program then fails.

import { createHash } from "node:crypto";
import { readdirSync, readFileSync, statSync } from "node:fs";
import nodePath from "node:path";

import { GatewayUnavailableError } from "./gateway-connection.ts";
import { CHANGE_ROOT } from "./pi-change.ts";
import { diagnose } from "./pi-diagnostics.ts";
import type { StoredAnswer } from "./pi-question-review.ts";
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
import type { Assignment } from "./work/practice-scripts/lib/core/ipc.ts";
import { canonicalJson } from "./work/practice-scripts/lib/core/json.ts";
import {
	reasonOf,
	UnratedError,
	z,
	type UnratedReason,
} from "./work/practice-scripts/lib/core/practice-script.ts";
import {
	withProgramReads,
	type ProgramOutcome,
} from "./work/practice-scripts/lib/core/program-host.ts";
import { forkedProgram, RETURN_MS } from "./work/practice-scripts/lib/core/script-run.ts";
import type { AssignmentOutcome } from "./work/practice-scripts/lib/core/workflow-answers.ts";
import {
	runWorkflow,
	WorkflowStopError,
	type WorkflowServices,
	type WorkflowStep,
} from "./work/practice-scripts/lib/core/workflow-host.ts";

/** `run.json` of the server (`WorkflowInputs`). */
const runSchema = z.object({
	packageKey: z.string().min(1),
	packageDigest: z.string().regex(/^[0-9a-f]{64}$/u),
	identity: z.string().min(1),
	/** The names that a step of the run can have. The server refuses each other one too. */
	steps: z.array(z.string()).min(1),
	assignments: z
		.array(z.object({ key: z.string().min(1), practice: z.string().min(1), slug: z.string() }))
		.min(1),
});

const RUN_FILE = "run.json";

/** What the host needs of the package's manifest, `workflow.json`. */
const manifestSchema = z.object({
	practices: z.record(z.string(), z.object({ modelPurposes: z.array(z.string()) })),
});

/** The model purpose of an agent step (`PracticeModelPurpose.REVIEW_AGENT`). */
const REVIEW_AGENT = "review-agent";

/** One stored run of a package, with the practices that are still open and the code of the package. */
export interface WorkflowRun extends z.infer<typeof runSchema> {
	code: Readonly<Record<string, string>>;
	practices: z.infer<typeof manifestSchema>["practices"];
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
			const code = readdirSync(folder, { recursive: true, encoding: "utf8" })
				.filter((file) => file.endsWith(".ts"))
				.map((file) => [file.split(nodePath.sep).join("/"), read(file)] as const);
			return {
				...runSchema.parse(JSON.parse(read(RUN_FILE))),
				...manifestSchema.parse(JSON.parse(read("workflow.json"))),
				code: Object.fromEntries(code),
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
	stepPath: StepPath;
	candidate: Candidate;
	answers: StoredAnswer[] | undefined;
}

interface ReadDone {
	/** The practice that the step worked for; null when it worked for all of them. */
	key: string | null;
	receipts: readonly ReadReceipt[];
	reads: Receipts;
}

const STEP_REASONS: Partial<Record<UnratedReason, StepReason>> = {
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

/** Two reads that run together end in any order, so the order of a record says nothing. */
const inOrder = <T>(values: readonly T[]) =>
	values
		.map((value) => ({ value, text: canonicalJson(value) }))
		.toSorted((a, b) => (a.text < b.text ? -1 : Number(a.text > b.text)))
		.map(({ value }) => value);

/** What a read step stores: which source it read, how the read ended, and digests in place of text. */
function readRecord(reader: EvidenceReader): Json {
	return jsonOf({
		reads: inOrder(
			reader.readReceipts.map(({ pattern, ...receipt }) => ({
				...receipt,
				...(pattern === undefined ? {} : { patternDigest: sha256(pattern) }),
			})),
		),
		notCaptured: inOrder(reader.notCapturedRecords),
	});
}

/**
 * Why the practices of a run have no answer when the server refuses a step. A changed, expired or repeated step gets the
 * same answer in each attempt, so it ends them. After any other refusal they stay open.
 */
function stopOf(error: StepError): StopReason {
	if (error.code === "ATTEMPT_ENDED") {
		return "unavailable";
	}
	return error.code === "STEP_REFUSED" ? "error" : "refused";
}

/** Runs one stored run of a package. Returns why its last session stopped early, if it did. */
export async function runWorkflowRun(
	context: ScopeContext,
	run: WorkflowRun,
	steps: ReviewSteps,
	turnOf: (slug: string) => { label: string; heading: string },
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
	const startedAt = performance.now();

	/** Ended steps, for the ones after them: a practice's own, and those of no practice. */
	const ended: { key: string | null; path: StepPath }[] = [];
	const reads: ReadDone[] = [];
	/** Each review by the text of the candidate that the program got for it. */
	const reviews = new Map<string, Map<string, ReviewDone>>();
	/** The reviews that ran in this attempt, by practice. A stored one asked no model. */
	const calls = new Map<string, number>();
	/** What ends the run of the review too: a lost gateway, or a session that did not stop. */
	let fatal: { error: unknown } | undefined;
	let lastStop: TurnStop | null = null;

	async function stored(
		parent: StepPath,
		step: WorkflowStep,
		at: Pick<StepAt, "kind" | "input">,
		work: (stepId: string) => Promise<Json>,
	): Promise<StepDone<Json>> {
		const key = step.assignment?.key ?? null;
		if (!run.steps.includes(step.name)) {
			// The name stays out of the message: the program can make it from the work.
			throw new UnratedError("refused", "workflow.json does not list this step");
		}
		try {
			const done = await steps.step<Json>(
				{
					...at,
					parent,
					workflowDigest: run.packageDigest,
					name: step.name,
					...(step.assignment === null ? {} : { key: step.assignment.practice }),
					dependsOn: visibleTo(ended, key).map(({ path }) => path),
				},
				async (_signal, _path, stepId) => {
					try {
						return await work(stepId);
					} catch (error) {
						throw new StepError(stepReasonOf(at.kind, error), messageOf(error), { cause: error });
					}
				},
			);
			ended.push({ key, path: done.path });
			return done;
		} catch (error) {
			if (error instanceof GatewayUnavailableError) {
				fatal ??= { error };
				throw new WorkflowStopError("unavailable", error.message, { cause: error });
			}
			if (!(error instanceof StepError)) {
				throw error;
			}
			if (error.stops) {
				throw new WorkflowStopError(stopOf(error), `the server refused a step: ${error.code}`);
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
			const attempt = { ran: false };
			const readNow = async () => {
				attempt.ran = true;
				await work(reader);
				return readRecord(reader);
			};
			const done = await stored(parent, step, { kind: "READ", input: null }, readNow);
			// The program needs the text again, and no step stores it. The host reads the same captured copy.
			if (!attempt.ran && canonicalJson(await readNow()) !== canonicalJson(done.output)) {
				throw new WorkflowStopError("refused", "the server refused a step: STEP_CHANGED");
			}
			reads.push({
				key: step.assignment?.key ?? null,
				receipts: reader.readReceipts,
				reads: receipts,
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
		const captured = [...(records.sessionFiles.get(slug) ?? [])]
			.filter(
				(file) =>
					[paths.contextRoot, paths.repositoryRoot, CHANGE_ROOT].some((root) =>
						file.startsWith(`${root}/`),
					) &&
					!file.startsWith(git) &&
					!isDirectory(file),
			)
			.toSorted();
		const files = captured
			.flatMap((path) => {
				const digest = digestOf(path);
				return digest === null ? [] : [{ path, sha256: digest }];
			})
			.slice(0, CANDIDATE_LIMITS.receipts);
		return { files, complete: files.length === captured.length };
	}

	/** Runs today's review of this one practice, without its staging. */
	async function reviewed(slug: string, { options, signal, stepId }: WorkflowReview) {
		records.executions.delete(slug);
		records.sessionFiles.delete(slug);
		records.questionAnswers.delete(slug);
		context.turns.forgetRefusals(slug);
		const { label, heading } = turnOf(slug);
		try {
			calls.set(slug, (calls.get(slug) ?? 0) + 1);
			lastStop = await runScope(context, label, heading, [slug], { options, signal, stepId });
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
		const stop = execution?.stopReason ?? "deadline";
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
				// Two practices can name one check of the package, and then their steps have one place. The assignment keeps
				// the answer to one from the other.
				{ kind: "AGENT", input: jsonOf({ assignment: key, options }) },
				async (stepId) => {
					attempt.ran = true;
					return reviewed(slug, { options, signal, stepId });
				},
			);
			const output = reviewOutputSchema.parse(done.output);
			const parsed = parseCandidate(output.candidate);
			if (!parsed.ok) {
				throw new UnratedError("refused", `the stored review is not valid: ${parsed.reasonCode}`);
			}
			// No session ran, so what the stored one read counts only while the copy still holds the same files.
			if (
				!attempt.ran &&
				(!output.complete || output.files.some((file) => digestOf(file.path) !== file.sha256))
			) {
				throw new UnratedError(
					"refused",
					output.complete
						? "a file that the stored review read is not the same in the captured work"
						: "the stored review does not name each file that it read",
				);
			}
			const { candidate } = parsed;
			// The host keeps the receipts: they name files, and the program has no use for them.
			const shown = parseCandidate({
				...candidate,
				coverage: { ...candidate.coverage, receipts: [] },
			});
			if (!shown.ok) {
				throw new UnratedError("refused", `the review is not valid: ${shown.reasonCode}`);
			}
			const known = reviews.get(key) ?? new Map<string, ReviewDone>();
			known.set(canonicalJson(shown.candidate), {
				stepPath: done.path,
				candidate,
				answers: output.answers,
			});
			reviews.set(key, known);
			return shown.candidate;
		};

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
	const failed = (slug: string, stopReason: StopReason, error: string) =>
		endOf(slug, { status: "failed", stopReason, error });

	/** Keeps what the program answered for one practice, or why it has no answer. */
	function keep({ key, slug }: Assignment & { slug: string }, end: AssignmentOutcome | undefined) {
		if (end?.status === "refused") {
			records.workflowAnswers.set(slug, { refused: end.reason });
			failed(slug, "invalid-candidate", `the program's answer does not count: ${end.reason}`);
			return;
		}
		if (end?.status !== "answered") {
			failed(slug, end?.failure.stopReason ?? "error", end?.failure.error ?? "no outcome");
			return;
		}
		const done = reviews.get(key)?.get(canonicalJson(end.candidate));
		const own = visibleTo(reads, key);
		const total = noReceipts();
		for (const each of own) {
			total.reads += each.reads.reads;
			total.truncatedReads += each.reads.truncatedReads;
			total.failedReads += each.reads.failedReads;
		}
		const candidate =
			done &&
			withProgramReads(
				done.candidate,
				total,
				own.flatMap(({ receipts }) => receipts),
			);
		if (done === undefined || candidate == null) {
			failed(slug, "too-large", "the reads of the program and the review exceed the proof bound");
			return;
		}
		const readReceipts = candidate.coverage.receipts;
		endOf(slug, { status: "ok", stopReason: null, candidate, readReceipts });
		if (done.answers === undefined) {
			records.questionAnswers.delete(slug);
		} else {
			records.questionAnswers.set(slug, done.answers);
		}
		records.workflowAnswers.set(slug, { stepPath: done.stepPath });
		records.assignmentReceipts.set(slug, readReceipts);
		records.reviewState.set(slug, candidate);
	}

	async function runProgram(parent: StepPath): Promise<Json> {
		const outcome = await runWorkflow(
			{
				code: run.code,
				kind: inputs.kind,
				item: inputs.item,
				files: jobFiles(inputs, sources),
				assignments: open,
				deadline,
			},
			{
				start: forkedProgram,
				read: read(parent),
				review: review(parent),
				signal: context.limits.measuringEnded,
				// A program can log what it read, so its lines leave the sandbox only as a length.
				log: (line) => {
					diagnose("practice.program_log", { chars: line.length });
				},
			},
		);
		for (const assignment of open) {
			keep(assignment, outcome.outcomes.get(assignment.key));
		}
		const answered = open.filter(({ slug }) => records.reviewState.has(slug)).length;
		diagnose("workflow.finished", {
			practices: open.length,
			answered,
			unknown_answers: outcome.unknownAnswers,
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
		return { answered, unknownAnswers: outcome.unknownAnswers };
	}

	/**
	 * The root step succeeds only when each practice of the run has its end, also one whose inputs the host could not
	 * read: then no later attempt runs the program again.
	 */
	async function stageAll(): Promise<void> {
		let left = 0;
		for (const { slug } of run.assignments) {
			try {
				left += (await persistence.stageEnded(slug)) ? 0 : 1;
			} catch (error) {
				fatal ??= { error };
				throw error;
			}
		}
		if (left > 0 && fatal === undefined) {
			throw new StepError("PROGRAM_FAILED", `${left} practices of this run have no end yet`);
		}
	}

	const program = { ended: false };
	try {
		// The practices that are still open are no input: a second attempt with fewer of them is the same run.
		await steps.step<Json>(
			{
				workflowDigest: run.packageDigest,
				name: run.packageKey,
				kind: "WORKFLOW",
				key: run.identity,
				input: { package: run.packageDigest, identity: run.identity },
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
				failed(slug, stopOf(error), `the server refused a step: ${error.code}`);
				await persistence.stageEnded(slug);
			}
		}
	}
	for (const { slug } of open.filter((each) => !records.executions.has(each.slug))) {
		failed(slug, "unavailable", "the run of the package had ended before this practice did");
	}
	return lastStop;
}
