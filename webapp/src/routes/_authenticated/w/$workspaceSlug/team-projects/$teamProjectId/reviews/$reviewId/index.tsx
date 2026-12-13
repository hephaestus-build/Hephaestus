import {
	useInfiniteQuery,
	useMutation,
	useQueries,
	useQuery,
	useQueryClient,
} from "@tanstack/react-query";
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
import type { TeamDecision, TeamDecisionState } from "@/api/types.gen";
import { PageError } from "@/components/common/PageError";
import { panelState } from "@/components/common/panel-state";
import { LazyRecordTeamDecisionForm } from "@/components/team-place/LazyRecordTeamDecisionForm";
import { ProblemDecisionAction } from "@/components/team-place/ProblemDecisionAction";
import {
	ProjectReviewPage,
	type ProjectObservationsState,
	type ProjectReviewState,
} from "@/components/team-place/ProjectReviewPage";
import { TeamDecisionList } from "@/components/team-place/TeamDecisionList";
import { pageHead } from "@/lib/page-title";
import { problemStatusOf } from "@/lib/problem-detail";
import { loadedPages, nextCursorOf } from "@/runtime/tanstack-query/list-pages";
import { useEveryPage } from "@/runtime/tanstack-query/use-every-page";

import {
	isChangedSinceShown,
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
	const team = useQuery({
		...getTeamProjectOptions({ path: { workspaceSlug, teamId: teamProjectId } }),
		enabled: shown,
	});
	// The problem whose form is open and the decision its member saw, and what they typed, which a refused Record
	// leaves in the form.
	const [recording, setRecording] = useState<{ problemId: string; seenId?: string }>();
	const [kept, setKept] = useState<{ problemId: string; state: TeamDecisionState; note: string }>();
	const record = useMutation({
		...recordTeamDecisionMutation(),
		onSettled: async (_decision, error, { body }) => {
			// The page shows its not-found view at once, so no read of the list delays it.
			if (isNotFound(error)) {
				return;
			}
			// The mutation settles after the list has been read again, so an error shows beside the decision it names.
			await queryClient.invalidateQueries({
				queryKey: listTeamDecisionsQueryKey({ path: decisionsPath }),
			});
			if (isChangedSinceShown(error)) {
				// The member sees the new decision now, so their next Record names it.
				const [seen] =
					queryClient.getQueryData(
						listTeamDecisionsOptions({ path: decisionsPath, query: { problemId: body.problemId } })
							.queryKey,
					) ?? [];
				setRecording((open) =>
					open?.problemId === body.problemId ? { ...open, seenId: seen?.id } : open,
				);
			}
		},
		onSuccess: () => {
			setRecording(undefined);
			setKept(undefined);
		},
	});

	const refused =
		(history.status === "error" && isNotFound(history.error)) ||
		[detail, results, team, record].some((query) => query.isError && isNotFound(query.error));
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
	const observationsReady = shown && observations.status === "ready";
	// A decision belongs to the problem across the team's versions: the server resolves the chain of this problem,
	// also when its decision was recorded on an earlier version, which a problem's own id cannot match. Thus each
	// problem of the review reads its own current decision.
	const problemIds =
		observations.status === "ready"
			? [
					...new Set(
						observations.observations.flatMap(({ problems }) => problems.map(({ id }) => id)),
					),
				]
			: [];
	const problemReads = useQueries({
		queries: problemIds.map((problemId) => ({
			...listTeamDecisionsOptions({ path: decisionsPath, query: { problemId } }),
			enabled: observationsReady,
		})),
	});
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
	// A problem's current decision, as the server resolved it for this problem. A problem that the server will not
	// cite answers 404, so it has no decision here and no form.
	const currentDecisions = new Map<string, TeamDecision>();
	const unavailable = new Set<string>();
	const decisionReads = problemReads.flatMap((read, index) => {
		const problemId = problemIds[index];
		if (problemId === undefined) {
			return [];
		}
		if (read.isError && isNotFound(read.error)) {
			unavailable.add(problemId);
			return [];
		}
		const [decision] = read.data ?? [];
		if (decision !== undefined) {
			currentDecisions.set(problemId, decision);
		}
		return [read];
	});
	const decisionsState = teamDecisionListState([...decisionReads, team], () =>
		teamDecisionRecords(
			currentDecisions,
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
							if (unavailable.has(problem.id)) {
								return null;
							}
							const current = currentDecisions.get(problem.id);
							const mine = kept?.problemId === problem.id ? kept : undefined;
							const open = recording?.problemId === problem.id ? recording : undefined;
							return (
								<ProblemDecisionAction
									hasDecision={current !== undefined}
									open={open !== undefined}
									onOpenChange={(opened) => {
										setRecording(
											opened ? { problemId: problem.id, seenId: current?.id } : undefined,
										);
										setKept(undefined);
										record.reset();
									}}
								>
									<LazyRecordTeamDecisionForm
										// Only a refused Record that read a newer decision starts a form that records against it.
										// A decision that arrives otherwise leaves the form, and the note typed in it, as it is.
										key={`${problem.id}:${open?.seenId ?? "none"}`}
										problemSummary={problem.summary}
										teamName={teamName}
										currentState={mine?.state ?? current?.state}
										currentRecordId={open?.seenId}
										initialNote={mine?.note}
										pending={record.isPending}
										recordError={
											record.isError && open !== undefined ? recordErrorOf(record.error) : undefined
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
