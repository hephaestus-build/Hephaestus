import type { UseQueryResult } from "@tanstack/react-query";

import type { ReviewSummary, TeamDecision, TeamProjectView } from "@/api/types.gen";
import { readRetry } from "@/components/common/panel-state";
import type { RecordDecisionError } from "@/components/team-place/RecordTeamDecisionForm";
import type { TeamDecisionData } from "@/components/team-place/team-decisions";
import type { TeamMemberRef } from "@/components/team-place/team-place-entries";
import type { TeamDecisionListState } from "@/components/team-place/TeamDecisionList";
import { problemStatusOf } from "@/lib/problem-detail";

/** What the page knows of one problem of the review, which the decision wire does not carry. */
export interface ReviewProblemFacts {
	practiceName: string;
}

/** The recording member as the list names them. The server sends no author once the person's account is erased. */
function recordedBy(author: TeamDecision["author"]): TeamMemberRef {
	return author === undefined
		? { you: false, former: true }
		: { displayName: author.displayName, you: author.you, former: author.former };
}

/**
 * The team's decisions about the problems of this review. A decision whose problem the reader cannot read has no
 * problem on the wire, so no review can place it, and it is not listed here. The practice's name comes from the
 * review's own observation of the problem, and the version's number from the team's reviews.
 */
export function teamDecisionRecords(
	decisions: readonly TeamDecision[],
	problems: ReadonlyMap<string, ReviewProblemFacts>,
	versionNumbers: ReadonlyMap<string, number>,
): TeamDecisionData[] {
	return decisions.flatMap(
		({ id, note, state, decidedAt, author, problem }): TeamDecisionData[] => {
			const facts = problem === undefined ? undefined : problems.get(problem.problemId);
			return problem === undefined || facts === undefined
				? []
				: [
						{
							id,
							problemId: problem.problemId,
							problemSummary: problem.summary,
							practiceName: facts.practiceName,
							versionId: problem.versionId,
							versionSequence: versionNumbers.get(problem.versionId),
							state,
							note,
							decidedBy: recordedBy(author),
							decidedAt,
						},
					];
		},
	);
}

/** Why Record did not save. A 409 means the decision changed, and the page has read it again. */
export function recordErrorOf(error: unknown): RecordDecisionError {
	return problemStatusOf(error) === 409 ? "SUPERSEDED" : "FAILED";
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

/** The list's state from the two reads it needs: the decisions, and the team's name for the form beside them. */
export function teamDecisionListState(
	reads: readonly [
		UseQueryResult<TeamDecision[], unknown>,
		UseQueryResult<TeamProjectView, unknown>,
	],
	records: () => TeamDecisionData[],
): TeamDecisionListState {
	const failed = reads.find((read) => read.isError);
	if (failed !== undefined) {
		return { status: "error", error: failed.error, ...readRetry(failed) };
	}
	return reads.some((read) => read.isPending)
		? { status: "loading", rows: 2 }
		: { status: "ready", records: records() };
}
