import { AsyncLocalStorage } from "node:async_hooks";
import { createHash } from "node:crypto";
import {
	existsSync,
	mkdirSync,
	readdirSync,
	readFileSync,
	renameSync,
	rmSync,
	writeFileSync,
} from "node:fs";
import { createRequire } from "node:module";
import nodePath from "node:path";
import { setTimeout as sleep } from "node:timers/promises";
import { isDeepStrictEqual } from "node:util";
import { getHeapStatistics } from "node:v8";
import {
	admit,
	AdmissionUnreachableError,
	checkPractice,
	isAdmissionServerError,
	type ResultCheck,
	stagePractice,
} from "./pi-admitted-results.ts";
import { DIFF_SOURCE, TREE_SOURCE } from "./work/practice-scripts/kits/scm/sources.ts";

import {
	type AgentSession,
	type AgentSessionEvent,
	type AgentToolResult,
	createCodemodeExtension,
	createBashToolDefinition,
	createGrepToolDefinition,
	defineTool,
	type ToolDefinition,
	ModelRuntime,
	SessionManager,
	SettingsManager,
} from "@earendil-works/pi-coding-agent";

import { GatewayUnavailableError } from "./gateway-connection.ts";
import {
	redactCredentials,
	SANDBOX_SETTINGS_MANAGER_OPTIONS,
	TOOL_SPAWN_HOOK,
	takeCredential,
} from "./pi-agent-sandbox.ts";
import { assessmentCacheExtension } from "./pi-assessment-cache.ts";
import { CHANGE_ROOT, pinnedCheckout, readChange, safeRepositoryPath } from "./pi-change.ts";
import { type DiagnosticValue, diagnose, errorKind, ms } from "./pi-diagnostics.ts";
import { callsNeeded, indexDiff, readCalls, SCOPE_TOOL } from "./pi-diff-scope.ts";
import { errorText, HostCheckError, type VerificationStep } from "./pi-error-text.ts";
import { waitForGateway } from "./pi-gateway-wait.ts";
import {
	type ModelWait,
	newModelWait,
	newStallRule,
	roomForSession,
	SessionPace,
} from "./pi-session-pace.ts";
import { rangeLines } from "./work/practice-scripts/lib/core/read-ranges.ts";

import {
	type DeclaredSources,
	declaredSourcesExtension,
	readableKinds,
	type ToolCallHook,
	undeclaredCitedKinds,
} from "./pi-declared-sources.ts";
import { loopFindTool } from "./pi-find.ts";
import { type CitableText, folderCitationIndex, citableTextIndex } from "./pi-folder-index.ts";
import {
	addModelCall,
	type ModelCallTiming,
	type ModelFailure,
	type ModelFailureKind,
	modelFailure,
	newModelCallTiming,
	stopIfAttemptRefused,
} from "./pi-model-failure.ts";
import {
	PinnedHistory,
	pinnedText,
	readPinnedObject,
	repositoryObjects,
	TREE_BYTES,
} from "./pi-pinned-object.ts";
import { PracticeCoverageLedger } from "./pi-practice-coverage.ts";
import { executionReport } from "./pi-practice-scripts-report.ts";
import type { ProblemDrafts } from "./pi-problem-drafts.ts";
import {
	loadProviderConfig,
	reasoningSetting,
	parseProxyClaim,
	practiceHeaderExtension,
	registerHephaestusProvider,
	submissionExtension,
} from "./pi-provider.ts";
import {
	ANSWER_TOOL,
	QUESTION_PROMPT,
	answerOf,
	answerToolSchema,
	checkRefusal,
	dutyQuoted,
	type KeepRefusal,
	type PracticeQuestion,
	type QuestionAnswer,
	type StoredAnswer,
} from "./pi-question-review.ts";
import {
	CONVERSATION_THREAD,
	CITE_THE_BRIEF,
	citationCorrectionExample,
	citesReviewedTurn,
	normalizeSubmission,
	normalizeCitation,
	normalizeProblem,
	validateCitationSources,
	type CitationSources,
	resolveQuote,
	resolveCapturedText,
	submissionCitations,
	validateChangeBasis,
	validateEvidenceSources,
	validateInapplicabilityScope,
	validateSearchScope,
	RefusalError,
} from "./pi-result-normalize.ts";
import { resultToolSchemas } from "./pi-result-schema.ts";
import {
	buildResultTools,
	asRefusal,
	VerificationTimeoutError,
	verificationFailure,
} from "./pi-result-tools.ts";
import { type BriefSource, buildBrief } from "./pi-review-brief.ts";
import { isTeamWork, type ReviewPassesTrace } from "./pi-review-passes.ts";
import {
	type Work,
	callBudgetText,
	callsLeftText,
	NO_RESULT,
	RECORD_WHAT_WAS_READ,
	refusedWhileRecording,
	missingSlugs,
	shouldRecordNow,
	spent,
	workOf,
} from "./pi-review-turns.ts";
import { outputPath } from "./pi-runner-output.ts";
import { runScope, type ScopeContext } from "./pi-runner-scope.ts";
import {
	addAssistantUsage,
	extractUsageFromSession,
	newUsageLedger,
	outputTokensOf,
	inputTokensOf,
	callChargedInputTokens,
	type UsageReport,
} from "./pi-runner-usage.ts";
import {
	abortSession,
	awaitAbortable,
	REVIEW_SESSION_ENTRY,
	type ReviewSessionBinding,
	type SessionPhase,
	SessionUnsettledError,
	stopSession,
	scheduleDeadline,
} from "./pi-session-lifecycle.ts";
import {
	REPAIR_LIMIT,
	type SessionReads,
	insideRoot,
	scanAbsenceQuestion,
	uncheckedPart,
	unreadCheckoutClaim,
} from "./pi-session-reads.ts";
import { openRunSession } from "./pi-session.ts";
import { SUPPORTED_SCHEMA_VERSION, taskPaths, resolveTaskPaths } from "./pi-task-paths.ts";
import { hasText, isBlank } from "./pi-text.ts";
import { toolArgumentValidator, unwrapToolArguments } from "./pi-tool-validation.ts";
import { proveSearches } from "./pi-verified-search.ts";
import { readWorkflowRuns, runWorkflowRun } from "./pi-workflow.ts";
import { reviewSteps } from "./review-steps.ts";
import { parseDiff } from "./work/practice-scripts/kits/scm/diff-parser.ts";
import { spawnedLines } from "./work/practice-scripts/kits/scm/grep.ts";
import {
	fileRecordSchema,
	repositoryRecordSchema,
} from "./work/practice-scripts/kits/scm/records.ts";
import type { DiffFile } from "./work/practice-scripts/kits/scm/types.ts";
import {
	parseCandidate,
	type Candidate,
	type Problem,
	type Citation,
	type Coverage,
	DIFF_PATCH,
	type PracticeInputs,
	isDecimalId,
	type ReadReceipt,
	validateCitationCapabilities,
	type ReviewSessionFacts,
} from "./work/practice-scripts/lib/core/contract.ts";
import type {
	EvidenceReader,
	EvidenceSources,
	Receipts,
} from "./work/practice-scripts/lib/core/evidence-reader.ts";
import type { JobFiles } from "./work/practice-scripts/lib/core/ipc.ts";
import { jsonArray, isJsonObject as isRecord } from "./work/practice-scripts/lib/core/json.ts";
import {
	UnratedError,
	type UnratedReason,
} from "./work/practice-scripts/lib/core/practice-script.ts";
import {
	notReached as notReachedOutcome,
	requiredSources,
	type PracticeProgram,
	type ProgramOutcome,
	type RequiredSource,
} from "./work/practice-scripts/lib/core/program-host.ts";
import {
	practiceIndexSchema,
	runtimeIdSchema,
} from "./work/practice-scripts/lib/core/runtime-inputs.ts";
import { InputReader } from "./work/practice-scripts/lib/core/script-inputs.ts";
import {
	RETURN_MS,
	SCRIPT_HEAP_BYTES,
	type ProgramStep,
} from "./work/practice-scripts/lib/core/script-run.ts";

/** SDK event arrays may be absent before completion or after abort. */
function listOrEmpty<T>(items: T[] | undefined): T[] {
	return items ?? [];
}

/** The task this runner was started for. */
interface TaskEnvelope {
	schemaVersion: number;
	reviewId: string;
	jobId: string;
	attempt: number;
	workspaceId: string;
	paths: ReturnType<typeof taskPaths>;
	prompt: string;
	repositoryFullName: unknown;
	pullRequestNumber: unknown;
}

/** The server sets every one of these; a missing one stops the runner before it does any work. */
/** A pinned file that the loop could not prove. A failed read is not a statement about the file. */
const UNREADABLE = Symbol("unreadable");
const TOO_LARGE = Symbol("too large");

function requiredEnv(name: string): string {
	const value = process.env[name];
	if (!hasText(value)) {
		throw new Error(`${name} env var is required`);
	}
	return value;
}

/** What this run spent, in the buckets usage.json reports. */
interface UsageTotals {
	model: string | null;
	inputTokens: number;
	outputTokens: number;
	reasoningTokens: number;
	cacheReadTokens: number;
	cacheWriteTokens: number;
	costUsd: number;
	totalCalls: number;
}

/** One attempt's worth of what happened, for runner-debug.json. */
interface AttemptDebug {
	label: string;
	durationMs: number;
	assistantMessages: number;
	stopReasons: Record<string, number>;
	usage: UsageReport;
	resultFilePresent: boolean;
}

/** A session that has not ended, as the runner last saw it: phase, waits and ages in milliseconds, no content. */
interface OpenSession {
	practice: string | null;
	phase: "starting" | "turn";
	turn?: string;
	turnMs?: number;
	calls?: number;
	/** How long its model call has waited for the first byte; absent while no call waits. */
	modelWaitMs?: number;
	/** Since its last sign of life. */
	quietMs: number;
}

export interface TurnTrace {
	practiceSlug?: string;
	step?:
		| "input_read"
		| "lead_resolution"
		| "model_dispatch"
		| "practice_program"
		| "prompt"
		| "prompt_prepare"
		| "scan_read"
		| "session_close"
		| "session_open"
		| "stage_result";
	programStep?: ProgramStep;
	stalledProgramStep?: ProgramStep;
	abortProgram?: () => void;
	phase: SessionPhase;
	modelError: boolean;
	/** Failed or aborted model calls of this turn, by the adapter's own closed kind; no provider text is kept. */
	modelFailures: Partial<Record<ModelFailureKind, number>>;
	/** The most recent available adapter failure timestamp; an unknown later failure keeps its own time null. */
	lastModelFailureAt: number | null;
	/**
	 * The failure the turn's last model call ended on, marked when the SDK then ended the retry unsuccessfully; null once a later
	 * call succeeds.
	 */
	finalModelFailure: (ModelFailure & { retryEndedUnsuccessfully: boolean }) | null;
	/** Failed or aborted calls whose failure diagnostic was missing or unreadable; their kind reads UNKNOWN. */
	unattributedModelFailures: number;
	/** The adapter's own call spans, failed calls included; calls without one are not counted. */
	modelCallTiming: ModelCallTiming;
	runtimeError: boolean;
	label: string;
	durationMs: number;
	calls: number;
	toolCalls: Record<string, number>;
	/** Calls of the turn's recording tool, counted whether or not the SDK let them reach it. */
	recordingCalls: number;
	stored: number;
	refused: number;
	refusalReasons: string[];
	/** Calls that ended in an error: a bash command that failed, a schema the SDK refused, a truncated call. */
	toolErrors: number;
	toolErrorReasons: string[];
	/** The most times one call — the same tool with the same arguments — was repeated in this turn. */
	repeatedCalls: number;
	compactions: number;
	providerRetries: number;
	outputTokens: number;
	/** The prompt total of every call in the turn. */
	inputTokens: number;
	/** The prompt total of the turn's last call: what one more call reads at least. */
	lastPromptTokens: number;
	/** Calls that ran into the model's output limit, and so reached their tool incomplete. */
	cutOff: number;
	/** What the turn may spend; it ends after the model call that spends it. */
	budget: Work;
	/** Whether the turn was told to record what it owes before its budget ran out. */
	askedToRecord: boolean;
	/** Why the runner ended the turn; null when the model ended it. */
	stoppedBy: StopReason | null;
}

/**
 * Why the runner ended a turn: its work budget was spent, the session stalled, the run neared its safety
 * ceiling, or a loop guard fired.
 */
export type StopReason = "budget" | "stall" | "safety" | "loop";

/** Why a required source was or was not in the brief, and how much of it the session read. */
export interface RequiredSourceTrace {
	path: string;
	supplied: boolean;
	bytes: number | null;
	lines: number | null;
	/** Null for a supplied source and for one that the brief does not consider. */
	omitted: BriefSource["omitted"] | null;
	read: "complete" | "partial" | "none";
}

function compareSlugs(a: string, b: string): number {
	if (a === b) {
		return 0;
	}
	return a < b ? -1 : 1;
}

interface Validated {
	candidate: Candidate;
	notes: string[];
}

/** The evidence check refused a result for evidence that this session has not read yet; a read can answer it. */
class UnreadEvidenceError extends RefusalError {
	readonly unreadScopeLines: number;

	constructor(message: string, unreadScopeLines = 0) {
		super(message);
		this.name = "UnreadEvidenceError";
		this.unreadScopeLines = unreadScopeLines;
	}
}

/** Refuses a problem that states a part of the work that the review did not read, not a defect that it confirmed. */
function validateConfirmedProblems(problems: readonly Problem[], briefOnly: boolean): void {
	for (const problem of problems) {
		const clause = uncheckedPart(problem);
		if (clause !== undefined) {
			throw new Error(
				`the problem "${problem.summary}" says "${clause}": that is a part of the work this review did not read, not a defect it confirmed. ${briefOnly ? ANSWER_ONLY_A_SHOWN_DEFECT : CONFIRM_THE_PROBLEM}`,
			);
		}
	}
}

/** What a session does with a problem that states a part it did not read. */
const CONFIRM_THE_PROBLEM = `Read that part and confirm a defect, then send the problem again with what you read; or retract the problem. What the review did not read goes in the result's evidence.openQuestions, never in a problem. If the words describe what the code does, say so, for example "the handler never verifies the signature". When this review must record its result and confirmed no other problem, submit ${NO_RESULT}.`;

/** The same for a question session, which can neither read nor end without an answer. */
const ANSWER_ONLY_A_SHOWN_DEFECT =
	"Answer no only for a defect that the brief shows; otherwise answer open and name the part in nextStep.";

/**
 * How a correction leaves out a claim about the whole checkout that no search backs. Naming another source would keep the
 * claim where no marker finds it, and nothing compares the corrected outcome with the first one.
 */
const WITHOUT_THE_SEARCH =
	"Without that search, also remove what only it could show, whatever source you name. Keep the outcome only if the cited lines carry it; otherwise submit COULD_NOT_DETERMINE.";

/** What each admission refusal that a correction can answer asks of the corrected result. */
const CORRECTION_ASKS: Readonly<Record<string, string>> = {
	met_on_incomplete_capture:
		"The capture left part of the work out or is partial, so no result can speak for all of it or say that something is absent from it. Either keep the outcome, remove the words that speak for the whole (every, each, all, only, no, none), also from any statement of what the review did not examine, and claim only what the cited elements show; or submit COULD_NOT_DETERMINE, with an open question that names the left-out kinds as a limit of this review, never as a fact about the work.",
	citation_element_unresolved:
		"Cite within one element, in every citation that the refusal names: it also names the elements that the cited lines cross. Cite one line per citation, and a claim that rests on several lines cites each line in its own citation.",
	quote_unverified:
		"Quote the cited lines exactly as they read, in every citation that the refusal names.",
	duty_quote_unverified:
		"Quote exact words of the practice's criteria where the refusal names them, as the criteria above read.",
	basis_citation_out_of_range: "Point the basis at one of the problem's own citations.",
	consulted_source_unread: `This session has no search of the whole checkout to the end that counts. Call the grep tool, not grep in bash, on the root of the checkout, with ignoreCase, without a glob, and with single words of what the result says is absent, joined by |. If the search is cut, raise limit or use a longer word. Then submit the result again. Or submit it without the claim about the rest of the repository, and name as consulted only the sources that you searched. ${WITHOUT_THE_SEARCH}`,
	absence_not_searched: `Search again with single words: call the grep tool on the root of the checkout, with ignoreCase, without a glob, and with words that the claim holds, joined by |. A pattern with a space, a slash, a dot or a bracket does not count, and a claim that lists several things needs a searched word for each. For a claim that names a whole category, do not search again: reword it to say that no file in the repository contains the words that you searched for and did not find, as in "no file in the repository contains the words persisted, contract or auth". Then submit the result again; or submit it without the absence claim. ${WITHOUT_THE_SEARCH}`,
	absence_hits_unexplained: "Say in the result what the matches of the search are.",
	problem_unconfirmed: CONFIRM_THE_PROBLEM,
	absence_unbounded:
		'The capture did not read the content that the refusal names. Keep the claim only for the text that was read: name that content as the limit in evidence.search.boundary of a search that consulted the source and in the summary or the problem\'s explanation, for example "among the text on the board, without its images". Or submit COULD_NOT_DETERMINE, with an open question that names that content as a limit of this review.',
};

/** The asks that differ for a question session, which cannot search and gives an answer, not a result. */
const QUESTION_CORRECTION_ASKS: Readonly<Record<string, string>> = {
	...CORRECTION_ASKS,
	met_on_incomplete_capture:
		"The capture left part of the work out or is partial, so no answer can speak for all of it or say that something is absent from it. Either remove the words that speak for the whole (every, each, all, only, no, none) and claim only what the cited lines show; or answer open, and name the left-out content in nextStep.",
	consulted_source_unread:
		"You cannot search the repository. Claim only what the brief shows, or answer open.",
	absence_not_searched:
		"You cannot search the repository. Claim only what the brief shows, or answer open.",
	absence_hits_unexplained:
		"You cannot search the repository. Claim only what the brief shows, or answer open.",
	problem_unconfirmed: ANSWER_ONLY_A_SHOWN_DEFECT,
	absence_unbounded:
		"The capture did not read the content that the refusal names, so do not say that the work lacks something which that content could hold. Claim only what the cited lines show; or answer open, and name that content in nextStep.",
};

function correctionText(refusals: ResultCheck["refusals"], briefOnly: boolean): string {
	const askOf = briefOnly ? QUESTION_CORRECTION_ASKS : CORRECTION_ASKS;
	const named = refusals.map((refusal) => `\`${refusal.reason}\`: ${refusal.message}`).join("; ");
	const asks = [...new Set(refusals.map((refusal) => askOf[refusal.reason]))]
		.filter((ask) => ask !== undefined)
		.join(" ");
	if (briefOnly) {
		return `admission would withhold the result of this answer — ${named}. ${asks}`;
	}
	return `admission would withhold this result — ${named}. ${asks} This is the one correction: submit the corrected result now. If admission refuses the result that this practice keeps, the practice is withheld.`;
}

function incompleteCoverageText(coverage: Coverage, reads: SessionReads, scan: boolean): string {
	const omissions = coverage.complete ? [] : coverage.omitted;
	const targets = omissions.flatMap((omission) => omission.items ?? []);
	// The governed scan reader replaces the native read tool and owns scan coverage, so the
	// session's native line counts and shell credit do not apply to a scan citation.
	const scanCalls = [...new Set(targets)]
		.filter(insideRoot)
		.slice(0, REPAIR_LIMIT)
		.map((target) => `read(${JSON.stringify({ path: target })})`);
	let repair = "";
	if (scan && scanCalls.length > 0) {
		repair = `Read each cited file whole: ${scanCalls.join("; ")}.`;
	} else if (!scan) {
		repair = reads.repair(targets);
	}
	const retry = coverage.scope
		? "Read every required range before submitting MET again."
		: "Submit a MET result again only after every named source is read to its last line.";
	return (
		`a MET result needs complete coverage of its required and cited sources: ${omissions.map((omission) => `${omission.what}: ${omission.count}`).join("; ")}. ` +
		`${repair || "Read the captured sources needed by the criterion to their last line."} ` +
		`${retry} A required source that remains unavailable produces no result.`
	);
}

/**
 * The pinned tree that a practice judges without a change: a scan's assigned file, or a repository at the scanned
 * commit. Null for work that has a change or a record of its own.
 */
function pinnedTree(inputs: PracticeInputs | undefined): "file" | "repository" | null {
	if (inputs?.scope.kind === "SCAN") {
		return "file";
	}
	return inputs?.kind === "scm.repository" ? "repository" : null;
}

/**
 * The kinds of work that are a change, so that a problem can have an introduced or worsened basis. Admission's
 * `ScmItemEvents.CHANGES` is the same set; `AgentVocabularySyncTest` keeps the two equal.
 */
const CHANGE_KINDS: ReadonlySet<string> = new Set(["scm.pull_request", "scm.pull_request_review"]);

function validateDomainBasis(
	submission: { problems?: readonly Problem[] },
	assignment: PracticeInputs | undefined,
): void {
	const tree = pinnedTree(assignment);
	const scan = tree !== null;
	const change = assignment !== undefined && CHANGE_KINDS.has(assignment.kind);

	for (const [index, problem] of (submission.problems ?? []).entries()) {
		if (scan && problem.basis.type !== "state") {
			throw new Error(
				`basis_not_allowed: problems.${index}.basis: ${tree === "file" ? "a scan" : "a repository at its commit"} needs state basis. Corrected field example: ${JSON.stringify({ basis: { type: "state", explanation: problem.basis.explanation } })}. Use only when the pinned ${tree === "file" ? "file" : "tree"} supports the claim.`,
			);
		}
		if (!scan && change && problem.basis.type === "state") {
			throw new Error(
				`state_basis_not_allowed: problems.${index}.basis.type: an ITEM change needs introduced, worsened or duty basis. Corrected field example: ${JSON.stringify({ basis: { type: "introduced", head: 0, explanation: "<how the cited NEW line introduces this problem>" } })}. This is a shape example; choose introduced only if the changed line proves introduction, worsened only with OLD and NEW witnesses, or duty with an exact criterionQuote and event index. Otherwise remove the problem.`,
			);
		}
		// The server accepts a state basis only in a scan.
		if (!scan && assignment !== undefined && problem.basis.type === "state") {
			throw new Error(
				`state_basis_not_allowed: problems.${index}.basis.type: this item needs duty basis. Corrected field example: ${JSON.stringify({ basis: { type: "duty", criterionQuote: "<the criteria's exact words>", event: 0, explanation: problem.basis.explanation } })}. Use duty with an exact criterionQuote and the index of the citation that shows the event. Otherwise remove the problem.`,
			);
		}
		if (
			!scan &&
			assignment !== undefined &&
			!change &&
			(problem.basis.type === "introduced" || problem.basis.type === "worsened")
		) {
			throw new Error(
				`basis_revision_unsupported: problems.${index}.basis.type: ${assignment.kind} work is not a change, so nothing in it is introduced or worsened. Name what the criteria require that the work lacks, with basis type duty. Corrected field example: ${JSON.stringify({ basis: { type: "duty", criterionQuote: "<the criteria's exact words>", event: 0, explanation: "<what the criteria require that the work lacks>" } })}. Use duty with an exact criterionQuote and the index of the citation that shows the event. Otherwise remove the problem.`,
			);
		}
	}
}

/**
 * Refuses each duty whose quote admission would not find in the practice. One refusal names them all, so that a session
 * corrects them in one submission.
 */
function validateDutyQuotes(
	problems: readonly Problem[],
	criteria: string,
	questions: readonly PracticeQuestion[],
): void {
	const inexact = problems.flatMap(({ basis }, index) =>
		basis.type === "duty" && !dutyQuoted(basis.criterionQuote, criteria, questions)
			? [{ field: `problems.${index}.basis.criterionQuote`, basis }]
			: [],
	);
	const [first] = inexact;
	if (first !== undefined) {
		throw new Error(
			`duty_quote_unverified: ${inexact.map(({ field }) => field).join(", ")}: the practice's criteria do not hold this text. Copy exact words of the criteria, in their order and with their punctuation. Corrected field example: ${JSON.stringify({ basis: { ...first.basis, criterionQuote: "<the criteria's exact words>" } })}. If no words of the criteria ask for what the work lacks, remove the problem.`,
		);
	}
}

/** Infer an omitted diff side by exact quote match, preferring NEW; never override a supplied side. */
function resolveOnEitherSide(citation: Citation, content: string): ReturnType<typeof resolveQuote> {
	if (citation.sourceKind !== "scm.pull-request.diff" || citation.side !== undefined) {
		return resolveQuote(citation, content);
	}
	const onNew = resolveQuote({ ...citation, side: "NEW" }, content);
	if ("quote" in onNew) {
		citation.side = "NEW";
		return onNew;
	}
	const onOld = resolveQuote({ ...citation, side: "OLD" }, content);
	if ("quote" in onOld) {
		citation.side = "OLD";
		return onOld;
	}
	return { mismatch: `${onNew.mismatch} (no side was named; NEW was tried, then OLD)` };
}

function excerptOf(text: string): string {
	return JSON.stringify(text.length > 160 ? `${text.slice(0, 160)}…` : text);
}

/** A draft disposition; its practice slug is its stable reference within this review. */
type Recorded =
	| (({ kind: "stored" } | { kind: "revised" }) & {
			slug: string;
			negative: boolean;
			filled: string[];
	  })
	| { kind: "duplicate"; slug: string }
	| { kind: "too-large"; slug: string }
	| {
			kind: "refused";
			slug: string;
			reason: string;
			unfinished?: UnfinishedCheck;
			/** A correction by admission or of a scan's claim: the result is the draft all the same. */
			admission?: true;
	  };

/** A check that the host could not finish. It names no fault in the result, so it spends no refusal. */
interface UnfinishedCheck {
	reason: "verification_timeout" | "host_check_failed";
	step: VerificationStep;
}

const SUBMIT_VERIFICATION_MS = 25_000;

export interface TurnDemand {
	owed: () => number;
	nudge: string;
}

function problemsIn(result: unknown): number {
	const details = isRecord(result) ? result.details : undefined;
	if (!isRecord(details)) {
		return 0;
	}
	return [details.inserted, details.duplicates, details.refused]
		.map((count) => (typeof count === "number" ? count : 0))
		.reduce((sum, count) => sum + count, 0);
}

// Each review owns its draft; only the script's final return becomes a candidate.
export interface ActiveReview {
	slug: string;
	draft: Candidate | null;
	problems: ProblemDrafts;
	requireSubmission: boolean;
	/** The turn must record, so only the tools that write a result run. */
	recordOnly: boolean;
	reads: SessionReads;
	reader?: EvidenceReader;
	domainReads: Receipts;
	/** The tool that every call of this review's session must use; a question session answers only with its tool. */
	forcedTool?: string;
	scopeRefused?: boolean;
	/** The open try of the step that asked for this review; a practice without a package has none. */
	stepId?: string;
	/** Why this review has no result when the proxy refused a call for good: the provider did not fail. */
	refusedCall?: UnratedReason;
}

/**
 * The rules of the model proxy that end one review and leave the others alone. A practice that used its own limit is at
 * its end. A step that the proxy does not accept ends alone, and its practice stays open for a later attempt.
 */
const REVIEW_REFUSALS: ReadonlyMap<string, UnratedReason> = new Map([
	["PRACTICE_BUDGET", "budget"],
	["STEP_REFUSED", "error"],
]);

function providerFailed(stopReason: string, review: ActiveReview | null): boolean {
	return stopReason === "error" && review?.refusedCall === undefined;
}

interface SubmitResultDetails {
	inserted: number;
	revised: number;
	duplicates: number;
	refused: number;
}

function recordModelResponse(trace: TurnTrace, stopReason: string, message: unknown): void {
	const failed = stopReason === "error" || stopReason === "aborted";
	addModelCall(trace.modelCallTiming, message, failed);
	if (failed) {
		const failure = modelFailure(message);
		trace.modelFailures[failure.kind] = (trace.modelFailures[failure.kind] ?? 0) + 1;
		if (failure.source !== "ADAPTER") {
			trace.unattributedModelFailures += 1;
		}
		trace.lastModelFailureAt = failure.at ?? trace.lastModelFailureAt;
		trace.finalModelFailure = { ...failure, retryEndedUnsuccessfully: false };
	} else {
		trace.finalModelFailure = null;
	}
}

function recordUnsuccessfulRetryEnd(trace: TurnTrace): void {
	const final = trace.finalModelFailure;
	if (final !== null) {
		trace.finalModelFailure = { ...final, retryEndedUnsuccessfully: true };
	}
}

// A failed steer must not interrupt the active turn.
async function steer(session: AgentSession, message: string): Promise<void> {
	try {
		await session.steer(message);
	} catch (error) {
		diagnose("session.steer_failed", { error: errorKind(error) });
	}
}

/**
 * Where a diagnostic happened, by the label that the runner gave the work: the phase, the turn's
 * number and the practice's position in the practice index. A label holds a slug, and a diagnostic
 * never writes one.
 */
const PLACES = new Map<string, Record<string, DiagnosticValue>>([
	["measure", { phase: "measure" }],
	["review", { phase: "review" }],
]);

function placeOf(label: string): Record<string, DiagnosticValue> {
	return PLACES.get(label) ?? {};
}

async function settleSession(
	session: AgentSession,
	label: string,
	maxMs: number,
): Promise<boolean> {
	if (session.isIdle) {
		return true;
	}
	const started = Date.now();
	const becameIdle = async (): Promise<boolean> => {
		await session.waitForIdle();
		return true;
	};
	const idle = await Promise.race([becameIdle(), sleep(maxMs, false)]);
	// The run flag clears a beat after the prompt resolves; a wait that short is not worth a line.
	const waitedMs = Date.now() - started;
	if (!idle || waitedMs >= 1000) {
		diagnose("session.idle_wait", { ...placeOf(label), waited_ms: ms(waitedMs), idle });
	}
	return idle;
}

function preparedSectionOf(slug: string, section: string): string {
	const shown = section.trim();
	return shown
		? `\n\n#### Leads from the practice script for \`${slug}\` — starting points to check against the criteria, not verdicts\nThe full input is generated preparation, not citable evidence. Cite the captured source paths and exact text in the review brief.\n${shown}`
		: "";
}

function toolResultText(result: unknown): string {
	return jsonArray(isRecord(result) ? result.content : null)
		.map((block) => (isRecord(block) && typeof block.text === "string" ? block.text : ""))
		.filter(Boolean)
		.join("\n");
}

export interface ReviewSessionState {
	currentTurn: TurnTrace | null;
	activeSession: AgentSession | null;
	turnDemand: TurnDemand | null;
	tokensPerProblem: number;
	recordingMessageTokens: number;
	callOutputLimit: number | null;
	/** Whether the session is compacting: its summary request is not a call of the practice's own work. */
	compacting: boolean;
	lastEventAt: number;
	modelWait: ModelWait;
	/** Records the first byte of the call that this session's turn is waiting on. */
	servedTurn: (() => void) | null;
	activeReview: ActiveReview | null;
	currentTurnSlugs: readonly string[];
	/** A measuring session may submit only its assigned practice. */
	activePractice: string | null;
	/** The practice that this session was opened for, before its turn names it. */
	plannedPractice: string | null;
	openingInContext: boolean;
	sessionGuards: { cutOff: number; recordingCalls: number; stored: number };
	answeredRefusals: Set<string>;
	refusedItems: Map<string, { reason: string; resent: number }>;
	repeatedCalls: Map<string, number>;
}

// Native tools and SDK callbacks use the state of their session across awaited work.
function newSessionState(): ReviewSessionState {
	return {
		currentTurn: null,
		activeSession: null,
		turnDemand: null,
		tokensPerProblem: 1500,
		recordingMessageTokens: 0,
		callOutputLimit: null,
		compacting: false,
		lastEventAt: Date.now(),
		modelWait: newModelWait(),
		servedTurn: null,
		activeReview: null,
		currentTurnSlugs: [],
		activePractice: null,
		plannedPractice: null,
		openingInContext: false,
		sessionGuards: { cutOff: 0, recordingCalls: 0, stored: 0 },
		answeredRefusals: new Set(),
		refusedItems: new Map(),
		repeatedCalls: new Map(),
	};
}

// A submit_result the model sent is counted when its turn finishes, which releases its mark; a call a
// codemode script made is not among that turn's results.
function answeredByTool(
	scope: ReviewSessionState,
	event: Extract<AgentSessionEvent, { type: "tool_execution_end" }>,
): boolean {
	return event.toolName === "submit_result" && event.parentToolCallId === undefined
		? scope.answeredRefusals.has(event.toolCallId)
		: scope.answeredRefusals.delete(event.toolCallId);
}

// The pinned assignment says whose work a result is about; a record's place in the work does not.
// Its developer id is an internal account id. Only a conversation capture records that same id, as each
// turn's accountId, which validateConversationAttribution also matches; other captures name provider
// accounts, so there the id is not shown and a role with several holders stays unidentified.
function assignmentText(inputs: PracticeInputs | undefined): string {
	if (inputs === undefined) {
		return "";
	}
	let subject = `This result is about the ${inputs.kind} item; its assignment names no person.`;
	if (inputs.scope.kind === "SCAN") {
		subject = "This scan judges the assigned file at its pinned commit; it is about no person.";
	} else if (pinnedTree(inputs) === "repository") {
		subject =
			"This review judges the repository's files at the pinned commit as a whole; it is about no person.";
	} else if (inputs.kind === "chat.thread" && inputs.about !== null) {
		subject = `This result is about one participant of this chat.thread item, as the ${inputs.about.role} of their own turns: the turns in \`${CONVERSATION_THREAD}\` whose \`accountId\` is ${inputs.about.developerId}. Assess that participant's turns; the other turns are context.`;
	} else if (inputs.about?.role === "ASSIGNEE") {
		subject = `This result is about one ASSIGNEE of this ${inputs.kind} item; the role alone does not say which captured account that is.`;
	} else if (inputs.about !== null) {
		subject = `This result is about the ${inputs.about.role} of this ${inputs.kind} item.`;
	}
	return `## Assignment
${subject} Each captured record keeps the attribution it was captured with: its author, \`bot\` where the provider classified the account, or no author where none was captured. That attribution, not where a record appears, says who wrote it; the practice's criteria decide what it shows.

`;
}

/** How a question session starts. It gets no task prompt: that one asks for a result through the governed tools. */
function questionOpening(brief: string): string {
	return `${brief}\n\n`;
}

// An error that the runner has no class for.
const FATAL_EXIT = 2;

/** Where the runner works: the server reads `out/` of it, and no log. */
function runnerRoot(): string {
	return process.env.PI_RUNNER_CWD ?? "/workspace";
}

/**
 * Runs one review. A crash before the run installs its own handlers, such as an unreadable task, still records why in
 * out/: the server reads its reason there, never from this log.
 */
export async function runReviewJob(): Promise<void> {
	try {
		await runReview();
	} catch (error) {
		const end = { event: "review.fatal", error: errorKind(error) };
		diagnose(end.event, { error: end.error });
		try {
			const output = nodePath.join(runnerRoot(), "out");
			mkdirSync(output, { recursive: true });
			writeFileSync(nodePath.join(output, "runner-debug.json"), JSON.stringify({ end }));
		} catch {
			// The exit code alone still ends the attempt.
		}
		process.exit(FATAL_EXIT);
	}
}

async function runReview(): Promise<void> {
	const CWD = runnerRoot();
	const ENVELOPE_MISMATCH_EXIT = 42;
	const TASK_PATH = `${CWD}/task.json`;

	const taskEnvelope = readTaskEnvelope();
	const INPUT_PATHS = resolveTaskPaths(CWD, taskEnvelope.paths);
	/** The commit that the checkout holds, as the change view read it before anything untrusted ran. */
	const checkoutCommit = pinnedCheckout(CWD);
	const histories = new Map<string, PinnedHistory>();
	/** What the capture pinned for `repository`: its head, and the change's two ends. */
	function pinnedHistory(repository: string): PinnedHistory {
		let history = histories.get(repository);
		if (history === undefined) {
			const change = readChange(INPUT_PATHS.contextRoot);
			const pinned = [checkoutCommit, change?.head, change?.base].filter((id) => id != null);
			history = new PinnedHistory(repositoryObjects(repository), pinned);
			histories.set(repository, history);
		}
		return history;
	}
	const OUTPUT = `${CWD}/out`;
	const RESULT_PATH = outputPath(OUTPUT, "result.json");
	const REVIEW_STATE_PATH = outputPath(OUTPUT, "review-state.json");
	const WATCHDOG_PATH = outputPath(OUTPUT, "watchdog-killed.json");
	const USAGE_PATH = outputPath(OUTPUT, "usage.json");
	const RUNNER_DEBUG_PATH = outputPath(OUTPUT, "runner-debug.json");
	const PRACTICE_COVERAGE_PATH = outputPath(OUTPUT, "practice-coverage.json");
	const PRACTICE_SCRIPT_REPORT_PATH = outputPath(OUTPUT, "practice-scripts.json");
	const REVIEW_INPUT_ROOT = "work/review-input";
	// Compaction can remove prior recordings from the model context; retain them on disk.
	const NOTES_PATH = `${CWD}/work/notes/review.md`;

	function positiveIntegerEnv(name: string): number {
		const text = requiredEnv(name);
		const value = Number(text);
		if (!Number.isInteger(value) || value <= 0) {
			throw new Error(`${name} env var must be a positive integer, got: ${text}`);
		}
		return value;
	}
	const AGENT_BUDGET_MS = positiveIntegerEnv("AGENT_BUDGET_MS");
	const AGENT_DIR = requiredEnv("PI_CODING_AGENT_DIR");
	const LLM_PROXY_URL = requiredEnv("LLM_PROXY_URL");
	// The runner passes its credential where it is used. No process that it starts inherits it.
	const LLM_PROXY_TOKEN = takeCredential();
	// The claim of the run that the sandbox's driver started this runner for.
	const LLM_PROXY_CLAIM = parseProxyClaim(process.env.LLM_PROXY_CLAIM);
	delete process.env.LLM_PROXY_CLAIM;
	// Refusal exhaustion leaves the practice NOT_REACHED.
	const MAX_REFUSALS_PER_PRACTICE = 8;
	// The server sets what one practice may spend.
	const PER_PRACTICE_WORK: Work = {
		modelCalls: positiveIntegerEnv("PI_PRACTICE_MODEL_CALLS"),
		outputTokens: positiveIntegerEnv("PI_PRACTICE_OUTPUT_TOKENS"),
		inputTokens: positiveIntegerEnv("PI_PRACTICE_INPUT_TOKENS"),
	};
	// The server sets how many practice sessions may run at once: the calls that the model pool lets this review hold.
	// A wider review measures its practices in waves of that size.
	const SESSION_LIMIT = positiveIntegerEnv("PI_SESSION_LIMIT");
	// Abort a stalled stream independently of the turn's work budget. A call that waits for its first
	// byte is not stalled: the proxy answers it when the pool grants it, or refuses it at the deadline.
	const STALL_MS = 300_000;
	// Reaching the model's output limit can leave its tool arguments incomplete.
	let outputLimit = Number.POSITIVE_INFINITY;
	const CUT_OFF_ABORT = 2;

	const STALL_CHECK_MS = 1000;

	// The instant the watchdog below counts from. Every stage deadline starts later than this, so it is
	// the only reading against which the process budget means anything.
	const PROCESS_START_MS = Date.now();
	// The sandbox stops the runner at its work deadline (gateway-run.ts), which counts from before the workspace download.
	// A wait for the gateway ends early enough for the unreachable attempts (1 + 2 + 4 s) and the output, so an outage
	// that outlasts the work exits retryable, not as a work timeout.
	const GATEWAY_EXIT_RESERVE_MS = 15_000;
	const sandboxWorkDeadline = Number(process.env.SANDBOX_WORK_DEADLINE_MS);
	const gatewayPatienceEnd = Math.min(
		PROCESS_START_MS + AGENT_BUDGET_MS,
		Number.isSafeInteger(sandboxWorkDeadline)
			? sandboxWorkDeadline - GATEWAY_EXIT_RESERVE_MS
			: Number.POSITIVE_INFINITY,
	);
	/** Until then, a gateway call waits out a refused connection (gateway-connection.ts). */
	const gatewayPatience = (): AbortSignal =>
		AbortSignal.timeout(Math.max(0, gatewayPatienceEnd - Date.now()));

	// Node's fetch gives up after 5 minutes without response headers, but a model call can wait longer
	// for its pool's grant. The proxy answers or refuses every waiting call by the attempt's deadline,
	// so the runner waits as long as the proxy does. The SDK sets this dispatcher only in its own CLI.
	const sdkUndici: unknown = createRequire(import.meta.resolve("@earendil-works/pi-coding-agent"))(
		"undici",
	);
	if (
		!isRecord(sdkUndici) ||
		typeof sdkUndici.Agent !== "function" ||
		typeof sdkUndici.setGlobalDispatcher !== "function"
	) {
		throw new Error("the SDK's HTTP client is not available");
	}
	Reflect.apply(sdkUndici.setGlobalDispatcher, sdkUndici, [
		Reflect.construct(sdkUndici.Agent, [{ headersTimeout: 0 }]),
	]);

	// The watchdog stops the process this long after the budget. A stop at the budget end must leave the runner
	// END_RESERVE_MS of it to record and stage what it measured, so no wait after the budget end runs past CLOSE_BY.
	const WATCHDOG_GRACE_MS = 30_000;
	const END_RESERVE_MS = 10_000;
	const CLOSE_BY = PROCESS_START_MS + AGENT_BUDGET_MS + WATCHDOG_GRACE_MS - END_RESERVE_MS;
	setTimeout(() => {
		diagnose("watchdog.exited", { after_ms: AGENT_BUDGET_MS + WATCHDOG_GRACE_MS });
		// What each open session waited on when the budget ran out, written before the output is finalized in case that
		// fails.
		try {
			runnerDebug.end = { event: "watchdog.exited" };
			persistRunnerDebug();
		} catch {
			/* best-effort — already exiting */
		}
		// First, because finalizing removes from out/ whatever the session left there — which would
		// include the marker written next.
		finalizeOutputQuietly();
		try {
			writeFileSync(
				WATCHDOG_PATH,
				JSON.stringify({
					budgetMs: AGENT_BUDGET_MS,
					elapsedMs: AGENT_BUDGET_MS + WATCHDOG_GRACE_MS,
					reason: "runtime exceeded budget + 30s grace, hard-killed by watchdog",
				}),
			);
		} catch {
			/* best-effort — already exiting */
		}
		process.exit(3);
	}, AGENT_BUDGET_MS + WATCHDOG_GRACE_MS).unref();

	mkdirSync(OUTPUT, { recursive: true });

	function readPracticeIndex() {
		return practiceIndexSchema.parse(JSON.parse(readFileSync(INPUT_PATHS.practiceIndex, "utf8")));
	}

	const folderIndex: unknown = JSON.parse(readFileSync(INPUT_PATHS.manifest, "utf8"));
	const {
		availableSourceKinds,
		completeSourceKinds,
		partialSourceKinds,
		unreadOnlySourceKinds,
		sourceExtents,
		sourceFileSources,
		derivedFileSources,
		citationCapabilities,
	} = folderCitationIndex(folderIndex);
	/** A search can bound its claim to the text of a source whose capture left out only unread content. */
	const unboundedSourceKinds = new Set(
		[...partialSourceKinds].filter((kind) => !unreadOnlySourceKinds.has(kind)),
	);
	const capturedTexts = citableTextIndex(folderIndex);
	const availableSourceKindValues = [...availableSourceKinds].toSorted();
	const practiceIndex = readPracticeIndex();
	const workflowRuns = readWorkflowRuns(`${CWD}/inputs/workflows`);
	/** A practice's position in the practice index: what a diagnostic names it by. */
	function practiceAt(slug: string): number | undefined {
		const position = practiceIndex.findIndex((practice) => practice.slug === slug);
		return position === -1 ? undefined : position;
	}

	/** The one declared set of a practice: its brief shows it, and its guard and citations follow it. */
	function declaredOf(slug: string | null): Set<string> {
		const practice = practiceIndex.find((entry) => entry.slug === slug);
		// A search that must be exhaustive over a source has to be able to read it.
		return new Set([...(practice?.readsSources ?? []), ...(practice?.exhaustiveSources ?? [])]);
	}

	/** A scan has no questions: the server refuses them, and this keeps a scan's review its own. */
	function questionsOf(slug: string): readonly PracticeQuestion[] | undefined {
		return assignedInputs.get(slug)?.scope.kind === "SCAN"
			? undefined
			: practiceIndex.find((practice) => practice.slug === slug)?.questions;
	}

	function declaredSourcesOf(slug: string | null): DeclaredSources {
		return {
			readable: readableKinds(declaredOf(slug)),
			fileKinds: sourceFileSources,
			contextRoot: taskEnvelope.paths.contextRoot,
			repositoryRoot: taskEnvelope.paths.repositoryRoot,
		};
	}

	// ABSENT is sound only over sources the practice declares exhaustive.
	const practiceExhaustiveSources = new Map(
		practiceIndex.map((practice) => [practice.slug, new Set(practice.exhaustiveSources)]),
	);

	const usageTotals: UsageTotals = {
		model: null,
		inputTokens: 0,
		outputTokens: 0,
		reasoningTokens: 0,
		cacheReadTokens: 0,
		cacheWriteTokens: 0,
		costUsd: 0,
		totalCalls: 0,
	};

	const runnerDebug: {
		attempts: AttemptDebug[];
		turns: TurnTrace[];
		usageTotals: UsageTotals;
		sessionsAtOnce?: number;
		/** Each practice's required brief sources: sizes and read state only, never their text. */
		practiceSources: Record<string, RequiredSourceTrace[]>;
		/** The diagnostic the runner ended on, so the server can name why without the sandbox log: closed codes only. */
		end?: { event: string; reason?: string; error?: string };
		/**
		 * The sessions still open when the file was last written, and what each waits on. Written as they change, so a
		 * runner that the watchdog stops still names its stuck calls.
		 */
		open?: OpenSession[];
		/** Each correction that a practice's sessions had, in order, as the admission refusal codes that it answered. */
		corrections?: Record<string, string[][]>;
		/** Each practice of a team's work: the outcome of each pass, and which one was kept. */
		reviewPasses: ReviewPassesTrace[];
	} = {
		practiceSources: {},
		reviewPasses: [],
		attempts: [],
		turns: [],
		usageTotals,
	};

	const sessionScopes = new AsyncLocalStorage<ReviewSessionState>();
	const rootSessionState = newSessionState();
	const activeScopes = new Set<ReviewSessionState>();
	const sessionState = () => sessionScopes.getStore() ?? rootSessionState;

	const TRACE_REASON_CHARS = 140;
	const reviewState = new Map<string, Candidate>();
	const executions = new Map<string, ProgramOutcome>();
	let unreachedReason: "deadline" | "budget" | "error" | "unavailable" = "deadline";

	const assignedInputs = new Map<string, PracticeInputs>();
	const assignmentReceipts = new Map<string, readonly ReadReceipt[]>();
	const sessionFiles = new Map<string, Set<string>>();
	/** The transcript of each closed session of a team review, by its path, until the run ends. */
	const heldTranscripts = new Map<string, Buffer>();
	/** Why a closed session's transcript is still on the disk, by its practice. */
	const exposedTranscripts = new Map<string, Error>();
	const runtimeNonResults: { practiceSlug: string; reason: string }[] = [];
	/** The answers to each practice's questions; a trial keeps them beside its result. */
	const questionAnswers = new Map<string, StoredAnswer[]>();
	const workflowAnswers: ScopeContext["records"]["workflowAnswers"] = new Map();
	function admissionRequest() {
		return {
			contractVersion: 3,
			nonResults: runtimeNonResults.toSorted((a, b) =>
				compareSlugs(a.practiceSlug, b.practiceSlug),
			),
			reviewId: taskEnvelope.reviewId,
			jobId: taskEnvelope.jobId,
			attempt: taskEnvelope.attempt,
			results: [...reviewState]
				.toSorted(([a], [b]) => compareSlugs(a, b))
				.map(([practiceSlug, candidate]) => {
					const assigned = assignedInputs.get(practiceSlug);
					if (assigned === undefined) {
						throw new Error(`no frozen assignment for ${practiceSlug}`);
					}
					const answer = workflowAnswers.get(practiceSlug);
					return {
						practiceSlug,
						itemId: assigned.scope.item.id,
						itemVersion: assigned.scope.version,
						candidate,
						readReceipts: assignmentReceipts.get(practiceSlug) ?? [],
						...(answer !== undefined && "stepPath" in answer ? answer : {}),
					};
				}),
		};
	}

	const stagedPractices = new Set<string>();
	const skippedPractices = new Set<string>();
	/** The practices whose own limit the gateway found used. */
	const refusedForBudget = new Set<string>();
	/** Whether the gateway refused a step, so that another attempt has to try its practice again. */
	let stepRefused = false;
	let stagingFailure: { error: unknown } | undefined;
	let gatewayFailure: GatewayUnavailableError | undefined;
	/** The failure that ended the first parallel session; a lost gateway exits retryable on both paths. */
	let sessionFailure: { error: unknown } | undefined;
	type ProgramStop = NonNullable<ProgramOutcome["stopReason"]>;
	const runtimeReasons: Partial<Record<ProgramStop, string>> = {
		budget: "BUDGET",
		"too-large": "EVIDENCE_TOO_LARGE",
		deadline: "DEADLINE",
		cancelled: "CANCELLED",
		unavailable: "EXECUTION_INCOMPLETE",
	};
	function nonResultReason(practiceSlug: string, stop: ProgramStop): string {
		const answer = workflowAnswers.get(practiceSlug);
		return answer !== undefined && "refused" in answer
			? answer.refused
			: (runtimeReasons[stop] ?? "EXECUTION_FAILED");
	}
	async function stageEnded(practiceSlug: string): Promise<boolean> {
		if (stagedPractices.has(practiceSlug) || skippedPractices.has(practiceSlug)) {
			return true;
		}
		const request = admissionRequest();
		const results = request.results.filter((result) => result.practiceSlug === practiceSlug);
		const stop = executions.get(practiceSlug)?.stopReason ?? unreachedReason;
		// An interrupted measurement stays open for another attempt. Only a completed result or a
		// terminal runtime refusal can end its membership.
		if (
			results.length === 0 &&
			(stop === "unavailable" || stop === "error" || stop === "deadline")
		) {
			return false;
		}
		try {
			await stagePractice(
				practiceSlug,
				{
					...request,
					results,
					nonResults:
						results.length > 0
							? []
							: [{ practiceSlug, reason: nonResultReason(practiceSlug, stop) }],
					...(questionAnswers.has(practiceSlug)
						? { questions: [{ practiceSlug, answers: questionAnswers.get(practiceSlug) }] }
						: {}),
				},
				async (body, signal) =>
					fetch(`${LLM_PROXY_URL}/stage-result`, {
						method: "POST",
						signal,
						headers: {
							authorization: `Bearer ${LLM_PROXY_TOKEN}`,
							...LLM_PROXY_CLAIM,
							"content-type": "application/json",
							...(hasText(process.env.TRACEPARENT) ? { traceparent: process.env.TRACEPARENT } : {}),
						},
						body: redactCredentials(body),
					}),
				gatewayPatience(),
			);
			stagedPractices.add(practiceSlug);
			return true;
		} catch (error) {
			// A server error for one practice leaves the others to stage; an unreachable server reaches none.
			// Any other error replaces an earlier server error, so an unreachable server still exits retryable.
			if (!isAdmissionServerError(error)) {
				stagingFailure = { error };
				throw error;
			}
			stagingFailure ??= { error };
			diagnose("practice.staging_failed", { practice: practiceAt(practiceSlug) });
			return false;
		}
	}

	/** Emits the runner's last diagnostic and keeps its closed codes for runner-debug.json. */
	function ended(
		event: string,
		fields: { reason?: string; error?: string; unanswered_calls?: number } = {},
	) {
		diagnose(event, fields);
		runnerDebug.end = { event, reason: fields.reason, error: fields.error };
	}

	function persistUsage() {
		writeFileSync(USAGE_PATH, JSON.stringify(usageTotals, null, 2));
	}
	function openSessions(now = Date.now()): OpenSession[] {
		// A serial review runs its turns in the root session, which no parallel session joins.
		const open = rootSessionState.currentTurn === null ? [] : [rootSessionState];
		return [...open, ...activeScopes].map((scope) => {
			const turn = scope.currentTurn;
			const waiting = scope.modelWait.waitingSince();
			return {
				practice: scope.activePractice ?? scope.plannedPractice,
				phase: turn === null ? "starting" : "turn",
				...(turn === null
					? {}
					: { turn: turn.label, turnMs: now - turn.durationMs, calls: turn.calls }),
				...(waiting === null ? {} : { modelWaitMs: now - waiting }),
				quietMs: now - scope.lastEventAt,
			};
		});
	}
	function reviewedInPasses(slug: string | null | undefined): boolean {
		const inputs = slug == null ? undefined : assignedInputs.get(slug);
		return inputs !== undefined && isTeamWork(inputs.kind);
	}
	/**
	 * Until the practice or the run ends, the file leaves out what a team review's refusals and corrections say: they
	 * quote the result of a pass or tell its outcome, and a later pass has a shell in the same workspace.
	 */
	function persistRunnerDebug(runEnded = false) {
		const withheld = (slug: string | undefined) =>
			!runEnded && slug !== undefined && !executions.has(slug) && reviewedInPasses(slug);
		const turns = runnerDebug.turns
			.toSorted((a, b) =>
				a.practiceSlug !== undefined && b.practiceSlug !== undefined
					? compareSlugs(a.practiceSlug, b.practiceSlug)
					: 0,
			)
			.map((turn) =>
				withheld(turn.practiceSlug) ? { ...turn, refusalReasons: [], toolErrorReasons: [] } : turn,
			);
		const corrections =
			runnerDebug.corrections &&
			Object.fromEntries(
				Object.entries(runnerDebug.corrections).filter(([slug]) => !withheld(slug)),
			);
		// Rewritten while sessions run, and a stopped sandbox uploads what is there: a whole file or the last one.
		const temporaryPath = `${RUNNER_DEBUG_PATH}.tmp`;
		writeFileSync(
			temporaryPath,
			JSON.stringify({ ...runnerDebug, turns, corrections, open: openSessions() }, null, 2),
		);
		renameSync(temporaryPath, RUNNER_DEBUG_PATH);
	}
	function persistReviewState() {
		writeFileSync(REVIEW_STATE_PATH, JSON.stringify(admissionRequest(), null, 2));
	}

	// The server can seal a run with only deliberate withholdings, even when no practice returned a result. A
	// practice that used its own limit is at its end too, when a package checks it or the gateway ended it.
	function everyPracticeWithheld(): boolean {
		return (
			practiceIndex.length > 0 &&
			practiceIndex.every(({ slug }) => {
				const stop = executions.get(slug)?.stopReason;
				return (
					skippedPractices.has(slug) ||
					stop === "too-large" ||
					(stop === "budget" &&
						stagedPractices.has(slug) &&
						(refusedForBudget.has(slug) ||
							workflowRuns.some((workflow) =>
								workflow.assignments.some((assignment) => assignment.slug === slug),
							)))
				);
			})
		);
	}

	function maybeWriteResultFile(): boolean {
		if (reviewState.size === 0 && !everyPracticeWithheld()) {
			return false;
		}
		writeFileSync(RESULT_PATH, JSON.stringify(admissionRequest(), null, 2));
		return true;
	}

	function programOf(slug: string): PracticeProgram {
		const file = nodePath.join(INPUT_PATHS.practiceScripts, `${slug}.ts`);
		return existsSync(file)
			? { script: { path: file, source: readFileSync(file) } }
			: { script: null };
	}

	function persistExecutionReport(): void {
		// A practice cut off before its outcome was kept is reported not reached, which opened no session.
		const entries = practiceIndex.map((practice) => {
			const done = executions.get(practice.slug);
			const workflow = workflowRuns.find(({ assignments }) =>
				assignments.some(({ slug }) => slug === practice.slug),
			);
			const outcome =
				done === undefined
					? notReachedOutcome(programOf(practice.slug), unreachedReason)
					: { ...done, reviewSessions: reviewSessionsOf(practice.slug) };
			return [
				practice.slug,
				workflow === undefined
					? outcome
					: { ...outcome, program: { kind: "custom" as const, digest: workflow.packageDigest } },
			] as const;
		});
		writeFileSync(PRACTICE_SCRIPT_REPORT_PATH, executionReport(entries));
	}

	// out/ is the sandbox's own claim, so the runner writes every file in it last, from memory, and
	// removes whatever else a session left there.
	function finalizeOutput(): void {
		try {
			const written = new Set<string>();
			const persist = (path: string, write: () => unknown) => {
				if (write() !== false) {
					written.add(path);
				}
			};
			persist(REVIEW_STATE_PATH, persistReviewState);
			persist(RESULT_PATH, maybeWriteResultFile);
			persist(USAGE_PATH, persistUsage);
			persist(RUNNER_DEBUG_PATH, () => persistRunnerDebug(true));
			if (practiceCoverageLedger !== null) {
				persist(PRACTICE_COVERAGE_PATH, persistPracticeCoverage);
			}
			persist(PRACTICE_SCRIPT_REPORT_PATH, persistExecutionReport);
			for (const entry of readdirSync(OUTPUT)) {
				const path = `${OUTPUT}/${entry}`;
				if (!written.has(path)) {
					rmSync(path, { recursive: true, force: true });
				}
			}
		} finally {
			// A run whose output fails needs its traces most.
			returnTranscripts();
		}
	}

	/** The run's traces are taken from these files. The run's own end does not depend on them. */
	function returnTranscripts(): void {
		for (const [file, transcript] of heldTranscripts) {
			try {
				mkdirSync(nodePath.dirname(file), { recursive: true });
				// A session's shell can leave a link at this path, which the write must not follow.
				writeFileSync(file, transcript, { flag: "wx" });
			} catch (error) {
				diagnose("output.failed", { error: errorKind(error) });
			}
		}
		heldTranscripts.clear();
	}

	/**
	 * Takes a closed session's transcript off the disk when its practice is reviewed in passes: a later pass has a shell
	 * in the same workspace, and must not find what an earlier one decided. `finalizeOutput` writes it back. If it cannot
	 * be taken, no later pass starts.
	 */
	function holdTranscript(session: AgentSession): void {
		const slug = sessionState().activePractice;
		const file = session.sessionManager.getSessionFile();
		if (slug === null || !reviewedInPasses(slug) || file === undefined) {
			return;
		}
		try {
			const transcript = readFileSync(file);
			rmSync(file);
			heldTranscripts.set(file, transcript);
		} catch (error) {
			// The SDK creates the file with the first message, so a session that never got one has none.
			if (error instanceof Error && "code" in error && error.code === "ENOENT") {
				return;
			}
			exposedTranscripts.set(slug, error instanceof Error ? error : new Error(String(error)));
		}
	}

	function hasPersistedReviewState(): boolean {
		return reviewState.size > 0;
	}

	function promptWithPaths(text: string): string {
		const {
			contextRoot,
			repositoryRoot,
			manifest,
			practiceIndex: indexPath,
			preparedFeedback,
		} = taskEnvelope.paths;
		const paths: Record<string, string> = {
			contextRoot,
			repositoryRoot,
			manifest,
			practiceIndex: indexPath,
			practiceRoot: nodePath.dirname(indexPath),
			historyRoot: nodePath.dirname(preparedFeedback),
		};
		return text.replaceAll(
			/<(?<path>contextRoot|repositoryRoot|manifest|practiceIndex|practiceRoot|historyRoot)>/gu,
			(placeholder, key: string) => paths[key] ?? placeholder,
		);
	}

	function validateConversationAttribution(
		submission: { problems?: readonly Problem[] },
		assignment: PracticeInputs | undefined,
	): void {
		const thread = `${CWD}/${CONVERSATION_THREAD}`;
		if (assignment?.kind === "chat.thread" && assignment.about !== null && existsSync(thread)) {
			const turns = readFileSync(thread, "utf8");
			const { developerId } = assignment.about;
			if (
				(submission.problems ?? []).some(
					(problem) => !citesReviewedTurn(problem.citations, turns, developerId),
				)
			) {
				throw new Error(
					`each problem of a NOT_MET of this conversation review must cite a turn of the participant under review: quote a ` +
						`line inside a turn of ${CONVERSATION_THREAD} whose accountId equals about.developerId. The other turns are ` +
						"context, and a lapse that only they show is not this participant's",
				);
			}
		}
	}

	function citationSources(slug: string): CitationSources {
		const scan =
			pinnedTree(assignedInputs.get(slug)) === null
				? null
				: sourcesForPractice(slug, captureSources());
		return {
			sourceFiles: sourceFileSources,
			capturedTexts,
			citationCapabilities,
			sandboxRoot: CWD,
			repositoryRoot: taskEnvelope.paths.repositoryRoot,
			headRevision:
				scan?.headRevision ?? checkoutCommit ?? readChange(INPUT_PATHS.contextRoot)?.head ?? null,
			...(scan === null ? {} : { treeSourceFile: scan.treeSourceFile }),
			...(questionsOf(slug) === undefined ? {} : { briefOnly: true }),
		};
	}

	function validateCitationScope(citations: readonly Citation[], slug: string): void {
		const inputs = assignedInputs.get(slug);
		const tree = pinnedTree(inputs);
		if (inputs === undefined || tree === null) {
			return;
		}
		const head = citationSources(slug).headRevision;
		if (citations.some((citation) => citation.commit !== head)) {
			throw new Error(
				`a ${tree === "file" ? "scan" : "repository"} citation must cite the pinned repository commit`,
			);
		}
		const { scope } = inputs;
		if (scope.kind !== "SCAN") {
			// The repository's own pair reads its whole captured tree, and only that tree.
			if (
				citations.some(
					(citation) =>
						citation.sourceKind === TREE_SOURCE &&
						!capturedTexts.some(
							(text) =>
								text.source === TREE_SOURCE && text.path === citation.path && text.commit === head,
						),
				)
			) {
				throw new Error(
					"a repository citation is outside the captured tree. Cite a file that read() returns at the pinned commit, by its path in the repository.",
				);
			}
			return;
		}
		const contextPaths = practiceIndex.find((practice) => practice.slug === slug)?.contextPaths;
		const allowed = new Set([scope.item.path, ...(contextPaths ?? [])]);
		if (citations.some((citation) => !allowed.has(citation.path))) {
			throw new Error(
				`a scan citation is outside its frozen context. Correction example: read(${JSON.stringify({ path: scope.item.path })}), then cite the exact text from the assigned file.`,
			);
		}
	}

	function validateProblemClaims(problems: readonly Problem[], slug: string): void {
		validateConfirmedProblems(problems, questionsOf(slug) !== undefined);
		const submission = { problems };
		validateDomainBasis(submission, assignedInputs.get(slug));
		const criteria = criteriaFileOf(slug);
		// A session that was shown no criteria cannot quote them: admission decides.
		if (criteria !== null) {
			validateDutyQuotes(
				problems,
				criteria,
				practiceIndex.find((practice) => practice.slug === slug)?.questions ?? [],
			);
		}
		validateChangeBasis(
			submission,
			existsSync(`${CWD}/${CHANGE_ROOT}/diff.patch`)
				? readFileSync(`${CWD}/${CHANGE_ROOT}/diff.patch`, "utf8")
				: "",
			readChange(INPUT_PATHS.contextRoot),
		);
		validateConversationAttribution(submission, assignedInputs.get(slug));
	}

	async function validateProblemDraft(
		raw: unknown,
		slug: string,
	): Promise<Problem & { key: string }> {
		const notes: string[] = [];
		const problem = normalizeProblem(raw, notes, citationSources(slug));
		if (problem.key === undefined) {
			throw new Error("A local problem draft requires a stable key.");
		}
		validateCitationScope(problem.citations, slug);
		validateCitationSources(problem.citations, availableSourceKinds, sourceFileSources);
		for (const citation of problem.citations) {
			await verifySubmissionCitation(citation, notes);
		}
		validateProblemClaims([problem], slug);
		return { ...problem, key: problem.key };
	}

	/** Checks a result as submit_result keeps it. It throws a refusal, a timeout or a failed host read, nothing else. */
	async function validateSubmission(
		raw: unknown,
		slug: string,
		measureCoverage: (citations: readonly Citation[]) => Coverage,
		reads: SessionReads,
		signal: AbortSignal,
	): Promise<Validated> {
		try {
			return await checkSubmission(raw, slug, measureCoverage, reads, signal);
		} catch (error) {
			throw asRefusal(error);
		}
	}

	async function checkSubmission(
		raw: unknown,
		slug: string,
		measureCoverage: (citations: readonly Citation[]) => Coverage,
		reads: SessionReads,
		signal: AbortSignal,
	): Promise<Validated> {
		const notes: string[] = [];
		// A question session cannot read more, so no refusal of its result tells it to.
		const briefOnly = questionsOf(slug) !== undefined;
		const submission = normalizeSubmission(
			raw,
			notes,
			(sourceFile) => sourceFileSources.get(sourceFile),
			citationSources(slug),
		);
		const citations = submissionCitations(submission);
		validateCitationScope(citations, slug);

		try {
			validateEvidenceSources(submission, availableSourceKinds, sourceFileSources);
		} catch (error) {
			throw new Error(
				`${errorText(error)}. ${briefOnly ? CITE_THE_BRIEF : `Correction example: read(${JSON.stringify({ path: taskEnvelope.paths.manifest })}), then cite a captured source listed there.`}`,
				{ cause: error },
			);
		}
		validateSearchScope(
			submission,
			practiceExhaustiveSources.get(slug) ?? new Set(),
			availableSourceKinds,
			unboundedSourceKinds,
		);
		validateInapplicabilityScope(submission, availableSourceKinds, partialSourceKinds);
		const assignment = assignedInputs.get(slug);
		const scan = assignment?.scope.kind === "SCAN";

		if (
			(submission.outcome === "DOES_NOT_APPLY" || submission.outcome === "COULD_NOT_DETERMINE") &&
			!scan &&
			availableSourceKinds.has(DIFF_SOURCE) &&
			practiceIndex
				.find((practice) => practice.slug === slug)
				?.readsSources.includes(DIFF_SOURCE) === true &&
			!reads.hasRead(`${CHANGE_ROOT}/diff.patch`)
		) {
			throw new UnreadEvidenceError(
				`a result that decides nothing must show it read the change: content of ${CHANGE_ROOT}/diff.patch must be in this session's opening or read in this session. Call read(${JSON.stringify({ path: `${CHANGE_ROOT}/diff.patch` })}), judge from what it returns, then submit again. ` +
					`Another practice's reads and a list of consulted sources cannot establish this session's access.${reads.bashNote(
						[`${CHANGE_ROOT}/diff.patch`],
					)}`,
			);
		}
		for (const citation of citations) {
			await verifyStep(slug, "verify_citation", signal, async () =>
				verifySubmissionCitation(citation, notes, signal),
			);
		}
		validateProblemClaims(submission.problems ?? [], slug);
		await verifyStep(slug, "prove_searches", signal, async () =>
			reads.proveSearches(async (root, claims) => proveSearches(root, claims, { signal })),
		);
		const coverage = measureCoverage(citations);
		// A scan's search covers its assigned file, which it must read whole.
		const unread = scan
			? undefined
			: unreadCheckoutClaim(submission, coverage, {
					checkout: citationCapabilities.has(TREE_SOURCE)
						? {
								root: existsSync(`${INPUT_PATHS.repositoryRoot}/.git`)
									? INPUT_PATHS.repositoryRoot
									: undefined,
								complete: completeSourceKinds.has(TREE_SOURCE),
							}
						: undefined,
					ask: !askedAboutCheckout.has(slug),
					askUntied: !askedAboutCheckout.has(`${slug}:untied`),
					askHits: !askedAboutCheckout.has(`${slug}:hits`),
				});
		if (unread !== undefined) {
			askedAboutCheckout.add(unread.kind === undefined ? slug : `${slug}:${unread.kind}`);
			throw new UnreadEvidenceError(
				briefOnly
					? "the answer says that the repository lacks something beyond the cited lines, and you cannot search it. Claim only what the brief shows, or answer open."
					: unread.text,
			);
		}
		const parsed = parseCandidate({ ...submission, coverage });
		if (!parsed.ok) {
			if (parsed.reasonCode === "met_coverage_incomplete") {
				throw new UnreadEvidenceError(
					briefOnly
						? `the answer cites a file that the brief does not show whole. ${CITE_THE_BRIEF}`
						: incompleteCoverageText(coverage, reads, scan),
					coverage.scope ? rangeLines(reads.remaining(DIFF_PATCH) ?? []) : 0,
				);
			}
			throw new Error(`${parsed.reasonCode}: ${parsed.message}`);
		}
		return { candidate: parsed.candidate, notes };
	}

	async function verifyStep(
		slug: string,
		step: VerificationStep,
		signal: AbortSignal,
		operation: () => Promise<void>,
	): Promise<void> {
		const started = performance.now();
		try {
			await awaitAbortable(signal, operation);
		} catch (error) {
			throw verificationFailure(step, error, signal.aborted);
		} finally {
			diagnose("practice.verification_step", {
				practice: practiceAt(slug),
				verification_step: step,
				duration_ms: ms(performance.now() - started),
			});
		}
	}

	async function verifySubmissionCitation(
		citation: Citation,
		notes: string[],
		signal?: AbortSignal,
	): Promise<void> {
		const slug = sessionState().activeReview?.slug;
		const briefOnly = slug !== undefined && questionsOf(slug) !== undefined;
		const preparedInput = slug === undefined ? null : `${REVIEW_INPUT_ROOT}/${slug}.json`;
		if (
			preparedInput !== null &&
			citation.path === preparedInput &&
			existsSync(`${CWD}/${preparedInput}`)
		) {
			throw new RefusalError(
				`${citation.path} is generated practice preparation, not captured evidence. Read the captured source paths in the review brief, or read(${JSON.stringify({ path: taskEnvelope.paths.manifest })}), then cite a captured source listed there.`,
			);
		}
		if (citation.sourceKind !== DIFF_SOURCE) {
			requireCitationCapabilities(citation, notes);
		}
		if (citation.sourceKind === TREE_SOURCE && citation.path.startsWith(".git/")) {
			const recordPath = [...sourceFileSources.keys()].find((path) =>
				path.endsWith("/commits.json"),
			);
			const commit =
				citation.commit ?? /commit (?<sha>[0-9a-f]{40,64})/u.exec(citation.quote)?.groups?.sha;
			const text =
				recordPath === undefined ? null : readFileSync(nodePath.resolve(CWD, recordPath), "utf8");
			const line =
				commit === undefined
					? -1
					: (text?.split("\n").findIndex((textLine) => textLine.includes(commit)) ?? -1);
			const readCommits = briefOnly
				? CITE_THE_BRIEF
				: `Read the captured commit record, for example read(${JSON.stringify({ path: recordPath ?? `${taskEnvelope.paths.contextRoot}/commits.json` })}), then quote its exact text.`;
			const example =
				recordPath !== undefined && commit !== undefined && line >= 0
					? `Corrected citation example: ${JSON.stringify({ path: recordPath, startLine: line + 1, quote: commit })}. ` +
						"Cite the captured commit record for commit facts. Reassess your claim against that record."
					: readCommits;
			throw new RefusalError(
				`A Git log is not the content of ${citation.path}. The captured HEAD identifies the tree. It is not a repository file that can quote Git history. ${example}`,
			);
		}
		// Match admission: repository quotes use Git blobs; change quotes use the derived diff.
		const registered = citation.sourceKind === DIFF_SOURCE ? null : capturedText(citation);
		const content = registered ?? (await citedContent(citation, signal));
		const resolved =
			registered === null
				? resolveCited(citation, content)
				: resolveCapturedText(citation, registered);
		if ("mismatch" in resolved) {
			throw new RefusalError(
				`citation does not match ${citation.path}:${citation.startLine}-${citation.endLine} ` +
					`(${citation.side ?? "text"}) in '${citation.sourcePath}': ${resolved.mismatch}. ${citationCorrectionExample(citation, typeof content === "string" ? content : null, briefOnly)}`,
			);
		}
		const cited = `${citation.path}:${citation.startLine}-${citation.endLine}`;
		if (!citation.quote.trim()) {
			notes.push(`${cited} recorded ${excerptOf(resolved.quote)}`);
		}
		if (resolved.path !== undefined && resolved.side !== undefined) {
			citation.path = resolved.path;
			citation.side = resolved.side;
		}
		if (resolved.startLine !== undefined && resolved.endLine !== undefined) {
			notes.push(
				`${cited} does not hold that text; it is at ${citation.path}:${resolved.startLine}-${resolved.endLine}${resolved.side === undefined ? "" : ` (${resolved.side})`}, recorded there`,
			);
			citation.startLine = resolved.startLine;
			citation.endLine = resolved.endLine;
		}
		citation.quote = resolved.quote;
		if (citation.sourceKind === DIFF_SOURCE) {
			requireCitationCapabilities(citation, notes);
		}
	}

	function requireCitationCapabilities(citation: Citation, notes: string[]): void {
		const flags = citationCapabilities.get(citation.sourceKind);
		if (flags === undefined) {
			throw new RefusalError(
				`the source catalog declares no citation capabilities for ${citation.sourceKind}`,
			);
		}
		// A source without sides has one text at the cited version. The quote must still match it.
		if (flags.side === "FORBIDDEN" && citation.side !== undefined) {
			delete citation.side;
			notes.push(`dropped side from ${citation.path} because the source catalog forbids it`);
		}
		if (flags.commit === "FORBIDDEN" && citation.commit !== undefined) {
			delete citation.commit;
			notes.push(`dropped commit from ${citation.path} because the source catalog forbids it`);
		}
		const capabilityError = validateCitationCapabilities(citation, flags);
		if (capabilityError !== undefined) {
			throw new RefusalError(
				`${capabilityError} for ${citation.sourcePath}. Corrected citation example: ${JSON.stringify(citation)}.`,
			);
		}
	}

	// Git classifies a file as binary when its first 8000 bytes contain NUL.
	const BINARY = Symbol("binary");

	// A model cannot know which captured commit holds a text, so an omitted commit means the reviewed version of its side.
	function reviewedVersion(citation: Citation, matches: readonly CitableText[]): CitableText {
		const change = readChange(INPUT_PATHS.contextRoot);
		const reviewed = (citation.side ?? "NEW") === "OLD" ? change?.base : change?.head;
		const pinned =
			citation.commit === undefined ? matches.filter((entry) => entry.commit === reviewed) : [];
		const [only] = pinned;
		if (pinned.length === 1 && only !== undefined) {
			return only;
		}
		const commits = [...new Set(matches.map((entry) => entry.commit ?? "none"))];
		throw new RefusalError(
			`citation names text captured at several commits (${commits.join(", ")}); add the commit you read. Corrected citation example: ${JSON.stringify({ ...citation, commit: commits[0] })}.`,
		);
	}

	function capturedText(citation: Citation): string | null {
		const matches = capturedTexts.filter(
			(entry) =>
				entry.source === citation.sourceKind &&
				entry.path === citation.path &&
				entry.side === (citation.side ?? "NEW") &&
				(citation.commit === undefined || entry.commit === citation.commit),
		);
		if (matches.length === 0) {
			return null;
		}
		const proof = matches.length === 1 ? matches[0] : reviewedVersion(citation, matches);
		if (proof === undefined) {
			throw new Error("the captured text proof is absent");
		}
		const bytes = readFileSync(nodePath.resolve(CWD, proof.stagedPath));
		if (createHash("sha256").update(bytes).digest("hex") !== proof.sha256) {
			throw new Error("the captured text digest changed");
		}
		return new TextDecoder("utf-8", { fatal: true, ignoreBOM: true }).decode(bytes);
	}

	async function citedContent(
		citation: Citation,
		signal?: AbortSignal,
	): Promise<string | typeof BINARY | typeof UNREADABLE | typeof TOO_LARGE | null> {
		if (citation.sourceKind === TREE_SOURCE) {
			if (citation.commit === undefined) {
				return readCheckoutFile(citation.path, citationRepository(citation));
			}
			const repository = citationRepository(citation);
			const blob = await readPinnedObject(
				repositoryObjects(repository),
				pinnedHistory(repository),
				citation.commit,
				citation.path,
				TREE_BYTES,
				signal,
			);
			if (blob.kind === "unreadable") {
				return UNREADABLE;
			}
			if (blob.kind === "tooLarge") {
				return TOO_LARGE;
			}
			return blob.kind === "regular" ? asText(blob.bytes) : null;
		}
		if (citation.sourceKind === DIFF_SOURCE) {
			return readFileSync(`${CWD}/${CHANGE_ROOT}/diff.patch`, "utf8");
		}
		return readFileSync(`${CWD}/${citation.sourcePath}`, "utf8");
	}

	function resolveCited(
		citation: Citation,
		content: string | typeof BINARY | typeof UNREADABLE | typeof TOO_LARGE | null,
	): ReturnType<typeof resolveOnEitherSide> {
		if (content === UNREADABLE) {
			return {
				mismatch:
					`the checkout's history could not be read at commit ${citation.commit ?? "HEAD"}. ` +
					"That says nothing about the file. Cite the checked-out text or a captured record instead",
			};
		}
		if (content === TOO_LARGE) {
			return {
				mismatch:
					`the tools side reports that file as larger than a review reads at commit ${citation.commit ?? "HEAD"}. ` +
					"That says nothing about the file. Cite the checked-out text or a captured record instead",
			};
		}
		if (content === null) {
			return {
				mismatch:
					citation.commit === undefined
						? "no such file in the checkout"
						: `no such file at commit ${citation.commit} in the checkout's history`,
			};
		}
		if (content === BINARY) {
			return {
				mismatch:
					`that file is binary and has no lines to quote; cite the commit that adds it in ` +
					`${taskEnvelope.paths.contextRoot}/commits.json, or the text that embeds it`,
			};
		}
		return resolveOnEitherSide(citation, content);
	}

	// Binary files cannot supply verifiable quotation text.
	function asText(bytes: Buffer): string | typeof BINARY {
		return bytes.subarray(0, 8000).includes(0) ? BINARY : bytes.toString("utf8");
	}

	function citationRepository(citation: Citation): string {
		// A pinned tree without a checkout is witnessed by its tree record, and staged at the task's repository root.
		if (
			citation.sourcePath === `${taskEnvelope.paths.contextRoot}/item.json` &&
			sourceFileSources.get(citation.sourcePath) === TREE_SOURCE
		) {
			return nodePath.resolve(CWD, taskEnvelope.paths.repositoryRoot);
		}
		const match = /^repos\/(?<repository>[A-Za-z0-9_-]+)\/\.git\/HEAD$/u.exec(citation.sourcePath);
		if (!match?.groups || typeof match.groups.repository !== "string") {
			throw new RefusalError("Repository citation requires a captured repository HEAD");
		}
		return nodePath.resolve(CWD, "repos", match.groups.repository);
	}

	function readCheckoutFile(path: string, repository: string): string | typeof BINARY | null {
		const file = nodePath.resolve(repository, path);
		if (!file.startsWith(`${repository}/`)) {
			return null;
		}
		try {
			return asText(readFileSync(file));
		} catch {
			return null;
		}
	}

	let measurementClosed = false;

	const MAX_RECORDING_ATTEMPTS_PER_TURN = 24;

	const REPEATED_CALL_NUDGE = 3;
	const REPEATED_CALL_ABORT = 6;
	// Recording answers depend on their arguments and on what the session read and drafted. With nothing new since,
	// repeating an identical call cannot resolve a refusal.
	const REPEATED_RECORDING_NUDGE = 2;
	const REPEATED_RECORDING_ABORT = 3;

	// SDK error events can repeat a refusal already logged by the tool.

	async function refusal<T>(toolCallId: string, text: string): Promise<AgentToolResult<T>> {
		sessionState().answeredRefusals.add(toolCallId);
		throw new Error(text);
	}

	const TOOL_ERROR_CHARS = 240;

	// SDK error headings can be followed by the refused content; retain only a bounded reason.
	function practiceLogLabel(): string {
		const slug = sessionState().currentTurn?.practiceSlug;
		if (slug === undefined) {
			return "review";
		}
		const label = `review ${slug}`;
		PLACES.set(label, { phase: "review", practice: practiceAt(slug) });
		return label;
	}

	function firstLine(text: string): string {
		const line = text.replaceAll(/\s+/gu, " ").trim() || "(no reason given)";
		return line.length > TOOL_ERROR_CHARS ? `${line.slice(0, TOOL_ERROR_CHARS)}…` : line;
	}

	/** A compaction's summary request runs between compaction_start and compaction_end. */
	function noteCompacting(scope: ReviewSessionState, event: AgentSessionEvent): void {
		if (event.type === "compaction_start") {
			scope.compacting = true;
		} else if (event.type === "compaction_end") {
			scope.compacting = false;
		}
	}

	// End budget-exhausted turns between model calls so recording tools from the last call can finish.
	function chargeWork(event: AgentSessionEvent): void {
		const state = sessionState();
		state.lastEventAt = Date.now();
		const turn = state.currentTurn;
		if (event.type === "message_end" && event.message.role === "assistant") {
			const output = outputTokensOf(event.message);
			const prompt = inputTokensOf(event.message);
			state.recordingMessageTokens = listOrEmpty(event.message.content).some(
				(c) => c.type === "toolCall" && c.name === "submit_result",
			)
				? output
				: 0;
			if (!turn || !state.turnDemand) {
				return;
			}
			if (turn.step === "model_dispatch") {
				turn.step = "prompt";
			}
			turn.calls += 1;
			turn.outputTokens += output;
			turn.inputTokens += callChargedInputTokens(event.message.usage);
			turn.lastPromptTokens = prompt;
			noteCutOff(
				turn,
				event.message.stopReason === "length" || output >= (state.callOutputLimit ?? outputLimit),
			);
			const used = workOf(turn);
			if (
				!turn.askedToRecord &&
				turn.stoppedBy === null &&
				shouldRecordNow(
					used,
					turn.budget,
					state.turnDemand.owed(),
					state.tokensPerProblem,
					turn.lastPromptTokens,
				)
			) {
				turn.askedToRecord = true;
				if (state.activeReview !== null) {
					state.activeReview.requireSubmission = true;
				}
				diagnose("turn.nudged", {
					...placeOf(turn.label),
					calls: turn.calls,
					call_budget: turn.budget.modelCalls,
					output_tokens: turn.outputTokens,
					output_token_budget: turn.budget.outputTokens,
					input_tokens: turn.inputTokens,
					input_token_budget: turn.budget.inputTokens,
				});
				if (state.activeSession) {
					void steer(state.activeSession, state.turnDemand.nudge);
				}
			}
			return;
		}
		if (event.type === "tool_execution_end" && event.toolName === "submit_result") {
			const written = problemsIn(event.result);
			if (written > 0 && state.recordingMessageTokens > 0) {
				state.tokensPerProblem = Math.round(
					(state.tokensPerProblem + state.recordingMessageTokens / written) / 2,
				);
			}
			state.recordingMessageTokens = 0;
			return;
		}
		if (event.type === "turn_end" && turn?.stoppedBy === null && spent(workOf(turn), turn.budget)) {
			stopTurn("budget");
		}
	}

	// A cutoff can produce invalid tool arguments; identify truncation before retrying.
	function noteCutOff(turn: TurnTrace, cutOff: boolean): void {
		const state = sessionState();
		const limit = state.callOutputLimit ?? outputLimit;
		if (!cutOff) {
			return;
		}
		turn.cutOff += 1;
		state.sessionGuards.cutOff += 1;
		if (state.sessionGuards.cutOff >= CUT_OFF_ABORT) {
			stopTurn("loop");
			return;
		}
		diagnose("turn.output_limit", placeOf(turn.label));
		if (state.activeSession) {
			void steer(
				state.activeSession,
				`Your last call was cut off at the ${limit}-token output limit, so its tool received it ` +
					"incomplete and failed: the error it reports is the cut, not your syntax. Send a short call " +
					"instead — a search with a pattern rather than a list of every value. Keep each recording " +
					"call complete.",
			);
		}
	}

	function stopTurn(reason: StopReason): void {
		const state = sessionState();
		const turn = state.currentTurn;
		const programStall = reason === "stall" && turn?.step === "practice_program";
		diagnose("turn.stopped", {
			...placeOf(turn?.label ?? "review"),
			stopped_by: reason,
			step: reason === "stall" ? turn?.step : undefined,
			program_step: programStall ? turn.programStep : undefined,
		});
		if (turn && turn.stoppedBy === null) {
			turn.stoppedBy = reason;
			if (programStall) {
				turn.abortProgram?.();
			}
		}
		if (state.activeSession) {
			void abortSession(state.activeSession);
		}
	}

	const refusals = new Map<string, number>();
	// Practices already asked about a claim that the checkout lacks something, once for each reason. Admission withholds
	// a repeat in an item review, and decides nothing on it in a scan.
	const askedAboutCheckout = new Set<string>();
	// Per practice, across its review sessions: the execution report carries these.
	const reviewSessions = new Map<
		string,
		{ usage: ReturnType<typeof newUsageLedger>; evidenceRefusals: number; formatRefusals: number }
	>();
	function sessionFacts(slug: string) {
		let facts = reviewSessions.get(slug);
		if (facts === undefined) {
			facts = { usage: newUsageLedger(), evidenceRefusals: 0, formatRefusals: 0 };
			reviewSessions.set(slug, facts);
		}
		return facts;
	}
	/** The SDK refused a recording call against the tool's schema before the runner saw it. */
	function noteSchemaRefusal(scope: ReviewSessionState, toolName: string): void {
		if (toolName === "submit_result" && scope.activeReview !== null) {
			sessionFacts(scope.activeReview.slug).formatRefusals += 1;
		}
	}
	function reviewSessionsOf(slug: string): ReviewSessionFacts {
		const facts = reviewSessions.get(slug);
		return {
			modelCalls: facts?.usage.totalCalls ?? 0,
			evidenceRefusals: facts?.evidenceRefusals ?? 0,
			formatRefusals: facts?.formatRefusals ?? 0,
		};
	}
	// A blocked practice without a draft stays not reached.
	const blockedPractices = new Map<string, UnratedReason>();
	// A practice whose last submission the host could not check ends unavailable without a draft.
	const hostCheckFailures = new Map<string, UnfinishedCheck["reason"]>();

	function refusalLimited(slug: string): boolean {
		return (refusals.get(slug) ?? 0) >= MAX_REFUSALS_PER_PRACTICE;
	}

	function countRefusal(slug: string): void {
		// A refusal of the model's own result, also one refused before execute, follows the host's failed check.
		hostCheckFailures.delete(slug);
		const count = (refusals.get(slug) ?? 0) + 1;
		refusals.set(slug, count);
		if (count >= MAX_REFUSALS_PER_PRACTICE) {
			blockedPractices.set(slug, "off-format");
		}
	}

	function forgetRefusals(slug: string): void {
		refusals.delete(slug);
		blockedPractices.delete(slug);
		hostCheckFailures.delete(slug);
		checkedPractices.delete(slug);
		for (const asked of [slug, `${slug}:untied`, `${slug}:hits`]) {
			askedAboutCheckout.delete(asked);
		}
	}

	// Identical refused submissions retain their answer within a turn.

	const IDENTICAL_REFUSAL_ABORT = 2;

	/** Validates a result for the open review as submit_result does, with no refusal counted. */
	async function validateFor(
		review: ActiveReview,
		raw: unknown,
		signal: AbortSignal,
	): Promise<Validated> {
		const { slug } = review;
		return validateSubmission(
			raw,
			slug,
			(citations) => {
				const citedPaths = citations.flatMap((citation) => {
					// Governed scan reads already carry a pinned, complete file receipt.
					if (
						review.reader?.readReceipts.some(
							(receipt) =>
								receipt.status === "COMPLETE" &&
								receipt.sourceKind === citation.sourceKind &&
								receipt.sourcePath === citation.sourcePath &&
								receipt.path === citation.path &&
								(citation.commit === undefined || receipt.version === citation.commit),
						) === true
					) {
						return [];
					}
					if (assignedInputs.get(slug)?.scope.kind === "SCAN") {
						return [citation.path];
					}
					if (citation.sourceKind === DIFF_SOURCE) {
						return [`${CHANGE_ROOT}/diff.patch`];
					}
					const matches = capturedTexts.filter(
						(entry) =>
							entry.source === citation.sourceKind &&
							entry.path === citation.path &&
							entry.side === (citation.side ?? "NEW") &&
							(citation.commit === undefined || entry.commit === citation.commit),
					);
					const proof = matches.length > 1 ? reviewedVersion(citation, matches) : matches[0];
					const sourcePath =
						citation.sourceKind === TREE_SOURCE
							? nodePath.relative(
									CWD,
									nodePath.resolve(citationRepository(citation), citation.path),
								)
							: citation.sourcePath;
					// The checkout can cover a captured copy only when the complete bytes match.
					if (
						citation.sourceKind === TREE_SOURCE &&
						proof !== undefined &&
						review.reads.hasCompleteRead(sourcePath) &&
						checkoutFileDigest(sourcePath) === proof.sha256
					) {
						return [sourcePath];
					}
					return [proof?.stagedPath ?? sourcePath];
				});
				review.reads.requireCitedChanges(citations);
				return review.reads.coverage(review.reader, review.domainReads, citedPaths);
			},
			review.reads,
			signal,
		);
	}

	/** The digest of a checkout file that the session read whole. A read that fails is the host's, not the result's. */
	function checkoutFileDigest(sourcePath: string): string {
		let bytes: Buffer;
		try {
			bytes = readFileSync(nodePath.resolve(CWD, sourcePath));
		} catch (error) {
			throw new HostCheckError("measure_coverage", error);
		}
		return createHash("sha256").update(bytes).digest("hex");
	}

	/** Why a result cites or consulted a source kind that its practice does not declare. Null: it does not. */
	function undeclaredReason(slug: string, candidate: Candidate): string | null {
		const { readable } = declaredSourcesOf(slug);
		const undeclared = undeclaredCitedKinds(candidate, readable);
		return undeclared.length === 0
			? null
			: `the result cites or consulted ${undeclared.map((kind) => `\`${kind}\``).join(", ")}, which ${slug} does not declare. ${questionsOf(slug) === undefined ? `Cite only: ${[...readable].toSorted().join(", ")}.` : CITE_THE_BRIEF}`;
	}

	async function record(raw: unknown): Promise<Recorded> {
		const review = sessionState().activeReview;
		if (review === null) {
			return {
				kind: "refused",
				slug: "unknown",
				reason: "no review of a practice is open in this session; nothing is accepted",
			};
		}
		const { slug } = review;
		if (blockedPractices.has(slug)) {
			return {
				kind: "refused",
				slug,
				reason: refusalLimited(slug)
					? `${MAX_REFUSALS_PER_PRACTICE} submissions for '${slug}' were refused; no more are accepted for it.`
					: `this review asks no more about '${slug}'; no more submissions are accepted for it.`,
			};
		}
		hostCheckFailures.delete(slug);
		const sent = JSON.stringify(raw);
		const earlier = sessionState().refusedItems.get(sent);
		if (earlier !== undefined) {
			earlier.resent += 1;
			countRefusal(slug);
			if (earlier.resent >= IDENTICAL_REFUSAL_ABORT) {
				stopTurn("loop");
			}
			return {
				kind: "refused",
				slug,
				reason:
					`identical to a result this turn already refused, so the answer is the same: ${earlier.reason}. ` +
					"Change what that names",
			};
		}
		let validated: Validated;
		const deadline = new AbortController();
		const timer = setTimeout(() => deadline.abort(), SUBMIT_VERIFICATION_MS);
		try {
			validated = await validateFor(review, raw, deadline.signal);
		} catch (error) {
			if (error instanceof VerificationTimeoutError) {
				const unfinished = { reason: "verification_timeout", step: error.step } as const;
				hostCheckFailures.set(slug, unfinished.reason);
				return { kind: "refused", slug, reason: error.message, unfinished };
			}
			if (error instanceof HostCheckError) {
				const unfinished = { reason: "host_check_failed", step: error.step } as const;
				hostCheckFailures.set(slug, unfinished.reason);
				return { kind: "refused", slug, reason: error.message, unfinished };
			}
			if (error instanceof UnreadEvidenceError && error.unreadScopeLines > 0) {
				const turn = sessionState().currentTurn;
				const left = turn === null ? 0 : turn.budget.modelCalls - turn.calls;
				if (review.scopeRefused === true || readCalls(error.unreadScopeLines) + 1 > left) {
					return { kind: "too-large", slug };
				}
				review.scopeRefused = true;
			}
			countRefusal(slug);
			const reason = errorText(error);
			// A later source read can settle coverage without changing the submitted result.
			if (error instanceof UnreadEvidenceError) {
				sessionFacts(slug).evidenceRefusals += 1;
			} else {
				sessionState().refusedItems.set(sent, { reason, resent: 0 });
			}
			return { kind: "refused", slug, reason };
		} finally {
			clearTimeout(timer);
		}
		const { candidate, notes } = validated;
		const undeclared = undeclaredReason(slug, candidate);
		if (undeclared !== null) {
			countRefusal(slug);
			const reason = undeclared;
			sessionState().refusedItems.set(sent, { reason, resent: 0 });
			return { kind: "refused", slug, reason };
		}
		const previous = review.draft;
		if (previous !== null && isDeepStrictEqual(previous, candidate)) {
			return { kind: "duplicate", slug };
		}
		const correction = (await correctionFor(slug, candidate)) ?? scanCorrection(slug, candidate);
		review.draft = candidate;
		if (correction !== null) {
			// The checked result stays the draft, so a session that sends nothing more is staged with it and admission
			// decides on it. The correction is no refusal of the runner: it spends no refusal allowance and
			// caches no answer, so the same result sent again reaches staging.
			return { kind: "refused", slug, reason: correction, admission: true };
		}
		return {
			kind: previous === null ? "stored" : "revised",
			slug,
			negative: candidate.outcome === "NOT_MET",
			filled: notes,
		};
	}

	/** Asks a scan once about a claim that its reads cannot show. The result is kept, whatever the session answers. */
	function scanCorrection(slug: string, candidate: Candidate): string | null {
		if (assignedInputs.get(slug)?.scope.kind !== "SCAN" || askedAboutCheckout.has(slug)) {
			return null;
		}
		const question = scanAbsenceQuestion(candidate);
		if (question === undefined) {
			return null;
		}
		askedAboutCheckout.add(slug);
		return question;
	}

	/** The practices whose kept result admission answered a check for: each pass gets at most one correction. */
	const checkedPractices = new Set<string>();
	/** The practices whose check is in flight, so a second submission does not check again meanwhile. */
	const checkingPractices = new Set<string>();

	/**
	 * Before a practice keeps its first result, admission checks it read-only. When it would refuse the result for a
	 * reason that a correction can answer, the session gets that one correction, with the codes and the facts the
	 * refusal names. A practice counts as checked only once admission answered. The corrected result is not checked
	 * again: staging admits or withholds it. A check that fails leaves the result to staging, as before.
	 */
	async function correctionFor(slug: string, candidate: Candidate): Promise<string | null> {
		const assigned = assignedInputs.get(slug);
		if (checkedPractices.has(slug) || checkingPractices.has(slug) || assigned === undefined) {
			return null;
		}
		checkingPractices.add(slug);
		let check: ResultCheck;
		try {
			check = await checkPractice(
				slug,
				{
					contractVersion: 3,
					reviewId: taskEnvelope.reviewId,
					jobId: taskEnvelope.jobId,
					attempt: taskEnvelope.attempt,
					results: [
						{
							practiceSlug: slug,
							itemId: assigned.scope.item.id,
							itemVersion: assigned.scope.version,
							candidate,
							readReceipts: candidate.coverage.receipts,
						},
					],
					nonResults: [],
				},
				async (body, signal) =>
					fetch(`${LLM_PROXY_URL}/check-result`, {
						method: "POST",
						signal,
						headers: {
							authorization: `Bearer ${LLM_PROXY_TOKEN}`,
							...LLM_PROXY_CLAIM,
							"content-type": "application/json",
							...(hasText(process.env.TRACEPARENT) ? { traceparent: process.env.TRACEPARENT } : {}),
						},
						body: redactCredentials(body),
					}),
				SUBMIT_VERIFICATION_MS,
			);
		} catch (error) {
			diagnose("practice.check_failed", { practice: practiceAt(slug), error: errorKind(error) });
			return null;
		} finally {
			checkingPractices.delete(slug);
		}
		checkedPractices.add(slug);
		if (!check.correctable || check.refusals.length === 0) {
			return null;
		}
		const codes = [...new Set(check.refusals.map((refused) => refused.reason))];
		runnerDebug.corrections = {
			...runnerDebug.corrections,
			[slug]: [...(runnerDebug.corrections?.[slug] ?? []), codes],
		};
		diagnose("practice.corrected_once", { practice: practiceAt(slug), refused: codes.length });
		return correctionText(check.refusals, questionsOf(slug) !== undefined);
	}

	function persistRecordedNotes(): void {
		try {
			mkdirSync(nodePath.dirname(NOTES_PATH), { recursive: true });
			writeFileSync(NOTES_PATH, `# Current results\n\n${recordedSoFar()}\n`);
		} catch (error) {
			diagnose("notes.failed", { error: errorKind(error) });
		}
	}

	function recordedSoFar(only?: readonly string[]): string {
		const results = new Map(reviewState);
		for (const scope of [rootSessionState, ...activeScopes]) {
			const review = scope.activeReview;
			if (review?.draft != null) {
				results.set(review.slug, review.draft);
			}
		}
		const shown = [...results]
			.toSorted(([a], [b]) => compareSlugs(a, b))
			.filter(([slug]) => only === undefined || only.includes(slug));
		if (shown.length === 0) {
			return "Nothing recorded yet.";
		}
		return shown
			.map(([slug, candidate]) => {
				const cited = [
					...new Set(
						[
							...candidate.citations,
							...(candidate.outcome === "NOT_MET"
								? candidate.problems.flatMap((problem) => problem.citations)
								: []),
						].map((citation) => citation.path),
					),
				];
				return `- ${slug}: ${candidate.outcome} — ${candidate.summary} (cites ${cited.join(", ")})`;
			})
			.join("\n");
	}

	function logRefusal(slug: string, reason: string, unfinished?: UnfinishedCheck): void {
		const state = sessionState();
		// The reason quotes the model's result and the reviewed file, so the line names only its length.
		diagnose("practice.result_refused", {
			practice: practiceAt(slug),
			reason_chars: reason.length,
			reason: unfinished?.reason,
			verification_step: unfinished?.step,
		});
		if (state.currentTurn) {
			state.currentTurn.refused += 1;
			state.currentTurn.refusalReasons.push(
				reason.length > TRACE_REASON_CHARS ? `${reason.slice(0, TRACE_REASON_CHARS)}…` : reason,
			);
		}
	}

	function owedPractices(slugs: readonly string[] = sessionState().currentTurnSlugs): string[] {
		const review = sessionState().activeReview;
		return review === null || review.draft !== null || blockedPractices.has(review.slug)
			? []
			: slugs.filter((slug) => slug === review.slug);
	}

	function requireOpenReview(expected: ActiveReview): ActiveReview {
		const review = sessionState().activeReview;
		if (measurementClosed || review === null || review !== expected) {
			throw new Error("Measurement is closed; no local result or problem draft can change.");
		}
		return review;
	}

	/** Ends a review that has no work left to read what its outcome depends on: a limit of the review, never a result. */
	async function endWithoutResult(
		review: ActiveReview,
		toolCallId: string,
		ending: "budget" | "too-large" = "budget",
	): Promise<AgentToolResult<SubmitResultDetails>> {
		const { slug } = review;
		if (ending === "budget" && sessionState().currentTurn?.askedToRecord !== true) {
			const reason = `${NO_RESULT} is only for a review that has no work left for reading. Read what the criterion depends on, then submit the outcome that it supports`;
			countRefusal(slug);
			logRefusal(slug, reason);
			return refusal(toolCallId, `${slug}: refused — ${reason}.`);
		}
		if (review.problems.size > 0) {
			// A drafted problem passed the host's checks; ending without a result would drop it unrecorded.
			const reason = `${NO_RESULT} would drop the ${review.problems.size} problem draft(s) of this review. Submit NOT_MET with their problemKeys, or retract them with remove_problem first`;
			countRefusal(slug);
			logRefusal(slug, reason);
			return refusal(toolCallId, `${slug}: refused — ${reason}.`);
		}
		blockedPractices.set(slug, ending);
		diagnose("practice.not_reached", { practice: practiceAt(slug), reason: ending });
		return {
			content: [{ type: "text", text: `${slug}: the review ends without a result.` }],
			details: { inserted: 0, revised: 0, duplicates: 0, refused: 0 },
			terminate: true,
		};
	}

	/** Records a submitted result for the open review and answers as submit_result answers the model. */
	function submitFor(review: ActiveReview) {
		return async (
			toolCallId: string,
			params: unknown,
		): Promise<AgentToolResult<SubmitResultDetails>> => {
			const state = sessionState();
			requireOpenReview(review);
			if (!isRecord(params) || Array.isArray(params)) {
				const reason = "the arguments must be one result object";
				logRefusal("(not an object)", reason);
				return refusal(toolCallId, `result refused — ${reason}. Nothing changed.`);
			}
			if (params.outcome === NO_RESULT) {
				return endWithoutResult(review, toolCallId);
			}
			const outcome = await record(params);
			if (outcome.kind === "too-large") {
				return endWithoutResult(review, toolCallId, "too-large");
			}
			const stored = outcome.kind === "stored" || outcome.kind === "revised" ? 1 : 0;
			if (outcome.kind === "refused") {
				logRefusal(outcome.slug, outcome.reason, outcome.unfinished);
			}
			if (state.currentTurn) {
				state.currentTurn.stored += stored;
				state.sessionGuards.stored += stored;
			}
			if (stored > 0) {
				persistRecordedNotes();
			}
			const head = `${outcome.slug}:`;
			let text: string;
			if (outcome.kind === "stored" || outcome.kind === "revised") {
				text = `${head} ${outcome.kind}${outcome.negative ? " (negative)" : ""}. This is a local result awaiting server admission.${outcome.filled.map((line) => `\n   ${line}`).join("")}`;
			} else if (outcome.kind === "duplicate") {
				text = `${head} already submitted; this result changed nothing, so do not send it again.`;
			} else {
				text = `${head} refused — ${outcome.reason}`;
			}
			if (blockedPractices.has(outcome.slug) && refusalLimited(outcome.slug)) {
				text += `\nNo longer accepted (refusal limit): ${outcome.slug}.`;
			}
			const details: SubmitResultDetails = {
				inserted: outcome.kind === "stored" ? 1 : 0,
				revised: outcome.kind === "revised" ? 1 : 0,
				duplicates: outcome.kind === "duplicate" ? 1 : 0,
				refused: outcome.kind === "refused" ? 1 : 0,
			};
			if (stored === 0) {
				return refusal(toolCallId, text);
			}
			return { content: [{ type: "text", text }], details, terminate: true };
		};
	}

	function buildReviewResultTools(review: ActiveReview) {
		return buildResultTools({
			sourceKinds: availableSourceKindValues,
			contextRoot: taskEnvelope.paths.contextRoot,
			drafts: () => requireOpenReview(review).problems,
			validateProblem: async (raw) => validateProblemDraft(raw, requireOpenReview(review).slug),
			submit: submitFor(review),
		});
	}

	/** The only tool of a question session. It keeps the answer; the host checks it after the call. */
	function buildAnswerTools(onAnswer: (answer: QuestionAnswer | null) => void) {
		const parameters: ToolDefinition["parameters"] = answerToolSchema(
			resultToolSchemas(availableSourceKindValues).citation,
		);
		const validate = toolArgumentValidator(parameters);
		return [
			defineTool({
				name: ANSWER_TOOL,
				exposure: "model-only",
				executionMode: "sequential",
				label: "Answer Question",
				description:
					"Answer the one question of this session: yes, no, open or inapplicable, the summary that decides it, and the lines of the brief that show it. " +
					'Citation example: {"path":"src/Auth.java","startLine":10,"quote":"insecure();"}. The example shows the shape, not evidence for this review.',
				parameters,
				prepareArguments: (raw) => validate(unwrapToolArguments(raw)),
				execute: async (_id, params) => {
					onAnswer(answerOf(params));
					return {
						content: [{ type: "text" as const, text: "Answer received. The host checks it." }],
						details: {},
						terminate: true,
					};
				},
			}),
		];
	}

	/** Checks a result that the host derived from a practice's answers, as submit_result would; nothing is kept. */
	async function checkDerived(
		review: ActiveReview,
		raw: Record<string, unknown>,
	): Promise<string | null> {
		const submit = submitTool(review);
		const deadline = new AbortController();
		const timer = setTimeout(() => deadline.abort(), SUBMIT_VERIFICATION_MS);
		try {
			let prepared: unknown;
			try {
				prepared = submit.prepareArguments?.(raw) ?? raw;
			} catch (error) {
				// The arguments are the derived result alone, so whatever their check throws is about the result.
				throw asRefusal(error);
			}
			const { candidate } = await validateFor(review, prepared, deadline.signal);
			return undeclaredReason(review.slug, candidate);
		} catch (error) {
			return checkRefusal(error);
		} finally {
			clearTimeout(timer);
		}
	}

	/**
	 * Keeps the result that a practice's last answer decided, through the path that keeps a submit_result. Null: the
	 * review's draft holds it. Otherwise the refusal that the review's one correction answers, which admission's
	 * correction is too. A check that did not finish ends the review as unavailable. Only the model reads a reason.
	 */
	async function submitDerived(
		review: ActiveReview,
		raw: Record<string, unknown>,
	): Promise<KeepRefusal | null> {
		requireOpenReview(review);
		let prepared: unknown;
		try {
			prepared = submitTool(review).prepareArguments?.(raw) ?? raw;
		} catch (error) {
			// The arguments are the derived result alone, so whatever their check throws is about the result.
			const reason = checkRefusal(asRefusal(error));
			logRefusal(review.slug, reason);
			return { reason, admission: false };
		}
		let outcome: Recorded;
		try {
			outcome = await record(prepared);
		} catch (error) {
			const kind = error instanceof Error ? error.name : typeof error;
			throw new UnratedError("unavailable", `the result of ${review.slug} was not kept (${kind})`);
		}
		if (outcome.kind === "refused") {
			logRefusal(outcome.slug, outcome.reason, outcome.unfinished);
			if (outcome.unfinished !== undefined) {
				throw new UnratedError(
					"unavailable",
					`the check of the result of ${review.slug} did not finish (${outcome.unfinished.reason})`,
				);
			}
			return { reason: outcome.reason, admission: outcome.admission === true };
		}
		const state = sessionState();
		const stored = outcome.kind === "duplicate" ? 0 : 1;
		if (state.currentTurn) {
			state.currentTurn.stored += stored;
			state.sessionGuards.stored += stored;
		}
		if (stored > 0) {
			persistRecordedNotes();
		}
		return null;
	}

	function submitTool(review: ActiveReview) {
		const tool = buildReviewResultTools(review).find((entry) => entry.name === "submit_result");
		if (tool === undefined) {
			throw new Error("submit_result is not built");
		}
		return tool;
	}

	/** The source kinds that the runner resolves for an answer's citations; an unresolved one names none. */
	function citedSourceKinds(slug: string, citations: readonly Record<string, unknown>[]): string[] {
		return citations.flatMap((citation) => {
			try {
				return [normalizeCitation(citation, "", { sources: citationSources(slug) }).sourceKind];
			} catch {
				return [];
			}
		});
	}

	/** One question of a practice, in a fresh session that may only answer it. */
	function questionTurnText(
		heading: string,
		slug: string,
		brief: string,
		questions: readonly PracticeQuestion[],
		index: number,
		earlier: readonly QuestionAnswer[],
		correction: string | null,
		prepared: string,
	): string {
		const question = questions[index];
		if (question === undefined) {
			throw new Error(`question ${index + 1} of ${slug} does not exist`);
		}
		const answered = earlier.map((answer, at) => {
			const cited = answer.citations
				.map((citation) => `${String(citation.path)}:${String(citation.startLine)}`)
				.join(", ");
			return `- ${questions[at]?.text ?? ""}\n  yes: ${answer.summary} (cites ${cited})`;
		});
		// Each question has a fresh session, so every turn carries the opening.
		return `${questionOpening(brief)}${heading}

${assignmentText(assignedInputs.get(slug))}${criteriaOf([slug])}${preparedSectionOf(slug, prepared)}

## Question ${index + 1} of ${questions.length}
${question.text}
${answered.length === 0 ? "" : `\n### Answered before, and checked\n${answered.join("\n")}\n`}${correction === null ? "" : `\n### Correction\nThe host refused your last answer to this question: ${correction}\nAnswer it again from the brief alone. This is the only correction of this practice.\n`}
Answer only this question, with ${ANSWER_TOOL}, from the lines of the brief. Quote each line you cite exactly as the brief shows it, without its [L<n>] prefix. Answer yes only when the cited lines show it. Answer no when they show the opposite, and name the one change that would make it yes. Answer open when they do not settle it, and name the evidence that would. Answer inapplicable only for the first question, when the work lacks the subject that the criteria require, and quote those words of the criteria as the prerequisite. The host derives the result from your answers.`;
	}

	function accumulateUsage(report: UsageReport): void {
		usageTotals.model = report.model ?? usageTotals.model;
		usageTotals.inputTokens += report.inputTokens;
		usageTotals.outputTokens += report.outputTokens;
		usageTotals.reasoningTokens += report.reasoningTokens;
		usageTotals.cacheReadTokens += report.cacheReadTokens;
		usageTotals.cacheWriteTokens += report.cacheWriteTokens;
		usageTotals.costUsd += report.costUsd;
		usageTotals.totalCalls += report.totalCalls;
	}

	function capturedChange(): { base: string; head: string; files: Map<string, DiffFile> } | null {
		const change = readChange(INPUT_PATHS.contextRoot);
		const view = `${CWD}/${CHANGE_ROOT}/diff.patch`;
		if (change === null || !existsSync(view)) {
			return null;
		}
		return { ...change, files: parseDiff(readFileSync(view, "utf8")) };
	}

	function captureSources(): EvidenceSources {
		const repository = INPUT_PATHS.repositoryRoot;
		const checkout = existsSync(`${repository}/.git`) ? repository : null;
		const change = capturedChange();
		return {
			repo: checkout,
			headRevision: change?.head ?? (checkout === null ? null : checkoutCommit),
			search: spawnedLines,
			proveSearch: async (claim) => {
				const { proved, checkoutDigest } = await proveSearches(repository, [claim]);
				return proved[0] === true ? checkoutDigest : null;
			},
			pinnedFile: pinnedText(repositoryObjects(repository), pinnedHistory(repository), TREE_BYTES),
			treeSourceFile: `${taskEnvelope.paths.repositoryRoot}/.git/HEAD`,
			contextDir: existsSync(INPUT_PATHS.contextRoot) ? INPUT_PATHS.contextRoot : null,
			contextReference: taskEnvelope.paths.contextRoot,
			change,
			sourceKindOf: (sourcePath) => sourceFileSources.get(sourcePath),
			derivedKindOf: (sourcePath) => derivedFileSources.get(sourcePath),
		};
	}

	function sourcesForPractice(slug: string, sources: EvidenceSources): EvidenceSources {
		const inputs = assignedInputs.get(slug);
		const tree = pinnedTree(inputs);
		if (inputs === undefined || tree === null) {
			return sources;
		}
		if (tree === "repository") {
			return repositorySources(inputs, sources);
		}
		if (inputs.scope.kind !== "SCAN") {
			return sources;
		}
		const contextPaths = practiceIndex.find((practice) => practice.slug === slug)?.contextPaths;
		const assigned = inputs.scope.item.path;
		if (contextPaths === undefined || assigned === undefined) {
			throw new UnratedError("unavailable", "scan context grants were not captured");
		}
		const treeSourceFile = `${taskEnvelope.paths.contextRoot}/item.json`;
		if (sourceFileSources.get(treeSourceFile) !== TREE_SOURCE) {
			throw new UnratedError("unavailable", "the scan has no captured item source witness");
		}
		const capturedItem = fileRecordSchema.parse(
			JSON.parse(readFileSync(`${INPUT_PATHS.contextRoot}/item.json`, "utf8")),
		);
		const assignedItem = fileRecordSchema.parse(inputs.item);
		if (
			!safeRepositoryPath(assigned) ||
			capturedItem.path !== assigned ||
			!isDeepStrictEqual(capturedItem, assignedItem)
		) {
			throw new UnratedError("unavailable", "the captured scan item contradicts its assignment");
		}
		return {
			...sources,
			repo: INPUT_PATHS.repositoryRoot,
			headRevision: capturedItem.commitId,
			treeSourceFile,
			change: null,
			permittedPaths: new Set([assigned, ...contextPaths]),
		};
	}

	/**
	 * A repository's own pair reads the whole tree captured at the scanned commit, from its record and nothing else: no
	 * checkout, no change, and no repository but the reviewed one.
	 */
	function repositorySources(inputs: PracticeInputs, sources: EvidenceSources): EvidenceSources {
		const treeSourceFile = `${taskEnvelope.paths.contextRoot}/item.json`;
		if (sourceFileSources.get(treeSourceFile) !== TREE_SOURCE) {
			throw new UnratedError("unavailable", "the repository has no captured item source witness");
		}
		const capturedItem = repositoryRecordSchema.parse(
			JSON.parse(readFileSync(`${INPUT_PATHS.contextRoot}/item.json`, "utf8")),
		);
		if (
			!isDeepStrictEqual(capturedItem, repositoryRecordSchema.parse(inputs.item)) ||
			capturedItem.commitId !== inputs.scope.version
		) {
			throw new UnratedError("unavailable", "the captured repository contradicts its assignment");
		}
		return {
			...sources,
			repo: INPUT_PATHS.repositoryRoot,
			headRevision: capturedItem.commitId,
			treeSourceFile,
			change: null,
		};
	}

	/** The captured sources, other than the tree, that the practice declares in its reads; as a review session requires them. */
	function requiredSourcesOf(slug: string): RequiredSource[] {
		if (assignedInputs.get(slug)?.scope.kind === "SCAN") {
			return [];
		}
		return requiredSources(
			practiceIndex.find((practice) => practice.slug === slug)?.readsSources ?? [],
			sourceFileSources,
		);
	}

	function jobFiles(inputs: PracticeInputs, evidence: EvidenceSources): JobFiles | null {
		if (pinnedTree(inputs) !== null) {
			return evidence.headRevision === null
				? null
				: { head: { commit: evidence.headRevision }, change: null };
		}
		const { kind } = inputs;
		const sources = capturedChange();
		const head = sources?.head ?? checkoutCommit;
		if (
			!["scm.pull_request", "scm.pull_request_review", "scm.file"].includes(kind) ||
			head === null
		) {
			return null;
		}
		return { head: { commit: head }, change: sources };
	}

	function loadPracticeSlugs(): string[] {
		return practiceIndex.map((practice) => practice.slug).filter(Boolean);
	}

	let practiceCoverageLedger: PracticeCoverageLedger | null = null;

	function persistPracticeCoverage() {
		if (practiceCoverageLedger === null) {
			throw new Error("practice coverage ledger is not initialized");
		}
		return practiceCoverageLedger.markEvaluated([...reviewState.keys()]);
	}

	function logPracticeCoverage() {
		const coverage = persistPracticeCoverage();
		const ratio = coverage.eligible === 0 ? undefined : coverage.evaluated / coverage.eligible;
		diagnose("coverage.measured", {
			evaluated: coverage.evaluated,
			eligible: coverage.eligible,
			ratio,
		});
	}

	const PERSIST_DISCIPLINE =
		`Submit the outcome the evidence supports, MET, NOT_MET, DOES_NOT_APPLY, or COULD_NOT_DETERMINE; there is no quota. ` +
		`Use tools only from this point onward; no planning prose.`;

	const RECORD_NUDGE = `This turn has the work left to write its result and no more. Stop exploring. ${RECORD_WHAT_WAS_READ} Use tools only from this point onward; no planning prose.`;

	// SandboxLayout owns each exit and what the server does with it; docs/contributor/agent-runs.mdx has the table.
	// The gateway stayed unreachable until the work ended: the server retries the review.
	const SERVER_UNREACHABLE_EXIT = 75;
	// No model call was answered and no result recorded: the server retries the review.
	const PROVIDER_UNREACHABLE_EXIT = 76;
	// The server answered staging or admission with its own error.
	const SERVER_ERROR_EXIT = 77;
	// The review staged what it could and left at least one practice without a result.
	const PARTIAL_REVIEW_EXIT = 78;

	function readTaskEnvelope(): TaskEnvelope {
		let raw: string;
		try {
			raw = readFileSync(TASK_PATH, "utf8");
		} catch (error) {
			diagnose("task.invalid", { reason: "unreadable", error: errorKind(error) });
			process.exit(ENVELOPE_MISMATCH_EXIT);
		}
		let parsed: unknown;
		try {
			parsed = JSON.parse(raw);
		} catch (error) {
			diagnose("task.invalid", { reason: "unparsable", error: errorKind(error) });
			process.exit(ENVELOPE_MISMATCH_EXIT);
		}
		const envelope: Record<string, unknown> = isRecord(parsed) ? parsed : {};
		if (envelope.schemaVersion !== SUPPORTED_SCHEMA_VERSION) {
			diagnose("task.invalid", {
				reason: "schema_version",
				got: typeof envelope.schemaVersion === "number" ? envelope.schemaVersion : undefined,
				expected: SUPPORTED_SCHEMA_VERSION,
			});
			process.exit(ENVELOPE_MISMATCH_EXIT);
		}
		if (
			typeof envelope.reviewId !== "string" ||
			typeof envelope.jobId !== "string" ||
			!runtimeIdSchema.safeParse(envelope.reviewId).success ||
			!runtimeIdSchema.safeParse(envelope.jobId).success ||
			typeof envelope.attempt !== "number" ||
			!Number.isSafeInteger(envelope.attempt) ||
			envelope.attempt < 0 ||
			!isDecimalId(envelope.workspaceId)
		) {
			diagnose("task.invalid", { reason: "identity" });
			process.exit(ENVELOPE_MISMATCH_EXIT);
		}

		if (typeof envelope.prompt !== "string" || envelope.prompt.trim() === "") {
			diagnose("task.invalid", { reason: "prompt" });
			process.exit(ENVELOPE_MISMATCH_EXIT);
		}
		let paths: ReturnType<typeof taskPaths>;
		try {
			paths = taskPaths(envelope);
		} catch (error) {
			diagnose("task.invalid", { reason: "paths", error: errorKind(error) });
			process.exit(ENVELOPE_MISMATCH_EXIT);
		}
		return {
			paths,
			schemaVersion: SUPPORTED_SCHEMA_VERSION,
			reviewId: envelope.reviewId,
			jobId: envelope.jobId,
			attempt: envelope.attempt,
			workspaceId: envelope.workspaceId,
			prompt: envelope.prompt,
			repositoryFullName: envelope.repositoryFullName,
			pullRequestNumber: envelope.pullRequestNumber,
		};
	}

	const prompt = taskEnvelope.prompt.trim();
	diagnose("task.loaded", { pull_request: taskEnvelope.pullRequestNumber !== undefined });

	function noteToolCall(turn: TurnTrace, toolName: string, args: unknown): void {
		const state = sessionState();
		turn.toolCalls[toolName] = (turn.toolCalls[toolName] ?? 0) + 1;
		if (!state.activeSession) {
			return;
		}
		const signature = `${toolName}:${JSON.stringify(args)}`;
		const repeats = (state.repeatedCalls.get(signature) ?? 0) + 1;
		state.repeatedCalls.set(signature, repeats);
		turn.repeatedCalls = Math.max(turn.repeatedCalls, repeats);
		const recording = toolName === "submit_result";
		if (repeats === (recording ? REPEATED_RECORDING_NUDGE : REPEATED_CALL_NUDGE)) {
			diagnose("turn.repeated_call", { ...placeOf(turn.label), tool: toolName, repeats });
			// Naming what is still owed matters most when the repeated call is the recording itself: "record"
			// alone reads as "send that again".
			const owed = owedPractices();
			const next =
				owed.length > 0
					? `Still owed: ${owed.join(", ")}. Submit what the evidence you have read supports for these`
					: "Submit what the evidence you have read supports";
			void steer(
				state.activeSession,
				`You have run the same ${toolName} call ${repeats} times; its result will not change. ${next}, in one submit_result call. ${PERSIST_DISCIPLINE}`,
			);
		}
		if (repeats >= (recording ? REPEATED_RECORDING_ABORT : REPEATED_CALL_ABORT)) {
			stopTurn("loop");
		}
		// SDK schema refusals bypass tool execution and its per-practice cap; count attempts here too.
		if (recording) {
			turn.recordingCalls += 1;
			state.sessionGuards.recordingCalls += 1;
			if (
				state.sessionGuards.recordingCalls >= MAX_RECORDING_ATTEMPTS_PER_TURN &&
				state.sessionGuards.stored === 0
			) {
				stopTurn("loop");
			}
		}
	}

	/** A call that succeeded can be what a refusal asked for, so the same result after it is a new attempt. */
	function forgetRepeatedRecordings(event: AgentSessionEvent): void {
		if (
			event.type !== "tool_execution_end" ||
			event.isError ||
			event.toolName === "submit_result"
		) {
			return;
		}
		const { repeatedCalls } = sessionState();
		for (const signature of repeatedCalls.keys()) {
			if (signature.startsWith("submit_result:")) {
				repeatedCalls.delete(signature);
			}
		}
	}

	// Guard state belongs to one native session; the turn trace spans sessions.
	function resetSessionGuards(): void {
		sessionState().repeatedCalls.clear();
		sessionState().refusedItems.clear();
		sessionState().recordingMessageTokens = 0;
		sessionState().sessionGuards = { cutOff: 0, recordingCalls: 0, stored: 0 };
	}

	function openTurnTrace(label: string, budget: Work, demand: TurnDemand): TurnTrace {
		const state = sessionState();
		resetSessionGuards();
		state.lastEventAt = Date.now();
		state.currentTurn = {
			phase: "practice",
			modelError: false,
			modelFailures: {},
			lastModelFailureAt: null,
			finalModelFailure: null,
			unattributedModelFailures: 0,
			modelCallTiming: newModelCallTiming(),
			runtimeError: false,
			label,
			durationMs: Date.now(),
			calls: 0,
			toolCalls: {},
			recordingCalls: 0,
			stored: 0,
			refused: 0,
			refusalReasons: [],
			toolErrors: 0,
			toolErrorReasons: [],
			repeatedCalls: 0,
			compactions: 0,
			providerRetries: 0,
			outputTokens: 0,
			inputTokens: 0,
			lastPromptTokens: 0,
			cutOff: 0,
			budget,
			askedToRecord: false,
			stoppedBy: null,
		};
		state.turnDemand = demand;
		persistRunnerDebug();
		return state.currentTurn;
	}

	function closeTurnTrace(trace: TurnTrace): void {
		trace.durationMs = Date.now() - trace.durationMs;
		runnerDebug.turns.push(trace);
		sessionState().currentTurn = null;
		sessionState().turnDemand = null;
		persistRunnerDebug();
		diagnose("turn.finished", {
			...placeOf(trace.label),
			duration_ms: ms(trace.durationMs),
			calls: trace.calls,
			call_budget: trace.budget.modelCalls,
			output_tokens: trace.outputTokens,
			output_token_budget: trace.budget.outputTokens,
			input_tokens: trace.inputTokens,
			input_token_budget: trace.budget.inputTokens,
			stopped_by: trace.stoppedBy ?? undefined,
			program_step: trace.stalledProgramStep ?? trace.programStep,
			tool_calls: Object.values(trace.toolCalls).reduce((sum, count) => sum + count, 0),
			stored: trace.stored,
			refused: trace.refused,
			tool_errors: trace.toolErrors || undefined,
			compactions: trace.compactions || undefined,
			provider_retries: trace.providerRetries || undefined,
		});
	}

	const ABORT_SETTLE_MS = 30_000;

	function criteriaPathOf(slug: string): string {
		return `${nodePath.dirname(INPUT_PATHS.practiceIndex)}/${slug}.md`;
	}

	// Read once, for the turn that shows them: a check of a quote reads the same text, and no later read can fail.
	const criteriaTexts = new Map<string, string | null>();
	function criteriaFileOf(slug: string): string | null {
		let text = criteriaTexts.get(slug);
		if (text === undefined) {
			const file = criteriaPathOf(slug);
			text = existsSync(file) ? readFileSync(file, "utf8") : null;
			criteriaTexts.set(slug, text);
		}
		return text;
	}

	function criteriaOf(slugs: readonly string[]): string {
		return slugs
			.map((slug) => {
				const criteria = criteriaFileOf(slug) ?? "(criteria file missing)";
				const exhaustive = [...(practiceExhaustiveSources.get(slug) ?? [])];
				const rule =
					questionsOf(slug) === undefined
						? "an absence claim must have searched all of them"
						: "say that something is absent only when none of them shows it";
				const scope =
					exhaustive.length > 0
						? `Exhaustive sources (${rule}): ${exhaustive.join(", ")}.\n\n`
						: "";
				return `### Practice \`${slug}\`\n${scope}${criteria}`;
			})
			.join("\n\n");
	}

	// Compaction summarizes the opening away; resend its exact text after compaction.

	function assessmentOpening(brief: string): string {
		return `${prompt}\n\n${brief}\n\n`;
	}

	// Restore only the current practice's draft after compaction; other drafts are outside its context.
	function openingIfNeeded(brief: string): string {
		if (sessionState().openingInContext) {
			return "";
		}
		const review = sessionState().activeReview;
		const problemDrafts = review?.problems.inventory() ?? [];
		const ownDrafts = review?.draft != null;
		return `${assessmentOpening(brief)}${
			ownDrafts ? `## Recorded so far\n${recordedSoFar(sessionState().currentTurnSlugs)}\n\n` : ""
		}${problemDrafts.length === 0 ? "" : `## Local problem drafts (not admitted)\n${JSON.stringify(problemDrafts)}\nUse read_problem with one key to recover its complete local body before correcting it. Select keys explicitly with submit_result; unselected drafts are not submitted.\n\n`}`;
	}

	const RESULT_EXAMPLE = (() => {
		const context = taskEnvelope.paths.contextRoot;
		const example = [
			{
				outcome: "MET",
				summary: "Added test asserts that malformed date input is rejected",
				explanation:
					'The added assertion passes "not-a-date" to DateParser.parse and expects an error.',
				citations: [
					{
						sourceKind: "scm.pull-request.diff",
						sourcePath: `${context}/change.json`,
						path: "Tests/DateParserTests.swift",
						side: "NEW",
						startLine: 12,
						endLine: 12,
						quote: 'XCTAssertThrowsError(try DateParser.parse("not-a-date"))',
					},
				],
				evidence: {},
			},
			{
				outcome: "NOT_MET",
				summary: "New error branch of the parser ships without a test",
				explanation:
					"The change adds a branch that rejects an empty string; no added test feeds the parser one.",
				citations: [],
				problems: [
					{
						severity: "MINOR",
						summary: "Empty-string branch of the parser has no test",
						explanation:
							"The change adds a guard that throws for an empty string; no added test passes one.",
						citations: [
							{
								sourceKind: "scm.pull-request.diff",
								sourcePath: `${context}/change.json`,
								path: "App/DateParser.swift",
								side: "NEW",
								startLine: 30,
								endLine: 30,
								quote: "guard !text.isEmpty else { throw ParseError.empty }",
							},
						],
						basis: {
							type: "introduced",
							head: 0,
							explanation: "The change adds this branch on the new side.",
						},
					},
				],
				evidence: {
					search: {
						consulted: ["scm.pull-request.diff"],
						lookedFor: "an added test that passes an empty string to the parser",
						boundary: "the added test files of this change; tests outside the change were not read",
					},
				},
			},
			{
				outcome: "DOES_NOT_APPLY",
				summary: "No completed merge is recorded",
				explanation: "The captured provider record states that this work has not merged.",
				citations: [
					{
						sourceKind: "scm.pull-request.core",
						sourcePath: `${context}/metadata.json`,
						path: `${context}/metadata.json`,
						startLine: 3,
						endLine: 3,
						quote: '"is_merged": false',
					},
				],
				evidence: {
					inapplicability: {
						consulted: ["scm.pull-request.core"],
						prerequisite: "work that has merged",
						ruledOutBy: "the provider records is_merged as false",
					},
				},
			},
		];
		return `## How submit_result takes a result
The arguments are one complete result object for this session's practice, not a list and not a JSON-encoded string. Each block below is a whole alternative call, with an illustrative outcome, not evidence from this work. An introduced or worsened basis applies only to a change, such as a pull request; on other work, a problem is something the criteria require that the work lacks, with basis type duty:
${example.map((result) => `\`\`\`json\n${JSON.stringify(result, null, 1)}\n\`\`\``).join("\n\n")}`;
	})();

	function practiceTurnText(
		heading: string,
		slug: string,
		brief: string,
		prepared: string,
	): string {
		const illustrations = sessionState().openingInContext ? "" : `\n\n${RESULT_EXAMPLE}`;
		return `${openingIfNeeded(brief)}${heading}

${assignmentText(assignedInputs.get(slug))}${criteriaOf([slug])}${illustrations}${preparedSectionOf(slug, prepared)}

Submit one result for ${slug} with submit_result: the outcome its criterion above decides through its applicability, Judge and Defer, as the evidence supports it, DOES_NOT_APPLY and COULD_NOT_DETERMINE included. What the brief shows is yours to quote; read more when the criterion needs evidence beyond it. This session submits only this practice's result. For several NOT_MET problems, optionally use upsert_problem with a stable key for each full problem body; remove_problem retracts a draft. Then submit_result selects the ordered problemKeys instead of inline problems. Nothing is admitted until the complete result passes server admission.

${callBudgetText(PER_PRACTICE_WORK)}`;
	}

	async function main() {
		diagnose("review.planned", {
			calls_per_practice: PER_PRACTICE_WORK.modelCalls,
			output_tokens_per_practice: PER_PRACTICE_WORK.outputTokens,
			input_tokens_per_practice: PER_PRACTICE_WORK.inputTokens,
			ceiling_ms: AGENT_BUDGET_MS,
		});

		// The settings that the server staged (PiRuntimeFactory), as the SDK reads them; each session gets a copy.
		const settings = SettingsManager.create(
			CWD,
			AGENT_DIR,
			SANDBOX_SETTINGS_MANAGER_OPTIONS,
		).getSettings();
		// Disable instruction discovery; load only the server-staged orchestrator (see pi-agent-sandbox.ts).
		const orchestratorPath = `${AGENT_DIR}/AGENTS.md`;
		const orchestrator = promptWithPaths(readFileSync(orchestratorPath, "utf8"));
		const questionPrompt = promptWithPaths(QUESTION_PROMPT);
		const modelRuntime = await ModelRuntime.create({
			authPath: `${AGENT_DIR}/auth.json`,
			modelsPath: `${AGENT_DIR}/models.json`,
			allowModelNetwork: false,
		});

		const providerConfig = loadProviderConfig(CWD);
		if (
			!registerHephaestusProvider(
				modelRuntime,
				providerConfig,
				{ ...process.env, LLM_PROXY_TOKEN },
				LLM_PROXY_TOKEN,
				LLM_PROXY_CLAIM,
			)
		) {
			throw new Error(
				"Hephaestus provider is not configured — pi-provider.json and proxy credentials are required",
			);
		}
		const registeredModel = modelRuntime.getModel("hephaestus", providerConfig.modelId);
		if (!registeredModel) {
			throw new Error(`Hephaestus model was not registered: ${providerConfig.modelId}`);
		}
		const model = registeredModel;
		outputLimit = model.maxTokens > 0 ? model.maxTokens : Number.POSITIVE_INFINITY;
		diagnose("provider.registered", {
			api_protocol: providerConfig.apiProtocol,
			context_window: model.contextWindow,
			reasoning_effort: providerConfig.reasoningEffort?.toLowerCase() ?? "default",
		});
		const { thinkingLevel } = reasoningSetting(providerConfig.reasoningEffort);

		// SDK custom entries bind debug transcripts without entering the model context.
		function nativeSessionManager(practiceSlug: string | null) {
			const manager = SessionManager.create(CWD, `${CWD}/.sessions`);
			const binding: ReviewSessionBinding = {
				phase: "practice",
				practiceSlug,
				practiceVersionId:
					practiceIndex.find((practice) => practice.slug === practiceSlug)?.versionId ?? null,
				model: model.id,
				jobId: typeof taskEnvelope.jobId === "string" ? taskEnvelope.jobId : null,
				workspaceId: isDecimalId(taskEnvelope.workspaceId) ? taskEnvelope.workspaceId : null,
				openedAt: new Date().toISOString(),
			};
			manager.appendCustomEntry(REVIEW_SESSION_ENTRY, binding);
			return manager;
		}

		const streamUsage = newUsageLedger();
		let providerFailures = 0;
		let programStalls = 0;
		const measurementReply = { asked: false, received: false };
		const subscribeSession = (trackedSession: AgentSession) => {
			const scope = sessionState();
			return trackedSession.subscribe((event: AgentSessionEvent) =>
				sessionScopes.run(scope, () => {
					if (event.type === "turn_start" || event.type === "auto_retry_start") {
						measurementReply.asked = true;
						if (scope.servedTurn === null) {
							scope.servedTurn = scope.modelWait.call();
							persistRunnerDebug();
						}
					}
					// Responses can start the SDK message at headers, so content is the first sign of service.
					if (
						event.type === "message_update" ||
						event.type === "agent_end" ||
						(event.type === "message_end" && event.message.role === "assistant")
					) {
						if (scope.servedTurn !== null) {
							scope.servedTurn();
							scope.servedTurn = null;
							persistRunnerDebug();
						}
						scope.modelWait.started();
					}
					chargeWork(event);
					const label = practiceLogLabel();
					if (event.type === "tool_execution_start") {
						// A call a codemode script makes is the script's work, not a call the model sent: the loop
						// guards count only the latter, and the trace keeps the former apart.
						if (event.parentToolCallId === undefined) {
							measurementReply.received = true;
							diagnose("tool.called", { ...placeOf(label), tool: toolOf(event.toolName) });
							if (scope.currentTurn) {
								noteToolCall(scope.currentTurn, toolOf(event.toolName), event.args);
							}
						} else {
							diagnose("tool.called", {
								...placeOf(label),
								tool: toolOf(event.toolName),
								codemode: true,
							});
							if (scope.currentTurn) {
								const key = `codemode.${event.toolName}`;
								scope.currentTurn.toolCalls[key] = (scope.currentTurn.toolCalls[key] ?? 0) + 1;
							}
						}
					}
					forgetRepeatedRecordings(event);
					// SDK validation errors do not reach the tool, so log them from the session event.
					if (
						event.type === "tool_execution_end" &&
						event.isError &&
						!answeredByTool(scope, event)
					) {
						const result: unknown = event.result;
						const reason = firstLine(toolResultText(result));
						const tool =
							event.parentToolCallId === undefined
								? event.toolName
								: `codemode → ${event.toolName}`;
						// The reason is the tool's own result text, which can quote reviewed code or a credential.
						diagnose("tool.failed", {
							...placeOf(label),
							tool: toolOf(event.toolName),
							codemode: event.parentToolCallId === undefined ? undefined : true,
							reason_chars: reason.length,
						});
						noteSchemaRefusal(scope, event.toolName);
						if (scope.currentTurn) {
							scope.currentTurn.toolErrors += 1;
							scope.currentTurn.toolErrorReasons.push(`${tool}: ${reason}`);
						}
					}
					noteCompacting(scope, event);
					if (event.type === "compaction_end") {
						diagnose("context.compacted", {
							...placeOf(label),
							trigger: event.reason,
							failed: hasText(event.errorMessage),
						});
						if (!event.aborted && !hasText(event.errorMessage)) {
							scope.openingInContext = false;
						}
						if (scope.currentTurn && !event.aborted) {
							scope.currentTurn.compactions += 1;
							// A compaction calls the model outside the agent loop, so no assistant message charges its prompt.
							scope.currentTurn.inputTokens += callChargedInputTokens(event.result?.usage);
							// Pi can compact after the loop's last turn ends; no later check would see that it spent the budget.
							if (
								scope.currentTurn.stoppedBy === null &&
								spent(workOf(scope.currentTurn), scope.currentTurn.budget)
							) {
								stopTurn("budget");
							}
						}
					}
					// The SDK rides out a retryable provider failure on its own. A run that took longer, or that
					// gave up after several of these, says so here rather than looking like an idle session.
					if (event.type === "auto_retry_start") {
						if (scope.currentTurn) {
							scope.currentTurn.providerRetries += 1;
						}
						// The provider's message can quote the request, so the line names only the attempt.
						diagnose("provider.retrying", {
							...placeOf(label),
							attempt: event.attempt,
							attempts: event.maxAttempts,
							delay_ms: event.delayMs,
						});
					}
					if (event.type === "auto_retry_end" && !event.success) {
						if (scope.currentTurn) {
							scope.currentTurn.modelError = true;
							recordUnsuccessfulRetryEnd(scope.currentTurn);
						}
						providerFailures += 1;
						diagnose("provider.failed", { ...placeOf(label), retries: event.attempt });
					}
					if (event.type === "message_end" && event.message.role === "assistant") {
						addAssistantUsage(streamUsage, event.message);
						const { stopReason } = event.message;
						// An error or abort alone is not a reply; meaningful partial output is. Once answered,
						// later provider failures cannot turn a recording failure into a wholly unreachable review.
						if (
							(stopReason !== "error" && stopReason !== "aborted") ||
							event.message.content.some(
								(content) =>
									content.type === "toolCall" ||
									(content.type === "text" && !isBlank(content.text)),
							)
						) {
							measurementReply.received = true;
						}
						stopIfAttemptRefused(stopReason, event.message);
						if (scope.currentTurn) {
							scope.currentTurn.modelError = stopReason === "error";
							recordModelResponse(scope.currentTurn, stopReason, event.message);
						}
						const types = listOrEmpty(event.message.content).map((c) => c.type);
						const toolCalls = types.filter((t) => t === "toolCall").length;
						// An error can leave a review unanswered even when the SDK does not retry it.
						providerFailures += providerFailed(stopReason, scope.activeReview) ? 1 : 0;
						diagnose("assistant.message", {
							...placeOf(label),
							stop_reason: stopReason,
							tool_calls: toolCalls,
							text: types.includes("text"),
							thinking: types.includes("thinking"),
						});
					}
				}),
			);
		};

		const allSlugs = loadPracticeSlugs();
		practiceCoverageLedger = new PracticeCoverageLedger(PRACTICE_COVERAGE_PATH, allSlugs);
		persistRecordedNotes();
		const patch = nodePath.resolve(CWD, DIFF_PATCH);
		const diff =
			availableSourceKinds.has(DIFF_SOURCE) && existsSync(patch)
				? indexDiff(readFileSync(patch, "utf8"))
				: undefined;
		// One brief for each declared set and kind of session: practices that share both share its bytes.
		const briefs = new Map<string, ReturnType<typeof buildBrief>>();
		function briefOf(slug: string): ReturnType<typeof buildBrief> {
			const declared = declaredOf(slug);
			const asksQuestions = questionsOf(slug) !== undefined;
			const key = JSON.stringify([asksQuestions, ...[...declared].toSorted()]);
			const known = briefs.get(key);
			if (known !== undefined) {
				return known;
			}
			const built = buildBrief(
				CWD,
				{
					contextRoot: taskEnvelope.paths.contextRoot,
					repositoryRoot: taskEnvelope.paths.repositoryRoot,
				},
				{
					declared,
					scopeDiff:
						!asksQuestions &&
						diff !== undefined &&
						callsNeeded(diff.lines) > PER_PRACTICE_WORK.modelCalls,
					fileKinds: sourceFileSources,
					available: availableSourceKinds,
					extents: sourceExtents,
					...(asksQuestions ? { briefOnly: { partialKinds: partialSourceKinds } } : {}),
				},
			);
			briefs.set(key, built);
			return built;
		}
		diagnose("review.started", {
			practices: allSlugs.length,
			brief_chars_max: Math.max(0, ...allSlugs.map((slug) => briefOf(slug).text.length)),
		});

		const measureEnd = PROCESS_START_MS + AGENT_BUDGET_MS;
		const startMs = Date.now();
		const tooLate = Date.now() >= measureEnd;
		if (tooLate) {
			ended("review.failed", { reason: "ceiling_before_start" });
		}

		if (tooLate) {
			logPracticeCoverage();
			finalizeOutput();
			process.exit(1);
		}

		/** What a practice's session is told before its turn: the system prompt, and the start of the first message. */
		function openingOf(practice: string | null) {
			if (practice === null) {
				return { system: orchestrator, text: "", cacheBoundaries: [] };
			}
			const { text: brief, cacheBoundaries } = briefOf(practice);
			const [system, text] =
				questionsOf(practice) === undefined
					? [orchestrator, assessmentOpening(brief)]
					: [questionPrompt, questionOpening(brief)];
			const briefStart = text.indexOf(brief);
			return { system, text, cacheBoundaries: cacheBoundaries.map((end) => briefStart + end) };
		}

		const cacheConfig = providerConfig;
		function assessmentExtensions() {
			const scope = sessionState();
			const practice = scope.activePractice;
			const opening = openingOf(practice);
			const cacheExtension = assessmentCacheExtension(
				cacheConfig,
				modelRuntime,
				opening.text,
				taskEnvelope.workspaceId,
				taskEnvelope.jobId,
				opening.cacheBoundaries,
			);
			const practiceId =
				practice === null
					? undefined
					: practiceIndex.find((entry) => entry.slug === practice)?.practiceId;
			// Extension bindings belong to the native session that uses them.
			return [
				// "on" keeps every tool callable directly as well; scripts get no model catalog to call.
				createCodemodeExtension({ mode: "on", models: false }),
				cacheExtension,
				// A session with no practice reads only what every session reads.
				declaredSourcesExtension(declaredSourcesOf(practice), CWD),
				(pi: ToolCallHook) => {
					pi.on("tool_call", (event) => {
						const choosing = scope.activeReview?.forcedTool === SCOPE_TOOL;
						const reason =
							choosing && event.toolName !== SCOPE_TOOL
								? "Call scope_review first. No other tool can run until the host accepts the scope."
								: refusedWhileRecording(
										event.toolName,
										!choosing && scope.activeReview?.recordOnly === true,
									);
						if (reason !== undefined) {
							// The host refused this read; nothing about its source failed.
							scope.activeReview?.reads.forget(event.toolCallId);
						}
						return reason === undefined ? undefined : { block: true, reason };
					});
				},
				submissionExtension(providerConfig ?? {}, () => {
					const review = scope.activeReview;
					if (review?.forcedTool !== undefined) {
						return review.forcedTool;
					}
					return review?.requireSubmission === true ? "submit_result" : null;
				}),
				...(practiceId === undefined
					? []
					: [practiceHeaderExtension(practiceId, scope.activeReview?.stepId)]),
			];
		}

		type SessionOptions = Partial<Parameters<typeof openRunSession>[1]>;
		/** The tools that a session offers. A diagnostic names only these: a model can call a tool by any name. */
		const registeredTools = new Set<string>();
		const toolOf = (name: string) => (registeredTools.has(name) ? name : "other");
		async function openSession(tools: string[], customTools: SessionOptions["customTools"]) {
			const bash = createBashToolDefinition(CWD, {
				exposeSessionEnvironment: false,
				spawnHook: TOOL_SPAWN_HOOK,
			});
			// All tools run in this sandbox. Admission verifies the coverage against the server-held capture.
			const evidenceTools = [
				...(tools.includes("grep") ? [defineTool(createGrepToolDefinition(CWD))] : []),
				...(tools.includes("find") ? [defineTool(loopFindTool(CWD))] : []),
			];
			const sessionTools: NonNullable<SessionOptions["customTools"]> = tools.includes("bash")
				? [
						...evidenceTools,
						defineTool({
							...bash,
							description: `${bash.description} Use read or grep for source content you will rely on. Use bash for Git history and listings. Only simple literal single-file reads can receive exact read coverage; pipes, redirection, globs, substitutions, and compound commands keep coverage unknown.`,
							promptGuidelines: [
								"Use read or grep for evidence content. Use bash for Git history and listings.",
							],
						}),
						...(customTools ?? []),
					]
				: [...evidenceTools, ...(customTools ?? [])];
			for (const name of [...tools, ...sessionTools.map((tool) => tool.name)]) {
				registeredTools.add(name);
			}
			const { session: fresh, extensionsResult } = await openRunSession(
				{ cwd: CWD, agentDir: AGENT_DIR },
				{
					modelRuntime,
					model,
					thinkingLevel,
					systemPrompt: openingOf(sessionState().activePractice).system,
					tools,
					customTools: sessionTools.map((tool) => ({
						...tool,
						execute: AsyncLocalStorage.bind(async (...args: Parameters<typeof tool.execute>) =>
							tool.execute(...args),
						),
					})),
					extensions: assessmentExtensions(),
					settings,
					sessionManager: nativeSessionManager(sessionState().activePractice),
				},
			);
			const scope = sessionState();
			fresh.agent.streamFunction = waitForGateway(fresh.agent.streamFunction, gatewayPatienceEnd, {
				waiting: () => {
					scope.servedTurn ??= scope.modelWait.call();
				},
				unavailable: gatewayUnavailable,
				refused: (rule) => {
					diagnose("gateway.call_refused", { refusal: rule });
					const reason = REVIEW_REFUSALS.get(rule);
					if (reason === undefined || scope.activeReview === null) {
						return false;
					}
					scope.activeReview.refusedCall = reason;
					if (reason === "budget") {
						refusedForBudget.add(scope.activeReview.slug);
					} else {
						stepRefused = true;
					}
					return true;
				},
			});
			if (scope.currentTurn?.practiceSlug !== undefined) {
				const stream = fresh.agent.streamFunction;
				fresh.agent.streamFunction = (
					requestModel,
					context,
					options,
				): ReturnType<AgentSession["agent"]["streamFunction"]> => {
					const trace = scope.currentTurn;
					if (trace === null || trace.stoppedBy !== null || spent(workOf(trace), trace.budget)) {
						throw new UnratedError("budget", "the practice reservation is spent");
					}
					// A final call can finish, but cannot write tokens beyond its turn or reserved for a sibling practice.
					scope.callOutputLimit = Math.min(
						options?.maxTokens ?? requestModel.maxTokens,
						trace.budget.outputTokens - trace.outputTokens,
					);
					trace.step = "model_dispatch";
					// The count goes on this request only and is never stored: a tool result that carried it would
					// no longer match the source that read receipts compare it with, and no earlier message changes.
					// A compaction's summary request gets no count, so no summary keeps a stale one.
					const left = scope.compacting ? null : callsLeftText(trace.calls, trace.budget);
					const request =
						left === null
							? context
							: {
									...context,
									messages: [
										...context.messages,
										{ role: "user" as const, content: left, timestamp: Date.now() },
									],
								};
					return stream(requestModel, request, { ...options, maxTokens: scope.callOutputLimit });
				};
			}
			if (extensionsResult.errors.length > 0) {
				diagnose("extension.failed", { extensions: extensionsResult.errors.length });
			}
			resetSessionGuards();
			sessionState().openingInContext = false;
			sessionState().lastEventAt = Date.now();
			sessionState().activeSession = fresh;
			return { session: fresh, unsubscribe: subscribeSession(fresh) };
		}

		// Keep settlement handlers subscribed until the native session stops.
		async function stopBeforeSwitching(session: AgentSession): Promise<void> {
			const deadline = scheduleDeadline(ABORT_SETTLE_MS, () => undefined);
			try {
				const stopped = await Promise.race([
					stopSession(session).then(() => true),
					deadline.elapsed.then(() => false),
				]);
				if (!stopped) {
					throw new SessionUnsettledError(
						"Native session did not settle; no later session may start",
					);
				}
			} catch (error) {
				measurementClosed = true;
				throw error;
			} finally {
				clearTimeout(deadline.timer);
			}
		}

		async function closeSession(opened: Awaited<ReturnType<typeof openSession>>): Promise<void> {
			opened.session.abortCompaction();
			try {
				await stopBeforeSwitching(opened.session);
				holdTranscript(opened.session);
			} finally {
				opened.unsubscribe();
				if (sessionState().activeSession === opened.session) {
					sessionState().activeSession = null;
				}
			}
		}

		// Liveness, not a budget: a turn that shows no sign of life for STALL_MS is aborted.
		const checkStall = (scope: ReviewSessionState) => {
			sessionScopes.run(scope, () => {
				const turn = scope.currentTurn;
				if (
					turn?.stoppedBy === null &&
					!scope.modelWait.waitsForModel() &&
					Date.now() - scope.lastEventAt >= STALL_MS
				) {
					if (turn.step === "practice_program" && turn.abortProgram !== undefined) {
						programStalls += 1;
					} else {
						providerFailures += 1;
					}
					stopTurn("stall");
				}
			});
		};
		const stallWatch = setInterval(() => {
			for (const scope of [rootSessionState, ...activeScopes]) {
				checkStall(scope);
			}
		}, STALL_CHECK_MS);
		stallWatch.unref();

		const evidenceSources = captureSources();
		const inputReader = new InputReader({ practicesDir: INPUT_PATHS.practiceScripts });
		const measuringEnded = new AbortController();
		function gatewayUnavailable(): void {
			gatewayFailure ??= new GatewayUnavailableError(
				"The gateway stayed unreachable until the work ended, or repeatedly disconnected a model response",
			);
			measuringEnded.abort(gatewayFailure);
		}
		const scopeContext: ScopeContext = {
			job: {
				cwd: CWD,
				paths: taskEnvelope.paths,
				inputPaths: INPUT_PATHS,
				reviewInputRoot: REVIEW_INPUT_ROOT,
				proxy: { url: LLM_PROXY_URL, token: LLM_PROXY_TOKEN, claim: LLM_PROXY_CLAIM },
				practiceIndex,
				evidenceSources,
				diff,
				sourceFileSources,
				completeSourceKinds,
				capturedTexts,
				inputReader,
				recordNudge: RECORD_NUDGE,
				abortSettleMs: ABORT_SETTLE_MS,
			},
			limits: {
				perPracticeWork: PER_PRACTICE_WORK,
				processStartMs: PROCESS_START_MS,
				measureEnd,
				measuringEnded: measuringEnded.signal,
				gatewayPatience,
			},
			practices: {
				practiceAt,
				programOf,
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
				criteriaTextOf: (slug) => criteriaFileOf(slug) ?? "",
			},
			records: {
				reviewState,
				executions,
				assignedInputs,
				assignmentReceipts,
				sessionFiles,
				blockedPractices,
				hostCheckFailures,
				skippedPractices,
				practiceSources: runnerDebug.practiceSources,
				questionAnswers,
				workflowAnswers,
				reviewPasses: runnerDebug.reviewPasses,
			},
			persistence: {
				persistReviewState,
				maybeWriteResultFile,
				persistPracticeCoverage,
				persistRecordedNotes,
				stageEnded,
			},
			turns: {
				placeOf,
				openTurnTrace,
				closeTurnTrace,
				stopTurn,
				owedPractices,
				sessionFacts,
				countRefusal,
				forgetRefusals,
			},
			sessions: {
				sessionState,
				openSession,
				closeSession,
				settleSession,
				exposedTranscripts,
				stopFailure: { error: null },
			},
		};

		// Set when measuring returned without a session: that session's later failure changes nothing of the run.
		let measurementLeft = false;
		/**
		 * The sessions' outcomes, or only the ones that settled by `closeBy`. Whatever still runs then is left behind,
		 * so the runner keeps the watchdog's reserve to record and stage what it measured.
		 */
		async function settledBy<T>(
			running: readonly Promise<T>[],
			closeBy: number,
		): Promise<(PromiseSettledResult<T> | undefined)[]> {
			const outcomes: (PromiseSettledResult<T> | undefined)[] = running.map(() => undefined);
			const all = Promise.all(
				running.map(async (work, index) => {
					try {
						outcomes[index] = { status: "fulfilled", value: await work };
					} catch (error: unknown) {
						outcomes[index] = { status: "rejected", reason: error };
					}
				}),
			);
			const deadline = scheduleDeadline(Math.max(0, closeBy - Date.now()), () => undefined);
			try {
				await Promise.race([all, deadline.elapsed]);
			} finally {
				clearTimeout(deadline.timer);
			}
			const left = outcomes.filter((outcome) => outcome === undefined).length;
			if (left > 0) {
				measurementClosed = true;
				measurementLeft = true;
				diagnose("measurement.left_at_deadline", { sessions_left: left });
				persistRunnerDebug();
			}
			return outcomes;
		}

		function turnOf(slug: string) {
			const turn = allSlugs.indexOf(slug) + 1;
			return {
				label: `turn ${turn}/${allSlugs.length} (${slug})`,
				heading: `## Turn ${turn} of ${allSlugs.length}: ${slug}`,
			};
		}

		/** What the runner measures, in the order of the practices: a practice alone, or one run of a workflow package. */
		function plannedWork() {
			const steps =
				workflowRuns.length === 0
					? null
					: reviewSteps({
							url: requiredEnv("SANDBOX_STEPS_URL"),
							headers: { authorization: `Bearer ${LLM_PROXY_TOKEN}`, ...LLM_PROXY_CLAIM },
							signal: gatewayPatience(),
							redact: redactCredentials,
						});
			const checked = new Set<string>();
			return allSlugs.flatMap((slug) => {
				if (checked.has(slug)) {
					return [];
				}
				const workflow = workflowRuns.find(({ assignments }) =>
					assignments.some((assignment) => assignment.slug === slug),
				);
				if (workflow === undefined || steps === null) {
					const { label, heading } = turnOf(slug);
					return [{ slug, measure: async () => runScope(scopeContext, label, heading, [slug]) }];
				}
				for (const assignment of workflow.assignments) {
					checked.add(assignment.slug);
				}
				return [
					{ slug, measure: async () => runWorkflowRun(scopeContext, workflow, steps, turnOf) },
				];
			});
		}

		async function measurePractices(): Promise<void> {
			const planned = plannedWork();
			const stalled = newStallRule();
			const serial = practiceIndex.some((practice) => practice.contextPaths !== undefined);
			if (serial) {
				for (const [index, slug] of allSlugs.entries()) {
					PLACES.set(turnOf(slug).label, { phase: "review", turn: index + 1 });
				}
				for (const { measure } of planned) {
					const [outcome] = await settledBy([measure()], CLOSE_BY);
					if (outcome === undefined) {
						break;
					}
					if (outcome.status === "rejected") {
						throw outcome.reason instanceof Error
							? outcome.reason
							: new Error(String(outcome.reason));
					}
					const stop = outcome.value;
					if (stalled(stop)) {
						unreachedReason = "unavailable";
						diagnose("measurement.ended", { reason: "stalled" });
						break;
					}
					if (stop === "safety") {
						diagnose("measurement.ended", { reason: "safety" });
						break;
					}
				}
			} else {
				// The server's index owns the start order.
				for (const [index, slug] of allSlugs.entries()) {
					PLACES.set(turnOf(slug).label, {
						phase: "review",
						turn: index + 1,
						practice: practiceAt(slug),
					});
				}
				const baseHeapBytes = getHeapStatistics().used_heap_size;
				const pace = new SessionPace(
					(running) =>
						running < SESSION_LIMIT &&
						roomForSession({ running, scriptHeapBytes: SCRIPT_HEAP_BYTES, baseHeapBytes }),
				);
				let sessionsAtOnce = 0;
				// Two unanswered sessions stop new starts only: a running session that is answered keeps its work, and
				// one that waits ends on its own retries.
				const stalledStarts = new AbortController();
				const startsEnd = AbortSignal.any([
					measuringEnded.signal,
					stalledStarts.signal,
					AbortSignal.timeout(Math.max(0, measureEnd - RETURN_MS - Date.now())),
				]);
				const runSession = async (work: (typeof planned)[number], scope: ReviewSessionState) => {
					try {
						const stop = await sessionScopes.run(scope, work.measure);
						if (stalled(stop) && !stalledStarts.signal.aborted) {
							unreachedReason = "unavailable";
							diagnose("measurement.ended", { reason: "stalled" });
							stalledStarts.abort();
						}
					} catch (error) {
						if (measurementLeft) {
							throw error;
						}
						// The first failure in time is the cause; the abort below can fail the other sessions after it.
						sessionFailure ??= { error };
						measurementClosed = true;
						unreachedReason = "error";
						measuringEnded.abort(
							new UnratedError("unavailable", "a review session could not stop safely"),
						);
						throw error;
					} finally {
						pace.end(scope.modelWait);
						activeScopes.delete(scope);
					}
				};
				const running: Promise<void>[] = [];
				let notStarted = 0;
				for (const [index, work] of planned.entries()) {
					if (!(await pace.nextStart(startsEnd, measureEnd - RETURN_MS)) || measurementClosed) {
						notStarted = planned.length - index;
						break;
					}
					const scope = newSessionState();
					scope.plannedPractice = work.slug;
					pace.begin(scope.modelWait);
					sessionsAtOnce = Math.max(sessionsAtOnce, pace.sessions);
					activeScopes.add(scope);
					running.push(runSession(work, scope));
				}
				const settled = await settledBy(running, CLOSE_BY);
				const workers = settled.filter((worker) => worker !== undefined);
				runnerDebug.sessionsAtOnce = sessionsAtOnce;
				diagnose("review.paced", {
					sessions_at_once: sessionsAtOnce,
					held_for_memory: pace.heldForMemory,
					not_started: notStarted,
				});
				const failure = workers.find((worker) => worker.status === "rejected");
				if (failure?.status === "rejected") {
					diagnose("measurement.stopped", { error: errorKind(failure.reason) });
				}
			}
		}

		try {
			await measurePractices();
		} finally {
			measuringEnded.abort(new UnratedError("deadline", "measuring ended"));
			persistRecordedNotes();
			const measureDurationMs = Date.now() - startMs;
			const measureUsage = extractUsageFromSession({}, streamUsage);
			accumulateUsage(measureUsage);
			runnerDebug.attempts.push({
				label: "measure",
				durationMs: measureDurationMs,
				assistantMessages: measureUsage.assistantMessages,
				stopReasons: measureUsage.stopReasons,
				usage: measureUsage,
				resultFilePresent: hasPersistedReviewState(),
			});
			persistRunnerDebug();
			persistUsage();
			diagnose("measurement.finished", {
				duration_ms: ms(measureDurationMs),
				calls: measureUsage.totalCalls,
				stopped_turns: runnerDebug.turns.filter((turn) => turn.stoppedBy !== null).length,
				results: reviewState.size,
			});
		}

		const notReached = missingSlugs(allSlugs, [...reviewState.keys(), ...skippedPractices]);
		for (const practiceSlug of notReached) {
			const stop = executions.get(practiceSlug)?.stopReason ?? unreachedReason;
			runtimeNonResults.push({ practiceSlug, reason: nonResultReason(practiceSlug, stop) });
		}
		logPracticeCoverage();
		if (notReached.length > 0) {
			diagnose("review.partial", {
				without_result: notReached.length,
				practices: allSlugs.length,
			});
		}

		if (gatewayFailure !== undefined) {
			throw gatewayFailure;
		}
		// A lost gateway or our server's own error decides the exit, as on the serial path. Any other session failure
		// leaves what the other sessions staged to the partial exit.
		if (sessionFailure !== undefined && exitCodeOf(sessionFailure.error) !== FATAL_EXIT) {
			throw sessionFailure.error;
		}
		if (stagingFailure !== undefined) {
			throw stagingFailure.error;
		}
		if (!maybeWriteResultFile()) {
			if (
				stepRefused ||
				((programStalls > 0 || providerFailures > 0 || measurementReply.asked) &&
					!measurementReply.received)
			) {
				ended("review.unreachable", {
					unanswered_calls: providerFailures,
					reason: programStalls > 0 ? "stalled" : undefined,
				});
				finalizeOutput();
				process.exit(PROVIDER_UNREACHABLE_EXIT);
			}
			// A session's own fatal error is why no practice produced a result: it is not thrown above.
			ended("review.failed", {
				reason: "no_practice",
				error: sessionFailure === undefined ? undefined : errorKind(sessionFailure.error),
			});
			finalizeOutput();
			process.exit(1);
		}

		for (const practiceSlug of allSlugs) {
			await stageEnded(practiceSlug);
		}
		const withoutResult = allSlugs.filter(
			(slug) => !stagedPractices.has(slug) && !skippedPractices.has(slug),
		);
		if (withoutResult.length > 0) {
			for (const slug of withoutResult) {
				diagnose("practice.without_result", {
					practice: practiceAt(slug),
					program_stop: executions.get(slug)?.stopReason ?? unreachedReason,
				});
			}
			finalizeOutput();
			process.exit(PARTIAL_REVIEW_EXIT);
		}

		measurementClosed = true;
		await admit(
			{
				contractVersion: 3,
				reviewId: taskEnvelope.reviewId,
				jobId: taskEnvelope.jobId,
				attempt: taskEnvelope.attempt,
			},
			async (body, signal) =>
				fetch(`${LLM_PROXY_URL}/admit-results`, {
					method: "POST",
					signal,
					headers: {
						authorization: `Bearer ${LLM_PROXY_TOKEN}`,
						...LLM_PROXY_CLAIM,
						"content-type": "application/json",
						...(hasText(process.env.TRACEPARENT) ? { traceparent: process.env.TRACEPARENT } : {}),
					},
					body: redactCredentials(body),
				}),
			gatewayPatience(),
		);
		diagnose("review.succeeded", { results: reviewState.size });
		finalizeOutput();
		process.exit(0);
	}

	function finalizeOutputQuietly() {
		try {
			finalizeOutput();
		} catch (error) {
			diagnose("output.failed", { error: errorKind(error) });
		}
	}

	process.on("uncaughtException", (err) => {
		ended("review.fatal", { error: errorKind(err) });
		finalizeOutputQuietly();
		process.exit(2);
	});

	process.on("unhandledRejection", (reason) => {
		ended("review.unhandled_rejection", { error: errorKind(reason) });
		finalizeOutputQuietly();
		process.exit(2);
	});

	// Admission transport failures keep their retryable code; a server error keeps its own.
	function exitCodeOf(error: unknown): number {
		if (error instanceof AdmissionUnreachableError || error instanceof GatewayUnavailableError) {
			return SERVER_UNREACHABLE_EXIT;
		}
		return isAdmissionServerError(error) ? SERVER_ERROR_EXIT : FATAL_EXIT;
	}

	async function run(): Promise<void> {
		try {
			await main();
		} catch (error) {
			ended("review.fatal", { error: errorKind(error) });
			unreachedReason = "error";
			finalizeOutputQuietly();
			process.exit(exitCodeOf(error));
		}
	}

	await run();
}

if (import.meta.main) {
	await runReviewJob();
}
