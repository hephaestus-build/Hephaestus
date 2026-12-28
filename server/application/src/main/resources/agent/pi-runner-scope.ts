import { existsSync, mkdirSync, readFileSync, writeFileSync } from "node:fs";

import {
	type AgentSession,
	type createAgentSession,
	defineTool,
} from "@earendil-works/pi-coding-agent";

import { startPractice } from "./pi-admitted-results.ts";
import { CHANGE_ROOT, readChange } from "./pi-change.ts";
import { type DiagnosticValue, diagnose, errorKind } from "./pi-diagnostics.ts";
import {
	type DiffIndex,
	callsNeeded,
	scopeOpening,
	scopeTool,
	SCOPE_TOOL,
} from "./pi-diff-scope.ts";
import { errorText } from "./pi-error-text.ts";
import type { CitableText } from "./pi-folder-index.ts";
import type { PracticeCoverage } from "./pi-practice-coverage.ts";
import { ProblemDrafts } from "./pi-problem-drafts.ts";
import {
	ANSWER_TOOL,
	type KeepRefusal,
	type PracticeQuestion,
	type QuestionAnswer,
	type StoredAnswer,
	reviewByQuestions,
} from "./pi-question-review.ts";
import { validateChangeBasis } from "./pi-result-normalize.ts";
import { RESULT_TOOL_NAMES } from "./pi-result-tools.ts";
import type { BriefSource, buildBrief } from "./pi-review-brief.ts";
import { type Work, canReadBeforeSubmitting, spent, workOf } from "./pi-review-turns.ts";
import { addAssistantUsage, type UsageLedger } from "./pi-runner-usage.ts";
import type {
	ActiveReview,
	RequiredSourceTrace,
	ReviewSessionState,
	StopReason,
	TurnDemand,
	TurnTrace,
} from "./pi-runner.ts";
import { abortSession, scheduleDeadline } from "./pi-session-lifecycle.ts";
import { SessionReads, type SessionTree } from "./pi-session-reads.ts";
import type { taskPaths } from "./pi-task-paths.ts";
import { hasText } from "./pi-text.ts";
import { prepareTurnText } from "./pi-turn-context.ts";
import type { StepPath } from "./review-steps.ts";
import { DIFF_SOURCE, TREE_SOURCE } from "./work/practice-scripts/kits/scm/sources.ts";
import type {
	Candidate,
	PracticeInputs,
	ReadReceipt,
	ReviewOptions,
} from "./work/practice-scripts/lib/core/contract.ts";
import {
	EvidenceReader,
	noReceipts,
	type EvidenceSources,
	type Receipts,
} from "./work/practice-scripts/lib/core/evidence-reader.ts";
import type { JobFiles } from "./work/practice-scripts/lib/core/ipc.ts";
import { renderReviewInput, resolveLeads } from "./work/practice-scripts/lib/core/leads.ts";
import {
	UnratedError,
	type UnratedReason,
} from "./work/practice-scripts/lib/core/practice-script.ts";
import {
	notReached as notReachedOutcome,
	runPracticeReview,
	type ProgramOutcome,
	type ProgramSources,
} from "./work/practice-scripts/lib/core/program-host.ts";
import type { PracticeIndexEntry } from "./work/practice-scripts/lib/core/runtime-inputs.ts";
import type { InputReader } from "./work/practice-scripts/lib/core/script-inputs.ts";
import { abortReasonOf, RETURN_MS } from "./work/practice-scripts/lib/core/script-run.ts";

type CustomTools = NonNullable<
	NonNullable<Parameters<typeof createAgentSession>[0]>["customTools"]
>;

/** What the review job fixed before its first scope started. */
export interface ScopeJob {
	cwd: string;
	/** The task's paths, relative to the workspace. */
	paths: ReturnType<typeof taskPaths>;
	/** The task's paths, resolved against the workspace. */
	inputPaths: ReturnType<typeof taskPaths>;
	reviewInputRoot: string;
	proxy: { url: string; token: string; claim: Readonly<Record<string, string>> };
	practiceIndex: readonly PracticeIndexEntry[];
	evidenceSources: EvidenceSources;
	diff?: DiffIndex;
	sourceFileSources: ReadonlyMap<string, string>;
	completeSourceKinds: ReadonlySet<string>;
	capturedTexts: CitableText[];
	inputReader: InputReader;
	recordNudge: string;
	abortSettleMs: number;
}

/** What one practice may spend, and until when the run measures. */
export interface ScopeLimits {
	perPracticeWork: Work;
	measureEnd: number;
	/** Aborts when the run stops measuring. */
	measuringEnded: AbortSignal;
	/** Until it aborts, a gateway call waits out a refused connection (gateway-connection.ts). */
	gatewayPatience: () => AbortSignal;
}

/** What the job knows about each practice, by its slug. */
export interface ScopePractices {
	practiceAt: (slug: string) => number | undefined;
	briefOf: (slug: string) => ReturnType<typeof buildBrief>;
	questionsOf: (slug: string) => readonly PracticeQuestion[] | undefined;
	sourcesForPractice: (slug: string, sources: EvidenceSources) => EvidenceSources;
	requiredSourcesOf: (slug: string) => ProgramSources;
	/** Whether the practice reads linked issues and the capture names one that nobody read. */
	canReportUnreadIssue: (slug: string) => boolean;
	jobFiles: (inputs: PracticeInputs, evidence: EvidenceSources) => JobFiles | null;
	practiceTurnText: (heading: string, slug: string, brief: string, prepared: string) => string;
	buildReviewResultTools: (review: ActiveReview) => CustomTools;
	questionTurnText: (
		heading: string,
		slug: string,
		brief: string,
		questions: readonly PracticeQuestion[],
		index: number,
		earlier: readonly QuestionAnswer[],
		correction: string | null,
		prepared: string,
	) => string;
	buildAnswerTools: (
		slug: string,
		onAnswer: (answer: QuestionAnswer | "no-access" | null) => void,
	) => CustomTools;
	/** Checks a derived result as submit_result would. Null: it holds; else why not. Throws when it cannot check. */
	checkDerived: (review: ActiveReview, raw: Record<string, unknown>) => Promise<string | null>;
	/**
	 * Keeps a derived result through submit_result's path. Null: the review's draft holds it; else the refusal that a
	 * correction answers. Throws when its check did not finish.
	 */
	submitDerived: (
		review: ActiveReview,
		raw: Record<string, unknown>,
	) => Promise<KeepRefusal | null>;
	citedSourceKinds: (slug: string, citations: readonly Record<string, unknown>[]) => string[];
}

/** What the run has recorded for each practice. Every scope writes to the same records. */
export interface ScopeRecords {
	reviewState: Map<string, Candidate>;
	executions: Map<string, ProgramOutcome>;
	assignedInputs: Map<string, PracticeInputs>;
	assignmentReceipts: Map<string, readonly ReadReceipt[]>;
	blockedPractices: Map<string, UnratedReason>;
	/** Practices whose last submission the host could not check, and why. */
	hostCheckFailures: Map<string, "verification_timeout" | "host_check_failed">;
	skippedPractices: Set<string>;
	/** runner-debug.json's required brief sources of each practice. */
	practiceSources: Record<string, RequiredSourceTrace[]>;
	/** The files that the review sessions of a practice got text of, as the host saw it, relative to the workspace. */
	sessionFiles: Map<string, Set<string>>;
	/** The answers to a practice's questions, staged beside its result for a trial. */
	questionAnswers: Map<string, StoredAnswer[]>;
	/** The stored step that a workflow package has the result of a practice from. */
	resultSteps: Map<string, StepPath>;
	/** Why a practice of a workflow package has no result, if no review session is the cause. */
	workflowStops: Map<string, "WORKFLOW_FAILED" | "CALL_UNKNOWN">;
	unreadEvidence: Set<string>;
	/** The practices of a workflow package that failed again after their one retry. No later attempt tries them. */
	failedAgain: Set<string>;
}

/** Writes the records to the output directory, and stages a practice that ended. */
export interface ScopePersistence {
	persistReviewState: () => void;
	maybeWriteResultFile: () => boolean;
	persistPracticeCoverage: () => PracticeCoverage;
	persistRecordedNotes: () => void;
	/** Whether the practice now has its end. Without one, it stays open for another attempt. */
	stageEnded: (practiceSlug: string) => Promise<boolean>;
}

/** The trace of the scope's turn, and the guards that end it. */
export interface ScopeTurns {
	placeOf: (label: string) => Record<string, DiagnosticValue>;
	openTurnTrace: (label: string, budget: Work, demand: TurnDemand) => TurnTrace;
	closeTurnTrace: (trace: TurnTrace) => void;
	stopTurn: (reason: StopReason) => void;
	owedPractices: (slugs?: readonly string[]) => string[];
	sessionFacts: (slug: string) => { usage: UsageLedger };
	countRefusal: (slug: string) => void;
	/** Forgets the refusals and corrections of a practice, so its next review in a workflow starts with none. */
	forgetRefusals: (slug: string) => void;
}

export interface OpenedSession {
	session: AgentSession;
	unsubscribe: () => void;
}

/** Opens and stops the native sessions that review a practice. */
export interface ScopeSessions {
	sessionState: () => ReviewSessionState;
	openSession: (tools: string[], customTools: CustomTools | undefined) => Promise<OpenedSession>;
	closeSession: (opened: OpenedSession) => Promise<void>;
	settleSession: (session: AgentSession, label: string, maxMs: number) => Promise<boolean>;
	/**
	 * The first native session that did not stop. Every scope shares it, and a scope that finds it
	 * set throws it.
	 */
	stopFailure: { error: Error | null };
}

/** What a scope needs from its review job. The runner builds it once, and every scope shares it. */
export interface ScopeContext {
	job: ScopeJob;
	limits: ScopeLimits;
	practices: ScopePractices;
	records: ScopeRecords;
	persistence: ScopePersistence;
	turns: ScopeTurns;
	sessions: ScopeSessions;
}

const EVIDENCE_TOOLS = ["read", "grep", "find", "ls"] as const;
// Codemode runs a script that calls the other tools, so a chain of reads and searches, or a large
// result filtered down to what a criterion needs, costs one model call rather than one per step.
const PRACTICE_TOOLS = [...EVIDENCE_TOOLS, "bash", "codemode"] as const;

const UNRATED_BY_STOP: Readonly<Record<StopReason, UnratedReason>> = {
	budget: "budget",
	safety: "deadline",
	stall: "unavailable",
	loop: "off-format",
};

function readState(reads: SessionReads, target: string): RequiredSourceTrace["read"] {
	if (reads.hasCompleteRead(target)) {
		return "complete";
	}
	return reads.hasRead(target) ? "partial" : "none";
}

/** The checkout that a review session reads on demand, when the work has one at a known commit. */
function sessionTree(sources: EvidenceSources, complete: boolean): SessionTree | undefined {
	return sources.repo === null || sources.headRevision === null
		? undefined
		: {
				root: sources.repo,
				sourcePath: sources.treeSourceFile,
				version: sources.headRevision,
				complete,
			};
}

function governedScanRead(reader: EvidenceReader) {
	return defineTool({
		name: "read",
		label: "Read pinned file",
		description:
			"Read a captured repository file at the pinned commit. Files are context for the assigned file only. A scan has no search, so a read cannot show what the rest of the repository lacks.",
		parameters: {
			type: "object",
			additionalProperties: false,
			required: ["path"],
			properties: {
				path: { type: "string" },
				offset: { type: "integer", minimum: 1 },
				limit: { type: "integer", minimum: 1 },
			},
		},
		execute: async (_id, params: { path: string; offset?: number; limit?: number }, signal) => {
			const read = await reader.answer(
				{
					op: "read",
					path: params.path,
					...(params.offset === undefined ? {} : { offsetLine: params.offset }),
					...(params.limit === undefined ? {} : { maxLines: params.limit }),
				},
				signal,
			);
			return {
				content: [
					{
						type: "text" as const,
						text: read.status === "FOUND" ? read.text : `${params.path}: ${read.status}`,
					},
				],
				details: {
					status: read.status,
					...(read.status === "FOUND" ? { truncated: read.truncated } : {}),
				},
			};
		},
	});
}

function recordOnceMoreText(slug: string): string {
	return (
		`## Not recorded\nThis session ended without a result for ${slug}: text outside a ` +
		`submit_result call records nothing. Submit the outcome its criterion and the evidence you read ` +
		`support, in one submit_result call. If a required source is missing, truncated or blocked, that ` +
		`is a collection gap: submit nothing.`
	);
}

/** Asks the server to start each practice. A practice that a newer review replaced is skipped. */
export async function startedPractices(
	context: ScopeContext,
	requested: readonly string[],
): Promise<string[]> {
	const { proxy } = context.job;
	const slugs: string[] = [];
	for (const slug of requested) {
		const current = await startPractice(
			slug,
			async (body, signal) =>
				fetch(`${proxy.url}/start-practice`, {
					method: "POST",
					signal,
					headers: {
						authorization: `Bearer ${proxy.token}`,
						...proxy.claim,
						"content-type": "application/json",
						...(hasText(process.env.TRACEPARENT) ? { traceparent: process.env.TRACEPARENT } : {}),
					},
					body,
				}),
			// A start that waits for the gateway stops with the measurement, so a failed sibling ends the run at once.
			AbortSignal.any([context.limits.gatewayPatience(), context.limits.measuringEnded]),
		);
		if (current) {
			slugs.push(slug);
		} else {
			context.records.skippedPractices.add(slug);
		}
	}
	return slugs;
}

/** Reads and keeps the inputs of a practice. Inputs that are not valid end the practice for this attempt. */
export async function readAssignedInputs(
	context: ScopeContext,
	slug: string,
): Promise<PracticeInputs | null> {
	const read = await context.job.inputReader.read(slug).catch((error: unknown) => ({
		error: `the host could not read them: ${errorText(error)}`,
	}));
	if ("error" in read) {
		diagnose("practice.inputs_invalid", { practice: context.practices.practiceAt(slug) });
		context.records.executions.set(slug, {
			...notReachedOutcome("unavailable"),
			status: "failed",
			error: `the review's inputs are not valid: ${read.error}`,
			startedAt: performance.now(),
			durationMs: 0,
		});
		return null;
	}
	context.records.assignedInputs.set(slug, read.inputs);
	return read.inputs;
}

/** One review that a workflow program asked for. Its practice is started, and the program's run stages the answer. */
export interface WorkflowReview {
	options: ReviewOptions;
	/** Ends with the step of the program. */
	signal: AbortSignal;
	/** The row of the open step. */
	stepId: string;
}

/** Where the turn says that the full input is. A question session has no tool that opens a file. */
function fullInputPlace(file: string, questions: readonly PracticeQuestion[] | undefined): string {
	return questions === undefined ? `\`${file}\`` : "a file that this session cannot open";
}

export async function runScope(
	context: ScopeContext,
	label: string,
	heading: string,
	requestedSlugs: readonly string[],
	workflow?: WorkflowReview,
): Promise<StopReason | null> {
	const {
		cwd,
		paths,
		inputPaths,
		reviewInputRoot,
		practiceIndex,
		evidenceSources,
		sourceFileSources,
		completeSourceKinds,
		capturedTexts,
		recordNudge,
		abortSettleMs,
	} = context.job;
	const { perPracticeWork, measureEnd, measuringEnded } = context.limits;
	const {
		practiceAt,
		briefOf,
		questionsOf,
		sourcesForPractice,
		requiredSourcesOf,
		jobFiles,
		practiceTurnText,
		buildReviewResultTools,
		questionTurnText,
		buildAnswerTools,
		checkDerived,
		submitDerived,
		citedSourceKinds,
	} = context.practices;
	const {
		reviewState,
		executions,
		assignedInputs,
		assignmentReceipts,
		sessionFiles,
		blockedPractices,
		hostCheckFailures,
		practiceSources,
		questionAnswers,
	} = context.records;
	const {
		persistReviewState,
		maybeWriteResultFile,
		persistPracticeCoverage,
		persistRecordedNotes,
		stageEnded,
	} = context.persistence;
	const {
		placeOf,
		openTurnTrace,
		closeTurnTrace,
		stopTurn,
		owedPractices,
		sessionFacts,
		countRefusal,
	} = context.turns;
	const { sessionState, openSession, closeSession, settleSession, stopFailure } = context.sessions;
	const safetyMs = measureEnd - Date.now();
	if (safetyMs <= RETURN_MS) {
		diagnose("turn.near_ceiling", { ...placeOf(label), skipped: true });
		return "safety";
	}
	const stepId = workflow?.stepId;
	const slugs =
		workflow === undefined ? await startedPractices(context, requestedSlugs) : [...requestedSlugs];
	if (slugs.length === 0) {
		return null;
	}
	const budget = perPracticeWork;
	diagnose("turn.started", {
		...placeOf(label),
		practices: slugs.length,
		call_budget: budget.modelCalls,
		output_token_budget: budget.outputTokens,
		input_token_budget: budget.inputTokens,
		tokens_per_result: sessionState().tokensPerProblem,
	});
	const trace = openTurnTrace(label, budget, {
		owed: () => owedPractices(slugs).length,
		nudge: recordNudge,
	});
	if (slugs.length === 1) {
		trace.practiceSlug = slugs[0];
	}
	const safety = scheduleDeadline(safetyMs, () => stopTurn("safety"));
	// Native events may stop a turn while awaited work settles or another session opens.
	const stoppedBy = () => trace.stoppedBy;
	const pastSafety = () => safety.expired() || Date.now() >= measureEnd;
	const endedUnrecorded = (slug: string) =>
		owedPractices([slug]).length > 0 && stoppedBy() === null && !pastSafety() && !trace.modelError;
	async function promptPractice(session: AgentSession, text: () => string, slug: string) {
		const scope = sessionState();
		if (pastSafety()) {
			return;
		}
		trace.step = "prompt_prepare";
		const prepared = await prepareTurnText(session, text);
		if (pastSafety()) {
			return;
		}
		if (prepared === null) {
			blockedPractices.set(slug, "too-large");
			diagnose("practice.oversized", { ...placeOf(label), practice: practiceAt(slug) });
			return;
		}
		trace.step = "prompt";
		await session.prompt(prepared, {
			preflightResult: (disposition) => {
				if (disposition === "started") {
					scope.openingInContext = true;
				}
			},
		});
	}
	async function askOnceMore(
		session: AgentSession,
		text: () => string,
		slug: string,
		interrupted: Promise<undefined>,
	) {
		const state = sessionState();
		if (!endedUnrecorded(slug) || spent(workOf(trace), trace.budget)) {
			return;
		}
		diagnose("practice.unsubmitted", {
			...placeOf(label),
			practice: practiceAt(slug),
			asking_again: true,
		});
		if (!(await settleSession(session, label, abortSettleMs))) {
			throw new Error("the session was still busy when it was asked once more");
		}
		// After a compaction the request carries the practice turn again, as any next turn does.
		const onceMore = () =>
			`${state.openingInContext ? "" : `${text()}\n\n`}${recordOnceMoreText(slug)}`;
		if (state.activeReview !== null) {
			state.activeReview.requireSubmission = true;
		}
		await Promise.race([promptPractice(session, onceMore, slug), safety.elapsed, interrupted]);
		if (endedUnrecorded(slug)) {
			blockedPractices.set(slug, unrecordedReason(slug));
			diagnose("practice.not_reached", {
				...placeOf(label),
				practice: practiceAt(slug),
				reason: hostCheckFailures.get(slug) ?? "off_format",
			});
		}
	}
	/**
	 * Why a session that sent no accepted result ended without one. Our host's failed check of its last submission
	 * says nothing about the reply's format.
	 */
	function unrecordedReason(slug: string): UnratedReason {
		return hostCheckFailures.has(slug) ? "unavailable" : "off-format";
	}
	function noResultReason(slug: string, signal: AbortSignal): UnratedReason {
		if (signal.aborted) {
			return abortReasonOf(signal);
		}
		if (blockedPractices.get(slug) === "too-large") {
			return "too-large";
		}
		const stop = stoppedBy();
		if (stop !== null) {
			return UNRATED_BY_STOP[stop];
		}
		if (pastSafety()) {
			return "deadline";
		}
		if (trace.modelError) {
			return "unavailable";
		}
		return blockedPractices.get(slug) ?? unrecordedReason(slug);
	}
	/**
	 * Reviews a practice by its questions: one fresh session per call, whose only tool is the answer tool. Every answer
	 * cites lines of the brief, so each relevant source must be in it whole. No brief holds the checkout.
	 */
	async function reviewQuestions(
		review: ActiveReview,
		questions: readonly PracticeQuestion[],
		practiceHeading: string,
		brief: string,
		prepared: string,
		relevantBrief: readonly BriefSource[],
		signal: AbortSignal,
	): Promise<Candidate> {
		const { slug } = review;
		// An invariant only: the server refuses questions on a practice that reads the checkout when it is saved.
		const readsCheckout = practiceIndex
			.find((practice) => practice.slug === slug)
			?.readsSources.includes(TREE_SOURCE);
		if (
			readsCheckout === true ||
			relevantBrief.some((source) => !source.supplied || source.omitted !== undefined)
		) {
			throw new UnratedError("too-large", `a source of ${slug} is not in its brief whole`);
		}
		const ended = () => {
			if (stopFailure.error !== null) {
				throw stopFailure.error;
			}
			if (stoppedBy() !== null || pastSafety() || signal.aborted || trace.modelError) {
				throw new UnratedError(
					review.refusedCall ?? noResultReason(slug, signal),
					`the questions of ${slug} ended early`,
				);
			}
			const blocked = blockedPractices.get(slug);
			if (blocked !== undefined) {
				throw new UnratedError(blocked, `this review asks no more about ${slug}`);
			}
		};
		const { usage } = sessionFacts(slug);
		const outcome = await reviewByQuestions(
			questions,
			{
				sourceKinds: (citations) => citedSourceKinds(slug, citations),
			},
			{
				ask: async (_question, index, earlier, correction) => {
					ended();
					let answered: QuestionAnswer | null = null;
					review.forcedTool = ANSWER_TOOL;
					trace.step = "session_open";
					// The SDK offers a session only the tools these names allow, custom tools too.
					const opened = await openSession(
						[ANSWER_TOOL],
						buildAnswerTools(slug, (answer) => {
							if (answer === "no-access") {
								blockedPractices.set(slug, answer);
							} else {
								answered = answer;
							}
						}),
					);
					const unsubscribe = opened.session.subscribe((event) => {
						review.reads.note(event);
						if (event.type === "message_end") {
							addAssistantUsage(usage, event.message);
						}
					});
					// One call answers one question: the session ends after it, with or without an answer.
					opened.session.agent.finishTurn = async () => ({ action: "end" });
					const interrupted = Promise.withResolvers<undefined>();
					const stop = () => {
						interrupted.resolve(undefined);
						void abortSession(opened.session);
					};
					signal.addEventListener("abort", stop, { once: true });
					try {
						// A cancel during the open has no listener to call: it must not send the question.
						signal.throwIfAborted();
						await Promise.race([
							promptPractice(
								opened.session,
								() =>
									questionTurnText(
										practiceHeading,
										slug,
										brief,
										questions,
										index,
										earlier,
										correction,
										prepared,
									),
								slug,
							),
							safety.elapsed,
							interrupted.promise,
						]);
					} catch (error) {
						diagnose("practice.failed", {
							...placeOf(label),
							practice: practiceAt(slug),
							error: errorKind(error),
						});
					} finally {
						signal.removeEventListener("abort", stop);
						trace.step = "session_close";
						const closed = await closeSession(opened)
							.then(() => null)
							.catch((error: unknown) =>
								error instanceof Error ? error : new Error(String(error)),
							);
						unsubscribe();
						stopFailure.error ??= closed;
					}
					ended();
					return answered;
				},
				check: async (raw) => checkDerived(review, raw),
				keep: async (raw) => submitDerived(review, raw),
			},
		);
		questionAnswers.set(slug, outcome.answers);
		diagnose("practice.questions", {
			...placeOf(label),
			practice: practiceAt(slug),
			answered: outcome.answers.filter((answer) => answer.answer !== null).length,
			corrected: outcome.answers.some((answer) => answer.corrected),
		});
		if (outcome.kind === "stopped") {
			throw new UnratedError(outcome.reason, `an answer of ${slug} failed its check`);
		}
		review.forcedTool = undefined;
		// A cancel while the last answer was kept ends the scope: its draft is not this run's result.
		signal.throwIfAborted();
		if (review.draft === null) {
			throw new UnratedError(
				"unavailable",
				`the result that the answers of ${slug} decided was not kept`,
			);
		}
		return review.draft;
	}

	function prepareDiff(
		review: ActiveReview,
		isScan: boolean,
		readSources: Set<string>,
		resultTools: CustomTools,
	) {
		const { slug } = review;
		const diff =
			!isScan && questionsOf(slug) === undefined && readSources.has(DIFF_SOURCE)
				? context.job.diff
				: undefined;
		const cap = perPracticeWork.modelCalls;
		const logScope = (lines: number, files: number) => {
			diagnose("practice.scope", {
				practice: practiceAt(slug),
				diff_lines: diff?.lines,
				scope_lines: lines,
				scope_files: files,
				call_budget: budget.modelCalls,
			});
		};
		let index = "";
		if (diff !== undefined) {
			if (callsNeeded(diff.lines) <= cap) {
				logScope(diff.lines, diff.files.size);
			} else {
				review.reads.requireScope(diff);
				review.forcedTool = SCOPE_TOOL;
				index = `\n\n${scopeOpening(diff)}`;
				resultTools.push(
					scopeTool(diff, cap, (scope) => {
						if (sessionState().activeReview !== review || review.forcedTool !== SCOPE_TOOL) {
							throw new Error("The review scope is already fixed.");
						}
						review.reads.setScope(scope);
						review.forcedTool = undefined;
						index = "";
						logScope(scope.linesIn, scope.filesIn);
					}),
				);
			}
		}
		return () => index;
	}

	async function reviewPractice(
		slug: string,
		practiceHeading: string,
		options: ReviewOptions,
		signal: AbortSignal,
		reads: Receipts,
	): Promise<Candidate> {
		if (sessionState().activeReview !== null) {
			throw new UnratedError("refused", "a review is already running");
		}
		if (blockedPractices.has(slug)) {
			throw new UnratedError(
				blockedPractices.get(slug) ?? "off-format",
				`this review asks no more about ${slug}`,
			);
		}
		if (stoppedBy() !== null || pastSafety() || signal.aborted) {
			throw new UnratedError(noResultReason(slug, signal), "the scope ended before the review");
		}
		const sources = sourcesForPractice(slug, evidenceSources);
		trace.step = "lead_resolution";
		const leads = await resolveLeads(options.leads ?? [], sources, signal);
		signal.throwIfAborted();
		const fullInput = `${reviewInputRoot}/${slug}.json`;
		const preparing =
			leads.length > 0 ||
			Object.keys(options.facts ?? {}).length > 0 ||
			(options.directions ?? []).length > 0 ||
			(options.context ?? []).length > 0 ||
			(options.limitations ?? []).length > 0;
		if (preparing) {
			mkdirSync(`${cwd}/${reviewInputRoot}`, { recursive: true });
			writeFileSync(`${cwd}/${fullInput}`, JSON.stringify({ ...options, leads }, null, 2));
		}
		const questions = questionsOf(slug);
		const prepared = preparing
			? renderReviewInput(options, leads, paths.contextRoot, fullInputPlace(fullInput, questions))
			: "";
		const domainReads = noReceipts();
		const assignment = assignedInputs.get(slug);
		const isScan = assignment?.scope.kind === "SCAN";
		const { text: brief, sources: briefSources } = briefOf(slug);
		const reader = isScan ? new EvidenceReader(sources, domainReads) : undefined;
		let assignedText = "";
		if (isScan && reader !== undefined) {
			const { path } = assignment.scope.item;
			if (path === undefined) {
				throw new UnratedError("unavailable", "the scan has no assigned file");
			}
			trace.step = "scan_read";
			const file = await reader.answer({ op: "read", path }, signal);
			if (file.status !== "FOUND" || file.truncated) {
				throw new UnratedError(
					file.status === "FOUND" ? "too-large" : "unavailable",
					"the assigned file cannot be read completely",
				);
			}
			assignedText = `\n## Assigned scan file\nPath: ${path}\nCommit: ${sources.headRevision ?? "unavailable"}\nSource: ${TREE_SOURCE}\nSource path: ${sources.treeSourceFile}\n${file.text}\n`;
		}
		const readSources = new Set(
			practiceIndex.find((practice) => practice.slug === slug)?.readsSources,
		);
		const relevantBrief = isScan
			? []
			: [...sourceFileSources].flatMap(([sourcePath, kind]) => {
					if (kind === TREE_SOURCE || !readSources.has(kind)) {
						return [];
					}
					const path = kind === DIFF_SOURCE ? `${CHANGE_ROOT}/diff.patch` : sourcePath;
					return [briefSources.find((source) => source.path === path) ?? { path, supplied: false }];
				});
		const review: ActiveReview = {
			slug,
			draft: null,
			problems: new ProblemDrafts(),
			requireSubmission: false,
			recordOnly: false,
			reads: new SessionReads(
				cwd,
				{
					required: relevantBrief.map((source) => source.path),
					supplied: isScan ? [] : briefSources,
				},
				undefined,
				capturedTexts,
				sessionTree(sources, completeSourceKinds.has(TREE_SOURCE)),
			),
			reader,
			domainReads,
			stepId,
		};
		sessionState().activeReview = review;
		const resultTools = buildReviewResultTools(review);
		const scopeText = prepareDiff(review, isScan, readSources, resultTools);
		sessionState().activePractice = slug;
		sessionState().currentTurnSlugs = [slug];
		trace.askedToRecord = false;
		const endReview = () => {
			if (!isScan) {
				practiceSources[slug] = relevantBrief.map((source) => ({
					path: source.path,
					supplied: source.supplied,
					bytes: source.bytes ?? null,
					lines: source.lines ?? null,
					omitted: source.omitted ?? null,
					read: readState(review.reads, source.path),
				}));
			}
			const files = sessionFiles.get(slug) ?? new Set();
			for (const file of review.reads.files) {
				files.add(file);
			}
			sessionFiles.set(slug, files);
			const { receipts } = review.reads;
			reads.reads += receipts.reads + domainReads.reads;
			reads.truncatedReads += receipts.truncatedReads + domainReads.truncatedReads;
			reads.failedReads += receipts.failedReads + domainReads.failedReads;
			sessionState().activeReview = null;
			sessionState().activePractice = null;
		};
		if (questions !== undefined) {
			try {
				return await reviewQuestions(
					review,
					questions,
					practiceHeading,
					brief,
					prepared,
					relevantBrief,
					signal,
				);
			} finally {
				endReview();
			}
		}
		let opened: Awaited<ReturnType<typeof openSession>>;
		try {
			trace.step = "session_open";
			opened = await openSession(
				isScan
					? ["read", ...RESULT_TOOL_NAMES]
					: [...PRACTICE_TOOLS, ...resultTools.map((tool) => tool.name)],
				reader === undefined ? resultTools : [...resultTools, governedScanRead(reader)],
			);
		} catch (error) {
			sessionState().activeReview = null;
			sessionState().activePractice = null;
			throw error;
		}
		const { usage } = sessionFacts(slug);
		const unsubscribeReads = opened.session.subscribe((event) => {
			if (!isScan) {
				review.reads.note(event);
			}
			if (event.type === "message_end") {
				addAssistantUsage(usage, event.message);
			}
		});
		const { finishTurn } = opened.session.agent;
		const reviewScope = sessionState();
		let unresolvedRefusal = false;
		opened.session.agent.finishTurn = async (turn, finishSignal) => {
			const decision = await finishTurn?.(turn, finishSignal);
			const laterCallCanSubmit = () =>
				canReadBeforeSubmitting(
					workOf(trace),
					trace.budget,
					reviewScope.turnDemand?.owed() ?? 1,
					reviewScope.tokensPerProblem,
					trace.lastPromptTokens,
				);
			// A failed model call answered nothing, so its retry gets what that call had. It still counts as a call, so a
			// freed read can no longer be followed by a submission: then the retry must record.
			if (turn.message.stopReason === "error" || turn.message.stopReason === "aborted") {
				if (trace.askedToRecord && !laterCallCanSubmit()) {
					review.recordOnly = true;
					review.requireSubmission = true;
				}
				return decision ?? undefined;
			}
			let refused = false;
			for (const result of turn.toolResults) {
				if (result.toolName === "submit_result") {
					unresolvedRefusal = result.isError;
					refused = result.isError;
					// Schema validation happens before execute; those refusals spend the same allowance.
					if (result.isError && !reviewScope.answeredRefusals.delete(result.toolCallId)) {
						countRefusal(slug);
					}
				}
			}
			// A refusal can name something to read, so the response after it may read: no tool is required of it, and none
			// is refused. Once the review must record, that is one response, and only when a later one can still submit.
			const mayRead = refused && (!trace.askedToRecord || laterCallCanSubmit());
			review.recordOnly = trace.askedToRecord && !mayRead;
			if (refused || trace.askedToRecord) {
				review.requireSubmission = !mayRead;
			}
			if (blockedPractices.has(slug)) {
				// A queued message would start another response after the end.
				opened.session.clearQueue();
				return { action: "end" };
			}
			if (!unresolvedRefusal && review.draft !== null) {
				opened.session.clearQueue();
				return { action: "end" };
			}
			return decision ?? undefined;
		};
		const interrupted = Promise.withResolvers<undefined>();
		const signalIsAborted = () => signal.aborted;
		const stop = () => {
			interrupted.resolve(undefined);
			void abortSession(opened.session);
		};
		signal.addEventListener("abort", stop, { once: true });
		const text = () =>
			`${practiceTurnText(practiceHeading, slug, brief, prepared)}${assignedText}${scopeText()}`;
		try {
			signal.throwIfAborted();
			await Promise.race([
				promptPractice(opened.session, text, slug),
				safety.elapsed,
				interrupted.promise,
			]);
			if (!signalIsAborted()) {
				await askOnceMore(opened.session, text, slug, interrupted.promise);
			}
		} catch (error) {
			diagnose("practice.failed", {
				...placeOf(label),
				practice: practiceAt(slug),
				error: errorKind(error),
			});
		} finally {
			signal.removeEventListener("abort", stop);
			trace.step = "session_close";
			const closed = await closeSession(opened)
				.then(() => null)
				.catch((error: unknown) => (error instanceof Error ? error : new Error(String(error))));
			unsubscribeReads();
			endReview();
			stopFailure.error ??= closed;
		}
		if (stopFailure.error !== null) {
			throw stopFailure.error;
		}
		signal.throwIfAborted();
		if (review.draft !== null) {
			return review.draft;
		}
		throw new UnratedError(
			review.refusedCall ?? noResultReason(slug, signal),
			`the review session of ${slug} ended without a result`,
		);
	}
	async function measurePractice(slug: string, practiceHeading: string): Promise<void> {
		trace.step = "input_read";
		const inputs = await readAssignedInputs(context, slug);
		if (inputs === null) {
			return;
		}
		if (
			inputs.scope.kind === "SCAN" &&
			practiceIndex.find((practice) => practice.slug === slug)?.contextPaths === undefined
		) {
			executions.set(slug, {
				...notReachedOutcome("unavailable"),
				status: "withheld",
				startedAt: performance.now(),
				durationMs: 0,
			});
			return;
		}
		const programReads = noReceipts();
		const sessionReads = noReceipts();
		const stopped = new AbortController();
		const safetyTimer = setTimeout(
			() => {
				stopped.abort(new UnratedError("deadline", "the run is near its safety ceiling"));
			},
			Math.max(0, measureEnd - Date.now()),
		);
		const sources = sourcesForPractice(slug, evidenceSources);
		const outcome = await runPracticeReview(
			{ inputs, files: jobFiles(inputs, sources), deadline: measureEnd - RETURN_MS },
			{
				reader: new EvidenceReader(sources, programReads),
				review: async (signal) =>
					reviewPractice(slug, practiceHeading, workflow?.options ?? {}, signal, sessionReads),
				signal: AbortSignal.any([
					stopped.signal,
					measuringEnded,
					...(workflow === undefined ? [] : [workflow.signal]),
				]),
				receipts: programReads,
				...requiredSourcesOf(slug),
			},
		).finally(() => {
			clearTimeout(safetyTimer);
		});
		const reached: Receipts = {
			reads: outcome.coverageReached.reads + sessionReads.reads,
			truncatedReads: outcome.coverageReached.truncatedReads + sessionReads.truncatedReads,
			failedReads: outcome.coverageReached.failedReads + sessionReads.failedReads,
		};
		executions.set(slug, { ...outcome, coverageReached: reached });
		if (stopFailure.error !== null) {
			throw stopFailure.error;
		}
		diagnose("practice.program_finished", {
			practice: practiceAt(slug),
			program: workflow === undefined ? "built_in" : "custom",
			status: outcome.status,
			program_stop: outcome.stopReason ?? undefined,
			error_chars: outcome.error?.length,
		});
		const { candidate } = outcome;
		if (candidate === undefined) {
			return;
		}
		try {
			validateChangeBasis(
				candidate,
				existsSync(`${cwd}/${CHANGE_ROOT}/diff.patch`)
					? readFileSync(`${cwd}/${CHANGE_ROOT}/diff.patch`, "utf8")
					: "",
				readChange(inputPaths.contextRoot),
			);
		} catch (error) {
			executions.set(slug, {
				...outcome,
				candidate: undefined,
				status: "failed",
				stopReason: "invalid-candidate",
				error: errorText(error),
			});
			return;
		}
		if (workflow !== undefined) {
			return;
		}
		assignmentReceipts.set(slug, outcome.readReceipts ?? []);
		reviewState.set(slug, candidate);
		persistReviewState();
		maybeWriteResultFile();
		persistPracticeCoverage();
		persistRecordedNotes();
	}
	try {
		for (const [index, slug] of slugs.entries()) {
			if (stoppedBy() !== null || Date.now() >= measureEnd - RETURN_MS) {
				break;
			}
			if (executions.has(slug)) {
				continue;
			}
			await measurePractice(
				slug,
				`${heading}\nPractice ${index + 1} of ${slugs.length} in this turn.`,
			);
			if (workflow === undefined) {
				trace.step = "stage_result";
				await stageEnded(slug);
			}
		}
	} finally {
		clearTimeout(safety.timer);
		sessionState().activePractice = null;
		sessionState().currentTurnSlugs = slugs;
		closeTurnTrace(trace);
	}
	if (pastSafety() && stoppedBy() === null) {
		diagnose("turn.near_ceiling", { ...placeOf(label), rest_not_reached: true });
		return "safety";
	}
	// A hung provider shows no stall here: its call waits for a first byte until the proxy gives up, and
	// the SDK retries it. A turn whose retries ended unanswered stalled as surely.
	return (
		stoppedBy() ?? (trace.finalModelFailure?.retryEndedUnsuccessfully === true ? "stall" : null)
	);
}
