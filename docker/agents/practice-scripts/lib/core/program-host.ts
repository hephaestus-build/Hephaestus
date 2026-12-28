/**
 * Reviews one admitted practice under the scope the host supplies, and checks each answer: the result of a
 * review, and what the code of a workflow package decided.
 */
import { DIFF_SOURCE, TREE_SOURCE } from "../../kits/scm/sources.ts";

import {
	parseCandidate,
	sessionCandidateSchema,
	CANDIDATE_LIMITS,
	type Candidate,
	type Citation,
	type Coverage,
	type Omission,
	type ParsedSessionCandidate,
	type SessionCandidate,
	type ProgramCalls,
	type ReadReceipt,
	type ReviewSessionFacts,
	type RunStatus,
	type StopReason,
} from "./contract.ts";
import { noReceipts, type EvidenceReader, type Receipts } from "./evidence-reader.ts";
import type { ProgramJob } from "./ipc.ts";
import { canonicalJson, isJsonObject } from "./json.ts";
import { reasonOf, UnratedError } from "./practice-script.ts";
import { recordFiles, type CapturedText } from "./record-files.ts";
import { messageOf, stopReasonOf } from "./script-run.ts";

/** How one practice's review ended, and the candidate when it passed the host's checks. */
export interface ProgramOutcome {
	candidate?: Candidate;
	readReceipts?: readonly ReadReceipt[];
	program: { kind: "builtin" | "custom"; digest: string | null };
	status: RunStatus;
	stopReason: StopReason | null;
	/** Why the program failed; only on `failed`. */
	error?: string;
	calls: ProgramCalls;
	/** What the practice's review sessions did. The runner that opens them adds it. */
	reviewSessions?: ReviewSessionFacts;
	coverageReached: Receipts;
	/** When the program started, on the clock of `performance.now()`, which no clock change moves. */
	startedAt: number | null;
	durationMs: number | null;
}

/** A captured source that the practice declares in its reads. Code that decides needs it read in full. */
export interface RequiredSource {
	sourceKind: string;
	sourcePath: string;
}

export interface ProgramSources {
	requiredSources: readonly RequiredSource[];
	records?: ReturnType<typeof recordFiles>;
}

/** A string extracted for citation adds no content when its own record is in the same source. */
export function requiredSources(
	declared: Iterable<string>,
	captured: ReadonlyMap<string, string>,
	texts: readonly CapturedText[],
): ProgramSources {
	const reads = new Set(declared);
	const records = recordFiles(texts);
	const required = [...captured]
		.filter(([file, kind]) => {
			if (kind === TREE_SOURCE || !reads.has(kind)) {
				return false;
			}
			const record = records(kind, file);
			return (
				record?.stagedPath !== file ||
				record.recordPath === file ||
				captured.get(record.recordPath) !== kind
			);
		})
		.map(([sourcePath, sourceKind]) => ({ sourceKind, sourcePath }));
	return { requiredSources: required, records };
}

const BUILTIN = { kind: "builtin", digest: null } as const;

/**
 * The outcome of a practice the host did not start: the attempt's time or budget ran out first, or
 * the attempt was cancelled.
 */
export function notReached(
	stopReason: StopReason,
	receipts: Receipts = noReceipts(),
): ProgramOutcome {
	return {
		program: BUILTIN,
		status: "not-reached",
		stopReason,
		calls: { review: 0 },
		coverageReached: { ...receipts },
		startedAt: null,
		durationMs: null,
	};
}

interface ReviewServices extends ProgramSources {
	reader: Pick<EvidenceReader, "readReceipts" | "notCapturedRecords" | "allowsCitation">;
	/** Runs the review session. It rejects with `UnratedError` when the session gives no result. */
	review: (signal: AbortSignal) => Promise<Candidate>;
	signal: AbortSignal;
	receipts: Receipts;
}

/** Runs one review of a practice, and checks its candidate as a whole. */
export async function runPracticeReview(
	job: ProgramJob,
	services: ReviewServices,
): Promise<ProgramOutcome> {
	const startedAt = performance.now();
	const calls = { review: 0 };
	const finished = (
		status: RunStatus,
		stopReason: StopReason | null,
		parts: Pick<ProgramOutcome, "candidate" | "error" | "readReceipts">,
	): ProgramOutcome => ({
		...parts,
		program: BUILTIN,
		status,
		stopReason,
		calls,
		coverageReached: { ...services.receipts },
		startedAt,
		durationMs: Math.round(performance.now() - startedAt),
	});
	const signal = AbortSignal.any([
		services.signal,
		AbortSignal.timeout(Math.max(0, job.deadline - Date.now())),
	]);
	const throwIfOver = () => {
		signal.throwIfAborted();
		if (Date.now() >= job.deadline) {
			throw new UnratedError("deadline", "the review reached its deadline");
		}
	};
	let candidate: Candidate;
	try {
		throwIfOver();
		calls.review += 1;
		candidate = await services.review(signal);
		throwIfOver();
	} catch (error) {
		return finished("failed", signal.aborted ? stopReasonOf(signal) : reasonOf(error), {
			error: messageOf(error),
		});
	}
	const checked = checkProgramAnswer(candidate, job.inputs.scope, job.files, services, [candidate]);
	return "error" in checked
		? finished("failed", checked.stopReason, { error: checked.error })
		: finished("ok", null, checked);
}

const rejected = (stopReason: StopReason, { error }: { error: string }) => ({
	stopReason,
	error,
});
/** The same evidence, coverage and scan checks apply to a review and to a code step. */
export function checkProgramAnswer(
	value: unknown,
	scope: ProgramJob["inputs"]["scope"],
	files: ProgramJob["files"],
	sources: Pick<ReviewServices, keyof ProgramSources | "reader" | "receipts">,
	returned: readonly Candidate[],
) {
	const { reader, receipts } = sources;
	let decided: Coverage | null = null;
	let unchanged = false;
	let shaped: ParsedSessionCandidate | SessionCandidate;
	if (isJsonObject(value) && "coverage" in value) {
		const parsed = parseCandidate(value);
		if (!parsed.ok) {
			return rejected("invalid-candidate", {
				error: `the program returned no valid result: ${parsed.reasonCode}: ${parsed.message}`,
			});
		}
		const { coverage, ...rest } = parsed.candidate;
		const prior = returned.filter(
			(review) => canonicalJson(review.coverage) === canonicalJson(coverage),
		);
		if (prior.length === 0) {
			return rejected("invalid-candidate", {
				error: "the result carries host coverage that no review of this practice returned",
			});
		}
		// Only a change to the wording can keep the review's proof (ADR 0064).
		if (
			prior.some(
				(review) =>
					review.outcome === rest.outcome &&
					canonicalJson(citationsOf(review)) === canonicalJson(citationsOf(rest)),
			)
		) {
			decided = coverage;
		}
		unchanged = prior.some((review) => canonicalJson(review) === canonicalJson(parsed.candidate));
		shaped = rest;
	} else {
		const parsed = sessionCandidateSchema.safeParse(value);
		if (!parsed.success) {
			return rejected("invalid-candidate", {
				error: `the program returned no valid result: ${parsed.error.issues[0]?.message ?? "invalid"}`,
			});
		}
		shaped = parsed.data;
	}
	const citations = citationsOf(shaped);
	const scopeRequired = returned.some((review) => review.coverage.scopeRequired === true);
	const readReceipts = [
		...new Map(
			[...reader.readReceipts, ...(decided?.receipts ?? [])].map((receipt) => [
				JSON.stringify(receipt),
				receipt,
			]),
		).values(),
	];
	if (readReceipts.length > CANDIDATE_LIMITS.receipts) {
		return rejected("too-large", { error: "read receipts exceed the proof bound" });
	}
	if (scope.kind === "SCAN" && citations.some((citation) => !reader.allowsCitation(citation))) {
		return rejected("invalid-candidate", {
			error: "a scan citation is outside its frozen context",
		});
	}
	// Code that changes the wording says something itself, so it needs the evidence that it asked for.
	if (!unchanged) {
		const unread = unreadEvidence(receipts, reader.notCapturedRecords);
		if (unread !== null) {
			return rejected("unread-evidence", { error: unread });
		}
	}
	// A search proves an absence only for the decision that ran it: the review, or else the code.
	const searchedBy = new Set(
		(decided?.receipts ?? reader.readReceipts).map((receipt) => JSON.stringify(receipt)),
	);
	const proof = readReceipts.filter(
		(receipt) => receipt.status !== "SEARCHED" || searchedBy.has(JSON.stringify(receipt)),
	);
	const coverage = hostCoverage(
		decided,
		scopeRequired,
		decided === null ? unreadSources(citations, sources, readReceipts, files?.change != null) : [],
		receipts,
		proof,
	);
	if (decided === null && shaped.outcome === "DOES_NOT_APPLY" && !coverage.complete) {
		return rejected("unread-evidence", {
			error: "a Does not apply that code decided needs complete coverage",
		});
	}
	const final = parseCandidate({ ...shaped, coverage });
	if (!final.ok) {
		return refusedCandidate(final);
	}
	const { candidate } = final;

	if (scope.kind === "SCAN" && candidate.outcome === "MET") {
		const file = scope.item.path;
		if (
			!readReceipts.some(
				(receipt) =>
					receipt.path === file &&
					receipt.version === files?.head.commit &&
					receipt.status === "COMPLETE",
			) ||
			receipts.failedReads > 0 ||
			receipts.truncatedReads > 0
		) {
			return rejected("unread-evidence", {
				error:
					"SCAN MET requires a complete receipt for the assigned pinned file and complete relevant host coverage",
			});
		}
	}
	return { candidate, readReceipts: proof };
}

/**
 * What a review returned, with the reads that a workflow program made for the same practice. A failed read can make a Met invalid even when the session itself succeeded.
 */
export function withProgramReads(
	candidate: Candidate,
	reads: Receipts,
	readReceipts: readonly ReadReceipt[],
) {
	const { coverage: reviewed, ...rest } = candidate;
	// A search proves an absence only for the review that ran it.
	const ofProgram = readReceipts.filter((receipt) => receipt.status !== "SEARCHED");
	const proof = [
		...new Map(
			[...reviewed.receipts, ...ofProgram].map((receipt) => [JSON.stringify(receipt), receipt]),
		).values(),
	];
	if (proof.length > CANDIDATE_LIMITS.receipts) {
		return rejected("too-large", { error: "read receipts exceed the proof bound" });
	}
	const checked = parseCandidate({
		...rest,
		coverage: hostCoverage(reviewed, reviewed.scopeRequired === true, [], reads, proof),
	});
	return checked.ok ? checked : refusedCandidate(checked);
}

/** A Met without complete coverage lacks a read. Any other refusal is about the answer itself. */
function refusedCandidate({ reasonCode, message }: { reasonCode: string; message: string }) {
	return rejected(
		reasonCode === "met_coverage_incomplete" ? "unread-evidence" : "invalid-candidate",
		{ error: `${reasonCode}: ${message}` },
	);
}

interface Cited {
	citations: readonly Citation[];
	problems?: readonly { citations: readonly Citation[] }[];
	example?: { citation: Citation };
	evidence: {
		search?: unknown;
		inapplicability?: unknown;
		openQuestions?: readonly { citation?: Citation }[];
	};
}

/**
 * Why code cannot decide: it asked for evidence that it did not get. It cannot know what that evidence
 * says, so a failure to read never becomes a statement about the work. A review keeps its result: the
 * review session reads for itself, and its coverage records what the program could not read.
 */
function unreadEvidence(program: Receipts, notCaptured: readonly string[]): string | null {
	if (program.failedReads > 0) {
		return `the program decided after ${String(program.failedReads)} of its reads failed`;
	}
	return notCaptured.length > 0
		? `the program decided after reading records that were not captured: ${notCaptured.join(", ").slice(0, 200)}`
		: null;
}

/** Every citation of a candidate: its own, its problems', its example's and its open questions'. */
function citationsOf(candidate: Cited): Citation[] {
	const questions = candidate.evidence.openQuestions ?? [];
	return [
		...candidate.citations,
		...(candidate.problems ?? []).flatMap((problem) => problem.citations),
		...(candidate.example === undefined ? [] : [candidate.example.citation]),
		...questions.flatMap((question) =>
			question.citation === undefined ? [] : [question.citation],
		),
	];
}

/**
 * What code left unread, by the rule review sessions follow: each required source and each cited
 * source needs a complete read, or the host supplied it whole (the captured change). Code that read
 * nothing covers nothing.
 */
function unreadSources(
	citations: readonly Citation[],
	{ requiredSources: required, records }: ProgramSources,
	receipts: readonly ReadReceipt[],
	changeSupplied: boolean,
): Omission[] {
	const complete = (sourcePath: string, file?: string) =>
		receipts.some(
			(receipt) =>
				receipt.status === "COMPLETE" &&
				receipt.sourcePath === sourcePath &&
				(file === undefined || receipt.path === file),
		);
	const covered = (sourceKind: string, sourcePath: string, file?: string) =>
		sourceKind === DIFF_SOURCE ? changeSupplied : complete(sourcePath, file);
	const unreadRequired = required
		.filter((source) => !covered(source.sourceKind, source.sourcePath))
		.map((source) => source.sourcePath);
	const unreadCited = [
		...new Set(
			citations
				.filter(({ sourceKind, sourcePath, path }) => {
					const record = records?.(sourceKind, path);
					// A citation can name the staged string. Another file of the same kind
					// cannot stand in for the record that contains the quoted text.
					if (record !== undefined) {
						if (!covered(sourceKind, record.recordPath)) {
							return true;
						}
						if (sourcePath === record.stagedPath) {
							return false;
						}
					}
					return !covered(sourceKind, sourcePath, sourceKind === TREE_SOURCE ? path : undefined);
				})
				.map((citation) => citation.path),
		),
	];
	const omitted: Omission[] = [];
	for (const [what, items] of [
		["required sources not read in full", unreadRequired],
		["cited sources not read in full", unreadCited],
	] as const) {
		if (items.length > 0) {
			omitted.push({
				what,
				count: items.length,
				reason: "unavailable",
				items: items
					.slice(0, CANDIDATE_LIMITS.omissionItems)
					.map((item) => item.slice(0, CANDIDATE_LIMITS.warrantFieldChars)),
			});
		}
	}
	if (receipts.length === 0 && !changeSupplied) {
		omitted.push({
			what: "no relevant source was supplied or read",
			count: 1,
			reason: "unavailable",
		});
	}
	return omitted;
}

/** The coverage the host attaches: the review's, or none, with the reads of the workflow added to it. */
function hostCoverage(
	reviewed: Coverage | null,
	scopeRequired: boolean,
	unread: readonly Omission[],
	workflow: Receipts,
	receipts: readonly ReadReceipt[],
): Coverage {
	const omitted: Omission[] = [
		...unread,
		...(reviewed === null || reviewed.complete ? [] : reviewed.omitted),
	];
	if (workflow.truncatedReads > 0) {
		omitted.push({
			what: "workflow reads cut short",
			count: workflow.truncatedReads,
			reason: "truncated",
		});
	}
	if (workflow.failedReads > 0) {
		omitted.push({
			what: "workflow reads that failed",
			count: workflow.failedReads,
			reason: "unavailable",
		});
	}
	const base = {
		source: "host" as const,
		...(scopeRequired && { scopeRequired }),
		...(reviewed?.scope && { scope: reviewed.scope }),
		reads: (reviewed?.reads ?? 0) + workflow.reads,
		truncatedReads: (reviewed?.truncatedReads ?? 0) + workflow.truncatedReads,
		failedReads: (reviewed?.failedReads ?? 0) + workflow.failedReads,
		receipts,
	};
	const [first, ...rest] = omitted;
	return first === undefined
		? { ...base, complete: true }
		: { ...base, complete: false, omitted: [first, ...rest] };
}
