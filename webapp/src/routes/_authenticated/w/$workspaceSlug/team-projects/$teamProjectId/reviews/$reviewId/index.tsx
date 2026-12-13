import { useInfiniteQuery, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute, Link, useLocation } from "@tanstack/react-router";
import { useEffect, useState } from "react";

import {
	compareTeamReviewOptions,
	getTeamProjectOptions,
	getTeamReviewOptions,
	listTeamDecisionsOptions,
	listTeamDecisionsQueryKey,
	listTeamReviewResultsInfiniteOptions,
	recordTeamDecisionMutation,
} from "@/api/@tanstack/react-query.gen";
import type { TeamDecisionState } from "@/api/types.gen";
import { PageError } from "@/components/common/PageError";
import { panelState } from "@/components/common/panel-state";
import { ProblemDecisionAction } from "@/components/team-place/ProblemDecisionAction";
import {
	ProjectReviewPage,
	type ProjectObservationsState,
	type ProjectReviewState,
} from "@/components/team-place/ProjectReviewPage";
import { RecordTeamDecisionForm } from "@/components/team-place/RecordTeamDecisionForm";
import { TeamDecisionList } from "@/components/team-place/TeamDecisionList";
import { pageHead } from "@/lib/page-title";
import { problemStatusOf } from "@/lib/problem-detail";
import { loadedPages, nextCursorOf } from "@/runtime/tanstack-query/list-pages";
import { useEveryPage } from "@/runtime/tanstack-query/use-every-page";

import {
	recordErrorOf,
	type ReviewProblemFacts,
	teamDecisionListState,
	teamDecisionRecords,
	versionNumbersOf,
} from "@/routes/_authenticated/w/$workspaceSlug/team-projects/$teamProjectId/reviews/-team-decision-reads";
import {
	isNotFound,
	isUuid,
	projectComparison,
	projectObservation,
	teamReviewListState,
	TEAM_REVIEW_PAGE_SIZE,
	teamThread,
	useTeamMentorGate,
	useTeamReviewHistory,
} from "@/routes/_authenticated/w/$workspaceSlug/team-projects/$teamProjectId/reviews/-team-review-reads";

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

	const queryClient = useQueryClient();
	const decisionsPath = { workspaceSlug, teamProjectId };
	const decisions = useQuery({
		...listTeamDecisionsOptions({ path: decisionsPath }),
		enabled: shown,
	});
	const team = useQuery({
		...getTeamProjectOptions({ path: { workspaceSlug, teamId: teamProjectId } }),
		enabled: shown,
	});
	// The problem whose form is open, and what its member typed, which a refused Record leaves in the form.
	const [recording, setRecording] = useState<string>();
	const [kept, setKept] = useState<{ problemId: string; state: TeamDecisionState; note: string }>();
	const record = useMutation({
		...recordTeamDecisionMutation(),
		// A refused Record means the decision changed, so every answer reads the list again.
		onSettled: async () => {
			await queryClient.invalidateQueries({
				queryKey: listTeamDecisionsQueryKey({ path: decisionsPath }),
			});
		},
		onSuccess: () => {
			setRecording(undefined);
			setKept(undefined);
		},
	});

	const refused =
		(history.status === "error" && isNotFound(history.error)) ||
		[detail, results, decisions, team, record].some(
			(query) => query.isError && isNotFound(query.error),
		);
	const unnamed = detail.data !== undefined && (!ofThisTeam || thread === undefined);
	const observations: ProjectObservationsState =
		results.isError && problemStatusOf(results.error) === 410
			? { status: "gone" }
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
	const hasObservationAnchors = shown && !refused && observations.status === "ready";
	useEffect(() => {
		// The router's first scroll can run before the observation's page arrives.
		if (hasObservationAnchors && hash.startsWith("observation-")) {
			document.getElementById(hash)?.scrollIntoView();
		}
	}, [hasObservationAnchors, hash]);

	const problemFacts = new Map<string, ReviewProblemFacts>();
	if (observations.status === "ready") {
		for (const { practiceName, problems } of observations.observations) {
			for (const { id } of problems) {
				problemFacts.set(id, { practiceName });
			}
		}
	}
	const currentDecisions = new Map(
		(decisions.data ?? []).flatMap((decision) =>
			decision.problem === undefined ? [] : [[decision.problem.problemId, decision] as const],
		),
	);
	const decisionsState = teamDecisionListState([decisions, team], () =>
		teamDecisionRecords(
			decisions.data ?? [],
			problemFacts,
			versionNumbersOf([
				...(history.status === "ready" ? history.reviews : []),
				...(detail.data === undefined ? [] : [detail.data]),
			]),
		),
	);
	// A form needs the decisions as they stand and the team's name, so none shows while either read is out.
	const teamName = decisionsState.status === "ready" ? team.data?.name : undefined;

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
							const current = currentDecisions.get(problem.id);
							const mine = kept?.problemId === problem.id ? kept : undefined;
							return (
								<ProblemDecisionAction
									hasDecision={current !== undefined}
									open={recording === problem.id}
									onOpenChange={(open) => {
										setRecording(open ? problem.id : undefined);
										setKept(undefined);
										record.reset();
									}}
								>
									<RecordTeamDecisionForm
										// A decision that arrives while the form is open starts a form that records against it.
										key={`${problem.id}:${current?.id ?? "none"}`}
										problemSummary={problem.summary}
										teamName={teamName}
										currentState={mine?.state ?? current?.state}
										currentRecordId={current?.id}
										initialNote={mine?.note}
										pending={record.isPending}
										recordError={
											record.isError && recording === problem.id
												? recordErrorOf(record.error)
												: undefined
										}
										onRecord={({ state: chosen, note, supersedesId }) => {
											setKept({ problemId: problem.id, state: chosen, note });
											record.mutate({
												path: decisionsPath,
												body: {
													problemId: problem.id,
													state: chosen,
													note,
													supersedes: supersedesId,
												},
											});
										}}
									/>
								</ProblemDecisionAction>
							);
						}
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
