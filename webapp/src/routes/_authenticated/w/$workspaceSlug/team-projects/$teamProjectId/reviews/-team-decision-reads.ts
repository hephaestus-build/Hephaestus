import {
	type UseQueryResult,
	useMutation,
	useQueries,
	useQuery,
	useQueryClient,
} from "@tanstack/react-query";
import { useEffect, useRef, useState } from "react";

import {
	getTeamProjectOptions,
	getTeamProjectQueryKey,
	listTeamDecisionsOptions,
	listTeamDecisionsQueryKey,
	recordTeamDecisionMutation,
} from "@/api/@tanstack/react-query.gen";
import type {
	RecordTeamDecisionData,
	RecordTeamDecisionError,
	RecordTeamDecisionResponse,
	ReviewSummary,
	TeamDecision,
} from "@/api/types.gen";
import type {
	RecordDecisionError,
	RecordDraft,
	RecordHold,
} from "@/areas/workspaces/team-place/RecordTeamDecisionForm";
import type { TeamDecisionData } from "@/areas/workspaces/team-place/team-decisions";
import type { TeamMemberRef } from "@/areas/workspaces/team-place/team-place-entries";
import type { TeamDecisionListState } from "@/areas/workspaces/team-place/TeamDecisionList";
import { readRetry } from "@/components/common/panel-state";
import { isProblemType, problemIsRetryable, problemStatusOf } from "@/lib/problem-detail";
import { isNotFound } from "@/routes/_authenticated/w/$workspaceSlug/team-projects/$teamProjectId/reviews/-team-review-reads";

/** What the page knows of one problem of the review, which the decision wire does not carry. */
export interface ReviewProblemFacts {
	practiceName: string;
	/** The problem as this review states it. */
	summary: string;
}

/** The recording member as the list names them. The server sends no author once the person's account is erased. */
function recordedBy(author: TeamDecision["author"]): TeamMemberRef {
	return author === undefined
		? { you: false, former: true }
		: { displayName: author.displayName, you: author.you, former: author.former };
}

/**
 * The team's decisions about the problems of this review, one for each problem that has one. `current` maps a problem of
 * this review to the decision that the server read for it, which can have been recorded on an earlier version of the
 * work, so the record names that version and not this review's. A read that names the problem belongs to it, also when
 * the reader cannot read the decision's problem now, for example because its version was withdrawn. Such a decision has
 * no problem on the wire, so it shows the problem as this review states it and names no version. The practice's name
 * comes from the review's own observation of the problem, and the version's number from the team's reviews.
 */
export function teamDecisionRecords(
	current: ReadonlyMap<string, TeamDecision>,
	problems: ReadonlyMap<string, ReviewProblemFacts>,
	versionNumbers: ReadonlyMap<string, number>,
): TeamDecisionData[] {
	return [...problems].flatMap(([problemId, facts]): TeamDecisionData[] => {
		const decision = current.get(problemId);
		if (decision === undefined) {
			return [];
		}
		const { id, note, state, decidedAt, author, problem } = decision;
		return [
			{
				id,
				problemId,
				problemSummary: problem?.summary ?? facts.summary,
				practiceName: facts.practiceName,
				versionId: problem?.versionId,
				versionSequence: problem === undefined ? undefined : versionNumbers.get(problem.versionId),
				state,
				note,
				decidedBy: recordedBy(author),
				decidedAt,
			},
		];
	});
}

/** Whether the server refused Record because the decision changed since the member saw it. Reading again helps. */
export function isChangedSinceShown(error: unknown): boolean {
	return problemStatusOf(error) === 409 && isProblemType(error, "changed-since-shown");
}

/**
 * Why Record did not save. Another 409 means that the request met another change in progress, and sending it again
 * can succeed. A 404 never reaches the form: the page shows its not-found view.
 */
export function recordErrorOf(error: unknown): RecordDecisionError {
	if (isChangedSinceShown(error)) {
		return "SUPERSEDED";
	}
	return problemStatusOf(error) === 409 ? "BUSY" : "FAILED";
}

/** The number of each version that the team's reviews read, so a decision names the version it was recorded on. */
export function versionNumbersOf(reviews: readonly ReviewSummary[]): Map<string, number> {
	const numbers = new Map<string, number>();
	for (const { reviewedVersion } of reviews) {
		if (reviewedVersion?.kind === "SUBMITTED_VERSION") {
			numbers.set(reviewedVersion.versionId, reviewedVersion.number);
		}
	}
	return numbers;
}

/** How the scoped reads of the team's decisions stand, one for each problem of the review, and the team's own read. */
export interface DecisionReads {
	/** A read answered 404: the server will not cite its problem for this reader. */
	unavailable: boolean;
	/** The reads that failed another way. */
	failed: readonly UseQueryResult<unknown, unknown>[];
	/** The count of reads that have not answered yet. */
	loading: number;
}

/**
 * The list's state from the reads it needs. It claims "no decisions" only when every read answered and none refused:
 * a refused or failed read says nothing about the problem's decisions. One Retry reads every failed read again.
 */
export function teamDecisionListState(
	{ unavailable, failed, loading }: DecisionReads,
	records: readonly TeamDecisionData[],
): TeamDecisionListState {
	const retries = failed.map((read) => readRetry(read));
	// The list shows the first read that Retry can help, so a refused read never hides Retry from a failed one.
	const shown = failed.find((read) => problemIsRetryable(read.error)) ?? failed[0];
	const failure =
		shown === undefined
			? undefined
			: {
					error: shown.error,
					pending: retries.some(({ pending }) => pending),
					onRetry: () => {
						for (const { onRetry } of retries) {
							onRetry();
						}
					},
				};
	if (records.length === 0 && !unavailable) {
		if (failure !== undefined) {
			return { status: "error", ...failure };
		}
		if (loading > 0) {
			return { status: "loading", rows: Math.min(loading, 2) };
		}
	}
	return {
		status: "ready",
		records,
		loadingRows: Math.min(loading, 2),
		failure,
		unavailable,
	};
}

/**
 * The team's own read and the scoped read of the decisions of each problem. A decision belongs to the problem across
 * the team's versions: the server resolves the chain of this problem, also when its decision was recorded on an earlier
 * version, which a problem's own id cannot match. A read that answers 404 means that the server will not cite the
 * problem, or that the member lost the team: it says nothing about the decisions, so the team's read is checked again.
 * `holds` names each problem whose shown decision may be old, because its read runs again or failed.
 */
export function useTeamDecisionReads(
	workspaceSlug: string,
	teamProjectId: string,
	problemIds: readonly string[],
	enabled: boolean,
) {
	const queryClient = useQueryClient();
	const team = useQuery({
		...getTeamProjectOptions({ path: { workspaceSlug, teamId: teamProjectId } }),
		enabled,
	});
	const problemReads = useQueries({
		queries: problemIds.map((problemId) => ({
			...listTeamDecisionsOptions({
				path: { workspaceSlug, teamProjectId },
				query: { problemId },
			}),
			enabled,
		})),
	});
	const current = new Map<string, TeamDecision>();
	const answered = new Set<string>();
	const holds = new Map<string, Extract<RecordHold, "READING" | "READ_FAILED">>();
	const unavailable = new Set<string>();
	const failed: UseQueryResult<unknown, unknown>[] = [];
	let loading = team.isPending ? 1 : 0;
	let refusedAt = 0;
	for (const [index, read] of problemReads.entries()) {
		const problemId = problemIds[index];
		if (problemId === undefined) {
			continue;
		}
		if (read.isError && isNotFound(read.error)) {
			unavailable.add(problemId);
			refusedAt = Math.max(refusedAt, read.errorUpdatedAt);
			continue;
		}
		if (read.isError) {
			failed.push(read);
		}
		// A read that failed in the background keeps the answer it had, so the decision stays on the page.
		if (read.data === undefined) {
			loading += read.isPending ? 1 : 0;
			continue;
		}
		answered.add(problemId);
		// The decision that the page shows may be an old one while its read runs or after it failed, so a Record that
		// names it as the one to replace can meet a 409 again.
		if (read.isFetching) {
			holds.set(problemId, "READING");
		} else if (read.isError) {
			holds.set(problemId, "READ_FAILED");
		}
		const [decision] = read.data;
		if (decision !== undefined) {
			current.set(problemId, decision);
		}
	}
	if (team.isError && !isNotFound(team.error)) {
		failed.push(team);
	}
	useEffect(() => {
		if (refusedAt > 0) {
			void queryClient.invalidateQueries({
				queryKey: getTeamProjectQueryKey({ path: { workspaceSlug, teamId: teamProjectId } }),
			});
		}
	}, [refusedAt, queryClient, workspaceSlug, teamProjectId]);
	return { team, current, answered, holds, unavailable, reads: { failed, loading } };
}

/** A Record with the review that it was sent from: its answer belongs to that review and to the problem that it names. */
export type RecordRequest = Pick<RecordTeamDecisionData, "path" | "body"> & { reviewId: string };

const draftKey = (onReview: string, problemId: string) => `${onReview}/${problemId}`;

/**
 * What the member typed in each open form, by review and problem, and the Record request. The page holds the drafts,
 * so no read, failed or running again, and no refused Record clears one. A form is open exactly while its problem has a
 * draft. A recorded decision closes only the form of the problem and the review that it was sent for. One Record runs
 * at a time, and what it answered shows only on the review and the problem that it names.
 */
export function useRecordDecision(workspaceSlug: string, teamProjectId: string, reviewId: string) {
	const queryClient = useQueryClient();
	const [drafts, setDrafts] = useState<ReadonlyMap<string, RecordDraft>>(() => new Map());
	const setDraftOn = (onReview: string, problemId: string, draft: RecordDraft | undefined) =>
		setDrafts((all) => {
			const next = new Map(all);
			if (draft === undefined) {
				next.delete(draftKey(onReview, problemId));
			} else {
				next.set(draftKey(onReview, problemId), draft);
			}
			return next;
		});
	// Set before a request starts and cleared when it settles, after the reload of the list. Two activations that run
	// before the pending render would both start a request, and the second one would meet the first one's change.
	const sending = useRef(false);
	const record = useMutation<RecordTeamDecisionResponse, RecordTeamDecisionError, RecordRequest>({
		// The request ignores `reviewId`: it only travels with the variables.
		...recordTeamDecisionMutation(),
		onSettled: async (_decision, error) => {
			// The page shows its not-found view at once, so no read of the list delays it.
			if (!isNotFound(error)) {
				// The mutation settles after the list has been read again, so an error shows beside the decision it
				// names, and each form replaces the decision that the page shows now.
				await queryClient.invalidateQueries({
					queryKey: listTeamDecisionsQueryKey({ path: { workspaceSlug, teamProjectId } }),
				});
			}
			sending.current = false;
		},
		onSuccess: (_decision, { reviewId: sentFrom, body }) =>
			setDraftOn(sentFrom, body.problemId, undefined),
	});
	// The variables outlive the request, so a result still names the problem that it was sent for.
	const sentFor =
		record.variables?.reviewId === reviewId ? record.variables.body.problemId : undefined;
	return {
		draftOf: (problemId: string) => drafts.get(draftKey(reviewId, problemId)),
		setDraft: (problemId: string, draft: RecordDraft | undefined) =>
			setDraftOn(reviewId, problemId, draft),
		send: (body: RecordTeamDecisionData["body"]) => {
			if (sending.current) {
				return;
			}
			sending.current = true;
			record.mutate({ reviewId, path: { workspaceSlug, teamProjectId }, body });
		},
		/** A Record is in flight, for any problem. */
		busy: record.isPending,
		/** The problem of this review that the last Record named. Nothing for a Record sent from another review. */
		sentFor,
		error: record.isError && sentFor !== undefined ? recordErrorOf(record.error) : undefined,
		/** The last Record answered 404, and this review sent it. */
		refused: record.isError && sentFor !== undefined && isNotFound(record.error),
		reset: record.reset,
	};
}
