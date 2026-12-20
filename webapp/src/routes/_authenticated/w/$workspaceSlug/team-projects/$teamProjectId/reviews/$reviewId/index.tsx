import { useInfiniteQuery, useQuery } from "@tanstack/react-query";
import { createFileRoute, Link, useLocation } from "@tanstack/react-router";
import { useEffect } from "react";

import {
	compareTeamReviewOptions,
	getTeamReviewOptions,
	listTeamReviewResultsInfiniteOptions,
} from "@/api/@tanstack/react-query.gen";
import type { ReviewDetail } from "@/api/types.gen";
import { LazyRecordTeamDecisionForm } from "@/areas/workspaces/team-place/LazyRecordTeamDecisionForm";
import { ProblemDecisionAction } from "@/areas/workspaces/team-place/ProblemDecisionAction";
import { ProblemDecisionUnavailable } from "@/areas/workspaces/team-place/ProblemDecisionUnavailable";
import {
	problemAnchorId,
	type ProjectDiscussionState,
	ProjectReviewPage,
	type ProjectReviewPageProps,
	type ProjectObservationsState,
	type ProjectReviewState,
	REVIEW_HEADING_ID,
} from "@/areas/workspaces/team-place/ProjectReviewPage";
import { capturedElementKey } from "@/areas/workspaces/team-place/team-place-entries";
import { TeamDecisionList } from "@/areas/workspaces/team-place/TeamDecisionList";
import { WithdrawTeamVersion } from "@/areas/workspaces/team-place/WithdrawTeamVersion";
import { PageError } from "@/components/common/PageError";
import { panelState } from "@/components/common/panel-state";
import { pageHead } from "@/lib/page-title";
import { problemStatusOf } from "@/lib/problem-detail";
import { loadedPages, nextCursorOf } from "@/runtime/tanstack-query/list-pages";
import { useEveryPage } from "@/runtime/tanstack-query/use-every-page";

import {
	type ReviewProblemFacts,
	teamDecisionListState,
	teamDecisionRecords,
	useRecordDecision,
	useTeamDecisionReads,
	versionNumbersOf,
} from "@/routes/_authenticated/w/$workspaceSlug/team-projects/$teamProjectId/reviews/-team-decision-reads";
import {
	AskTeamQuestion,
	OwnQuestionAction,
	useTakeBackTeamQuestion,
} from "@/routes/_authenticated/w/$workspaceSlug/team-projects/$teamProjectId/reviews/-team-questions";
import {
	isNotFound,
	isUuid,
	projectComparison,
	projectObservation,
	teamReviewListState,
	TEAM_REVIEW_PAGE_SIZE,
	teamThread,
	useTeamDiscussion,
	useTeamMentorGate,
	useTeamReviewHistory,
} from "@/routes/_authenticated/w/$workspaceSlug/team-projects/$teamProjectId/reviews/-team-review-reads";
import { useWithdrawVersion } from "@/routes/_authenticated/w/$workspaceSlug/team-projects/$teamProjectId/reviews/-withdraw-version";

export const Route = createFileRoute(
	"/_authenticated/w/$workspaceSlug/team-projects/$teamProjectId/reviews/$reviewId/",
)({
	head: pageHead("Project review"),
	component: ProjectReviewRoute,
});

function ProjectReviewRoute() {
	const params = Route.useParams();
	const { workspaceSlug, teamProjectId, reviewId } = params;
	const hash = useLocation({ select: (location) => location.hash });
	const gate = useTeamMentorGate(workspaceSlug);
	const valid = isUuid(teamProjectId) && isUuid(reviewId);
	const enabled = valid && gate.status === "on";
	const path = { workspaceSlug, reviewId };
	const history = useTeamReviewHistory(workspaceSlug, teamProjectId, enabled);
	const detail = useQuery({ ...getTeamReviewOptions({ path }), enabled });
	const thread = detail.data === undefined ? undefined : teamThread(detail.data);
	// The review read is not scoped to the team project, so the address must name the review's own team.
	const ofThisTeam = detail.data?.audience.teamProjectId === teamProjectId.toLowerCase();
	const shown = enabled && ofThisTeam && thread?.contentState === "SHOWN";
	const results = useInfiniteQuery({
		...listTeamReviewResultsInfiniteOptions({ path, query: { size: TEAM_REVIEW_PAGE_SIZE } }),
		enabled: shown,
		initialPageParam: { path, query: { cursor: undefined } },
		getNextPageParam: nextCursorOf,
	});
	const { hasNextPage, isFetching, isError, fetchNextPage } = results;
	useEveryPage({ hasNextPage: shown && hasNextPage, isFetching, isError, fetchNextPage });
	const comparison = useQuery({ ...compareTeamReviewOptions({ path }), enabled: shown });
	// The server answers 404 once the reviewed version has ended, so an unavailable review reads no discussion.
	const {
		discussion,
		fetching: discussionFetching,
		open: discussionOpen,
	} = useTeamDiscussion(workspaceSlug, reviewId, shown);

	const record = useRecordDecision(workspaceSlug, teamProjectId, reviewId);
	const withdrawal = useWithdrawVersion(workspaceSlug, teamProjectId, reviewId);
	const takeBack = useTakeBackTeamQuestion(workspaceSlug, reviewId);
	const unnamed = detail.data !== undefined && (!ofThisTeam || thread === undefined);
	// The version ended: the discussion read answers 404 for it too, and the page then shows not found. A refetch keeps
	// the cached messages, so the read's own state decides: until it settles, both panels stay loading, and
	// "Evidence no longer available" never shows beside a discussion that the page is about to replace.
	const evidenceGone = results.isError && problemStatusOf(results.error) === 410;
	const settling = evidenceGone && discussionFetching;
	const observations: ProjectObservationsState = evidenceGone
		? { status: settling ? "loading" : "gone" }
		: panelState(results, (data): ProjectObservationsState =>
				hasNextPage
					? { status: "loading" }
					: {
							status: "ready",
							observations: loadedPages(data).flatMap((page) =>
								page.content.map(projectObservation),
							),
						},
			);
	const observationsReady = shown && observations.status === "ready";
	const problemIds =
		observations.status === "ready"
			? [
					...new Set(
						observations.observations.flatMap(({ problems }) => problems.map(({ id }) => id)),
					),
				]
			: [];
	const {
		team,
		current: currentDecisions,
		answered,
		holds,
		unavailable,
		reads,
	} = useTeamDecisionReads(workspaceSlug, teamProjectId, problemIds, observationsReady);
	const refused =
		[record, withdrawal].some((request) => request.refused) ||
		(history.status === "error" && isNotFound(history.error)) ||
		[detail, results, team].some((query) => query.isError && isNotFound(query.error)) ||
		// A disabled query keeps its last error, so a review that has become unavailable ignores an old 404.
		(shown && discussion.status === "error" && isNotFound(discussion.error));
	const hasObservationAnchors = shown && !refused && observations.status === "ready";
	useEffect(() => {
		// The router's first scroll can run before the observation's page arrives.
		if (hasObservationAnchors && hash.startsWith("observation-")) {
			document.getElementById(hash)?.scrollIntoView();
		}
	}, [hasObservationAnchors, hash]);

	const choiceProblemIds = choiceProblemIdsOf(discussion);

	const problemFacts = new Map<string, ReviewProblemFacts>();
	if (observations.status === "ready") {
		for (const { practiceName, problems } of observations.observations) {
			for (const { id, summary } of problems) {
				problemFacts.set(id, { practiceName, summary });
			}
		}
	}
	const decisionsState = teamDecisionListState(
		{ ...reads, unavailable: unavailable.size > 0 },
		teamDecisionRecords(
			currentDecisions,
			problemFacts,
			versionNumbersOf([
				...(history.status === "ready" ? history.reviews : []),
				...(detail.data === undefined ? [] : [detail.data]),
			]),
		),
	);
	// A form names the team that reads the record.
	const teamName = team.data?.name;
	// A problem's form can open once the read of its decisions has answered. That read answers only for a problem that
	// the review lists and the server shows, so this one test also covers a problem that is not listed or not shown.
	// The problem's own button and the choice on that problem share it.
	const formReady = (problemId: string) => answered.has(problemId);
	// A form opens from its problem's button or from the choice that Hephaestus offers on that problem. Either way it
	// starts on the decision that the page shows, with no note: only the member writes one.
	const openForm = (problemId: string) => {
		record.setDraft(problemId, {
			state: currentDecisions.get(problemId)?.state ?? "OPEN",
			note: "",
		});
		if (record.sentFor === problemId && !record.busy) {
			record.reset();
		}
	};

	if (!valid || gate.status === "off" || refused || unnamed) {
		return <PageError cause="not-found" />;
	}
	if (gate.status === "error") {
		return <PageError cause="failed" onRetry={gate.onRetry} />;
	}

	const state: ProjectReviewState =
		thread === undefined
			? panelState(detail, () => ({ status: "loading" as const }))
			: {
					status: "ready",
					review: thread,
					observations,
					discussion: settling ? { status: "loading" } : discussion,
					coverageLink: (
						<Link
							to="/w/$workspaceSlug/team-projects/$teamProjectId/reviews/$reviewId/coverage"
							params={params}
						/>
					),
					comparison: projectComparison(comparison),
				};

	return (
		<ProjectReviewPage
			state={state}
			decisions={
				observations.status === "ready" ? <TeamDecisionList state={decisionsState} /> : undefined
			}
			problemDecision={
				teamName === undefined
					? undefined
					: (problem) => {
							if (unavailable.has(problem.id)) {
								return <ProblemDecisionUnavailable />;
							}
							// A form replaces the decision that the page shows, so it waits for the problem's own read.
							if (!formReady(problem.id)) {
								return null;
							}
							const current = currentDecisions.get(problem.id);
							const draft = record.draftOf(problem.id);
							const recording = record.sentFor === problem.id;
							return (
								<ProblemDecisionAction
									hasDecision={current !== undefined}
									open={draft !== undefined}
									onOpenChange={(opened) => {
										if (opened) {
											openForm(problem.id);
										} else {
											record.setDraft(problem.id, undefined);
											if (recording && !record.busy) {
												record.reset();
											}
										}
									}}
								>
									{draft !== undefined && (
										<LazyRecordTeamDecisionForm
											problemSummary={problem.summary}
											// The answer leaves the team a choice, so the note offers the prompt and the template.
											prompt={choiceProblemIds.has(problem.id)}
											teamName={teamName}
											draft={draft}
											onDraftChange={(next) => record.setDraft(problem.id, next)}
											// Whenever the decision that the page shows changes, Record names the new one.
											replaces={
												current === undefined
													? undefined
													: { id: current.id, decidedAt: current.decidedAt }
											}
											pending={record.busy && recording}
											// One Record runs at a time. A Record names the decision that the page shows, so it waits
											// for a read that runs again or failed.
											hold={record.busy && !recording ? "ANOTHER_RECORD" : holds.get(problem.id)}
											recordError={recording ? record.error : undefined}
											onRecord={({ state: chosen, note, supersedesId }) =>
												record.send({
													problemId: problem.id,
													state: chosen,
													note,
													supersedes: supersedesId,
												})
											}
										/>
									)}
								</ProblemDecisionAction>
							);
						}
			}
			choiceAction={choiceActionFor({
				enabled: teamName !== undefined,
				formReady,
				hasDraft: (problemId) => record.draftOf(problemId) !== undefined,
				openForm,
			})}
			anchorLink={(anchor) => (
				<Link
					to="/w/$workspaceSlug/team-projects/$teamProjectId/versions/$versionId"
					params={{ workspaceSlug, teamProjectId, versionId: anchor.versionId }}
					search={{ element: capturedElementKey(anchor) }}
					// The version page scrolls to the cited place.
					resetScroll={false}
				/>
			)}
			withdraw={
				<WithdrawReviewedVersion key={reviewId} review={detail.data} withdrawal={withdrawal} />
			}
			askQuestion={
				<AskTeamQuestion
					key={reviewId}
					workspaceSlug={workspaceSlug}
					reviewId={reviewId}
					open={discussionOpen}
				/>
			}
			memberMessageAction={(message) => <OwnQuestionAction message={message} takeBack={takeBack} />}
			versionsLink={
				<Link
					to="/w/$workspaceSlug/team-projects/$teamProjectId"
					params={{ workspaceSlug, teamProjectId }}
				/>
			}
			reviews={teamReviewListState(history)}
			reviewLink={(review) => (
				<Link
					to="/w/$workspaceSlug/team-projects/$teamProjectId/reviews/$reviewId"
					params={{ workspaceSlug, teamProjectId, reviewId: review.reviewId }}
				/>
			)}
		/>
	);
}

/**
 * What a member does about a choice: opens the form of its problem, or nothing while the page has no form for it. An
 * open form keeps the member's words, and focus moves to the problem, where its form is.
 */
function choiceActionFor({
	enabled,
	formReady,
	hasDraft,
	openForm,
}: {
	enabled: boolean;
	formReady: (problemId: string) => boolean;
	hasDraft: (problemId: string) => boolean;
	openForm: (problemId: string) => void;
}): ProjectReviewPageProps["choiceAction"] {
	if (!enabled) {
		return undefined;
	}
	return ({ problemId }) =>
		formReady(problemId)
			? () => {
					if (!hasDraft(problemId)) {
						openForm(problemId);
					}
					document.getElementById(problemAnchorId(problemId))?.focus();
				}
			: undefined;
}

/** The problems that a composed message of Hephaestus offers the team a choice on. */
function choiceProblemIdsOf(discussion: ProjectDiscussionState): ReadonlySet<string> {
	const ids = new Set<string>();
	if (discussion.status === "ready") {
		for (const entry of discussion.entries) {
			if (entry.kind === "MENTOR" && entry.message.choicePoint !== undefined) {
				ids.add(entry.message.choicePoint.problemId);
			}
		}
	}
	return ids;
}

function WithdrawReviewedVersion({
	review,
	withdrawal,
}: {
	review: ReviewDetail | undefined;
	withdrawal: ReturnType<typeof useWithdrawVersion>;
}) {
	const version = review?.reviewedVersion;
	// The page names only reviews of a submitted version, so it always has one here.
	if (version?.kind !== "SUBMITTED_VERSION") {
		return null;
	}
	return (
		<WithdrawTeamVersion
			versionNumber={version.number}
			pending={withdrawal.pending}
			error={withdrawal.error}
			onWithdraw={() => withdrawal.send(version.versionId)}
			headingId={REVIEW_HEADING_ID}
		/>
	);
}
