import { useQueries, useQuery } from "@tanstack/react-query";
import { createFileRoute, Link, useLocation, useNavigate } from "@tanstack/react-router";
import { ArrowRight, MessagesSquare } from "lucide-react";
import { lazy, Suspense, useRef, useState } from "react";
import { z } from "zod";

import {
	getMemberOnboardingOptions,
	getOwnPracticeProfileOverviewOptions,
	getOwnPracticeStandingsOptions,
	listOwnResultsOptions,
	listMyHomePlansOptions,
} from "@/api/@tanstack/react-query.gen";
import type { HomeFeedback, HomePlan, ProfileReviewRef, WorkspaceListItem } from "@/api/types.gen";
import { HomePage, HomeComparison } from "@/areas/mentor/home/HomePage";
import { homeFeedbackOptions } from "@/areas/mentor/hooks/home-feedback-options";
import { LatestReviewChip } from "@/areas/reviews/practice-profile/PracticeProfilePageHeader";
import { countPracticeStandings } from "@/areas/reviews/vocabulary/standing-counts";
import { StandingSummaryBox } from "@/areas/reviews/vocabulary/StandingSummaryBox";
import { useGetStartedHidden } from "@/areas/workspaces/hooks/use-get-started-hidden";
import { useGetStartedState } from "@/areas/workspaces/hooks/use-get-started-state";
import {
	getStartedDone,
	GetStartedList,
	getStartedProgress,
} from "@/areas/workspaces/onboarding/GetStarted";
import { detailSearch } from "@/components/patterns/details/drawer/detail-stack";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import {
	ALL_PRACTICE_GROUPS_LEVEL,
	practiceLevel,
	reviewLevel,
} from "@/components/practice-vocabulary/practice-profile-address";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";
import { useActiveWorkspaceSlug } from "@/hooks/use-active-workspace";
import { useIsMobile } from "@/hooks/use-mobile";
import { useNow } from "@/hooks/use-now";
import { conversationNotice } from "@/lib/conversation-availability";
import { formatShortDay } from "@/lib/dates";
import { pageHead } from "@/lib/page-title";
import { readRetry } from "@/lib/panel-state";
import { problemIsRetryable } from "@/lib/problem-detail";
import { HomeFeedbackList, observationSearch } from "@/routes/-HomeFeedbackList";

import { HomeGoal } from "@/routes/-HomeGoal";
import { HomePlanSteps } from "@/routes/-HomePlanSteps";
import { NoWorkspaceContainer } from "@/routes/-NoWorkspaceContainer";
import { useAuth } from "@/runtime/auth/AuthContext";

export const Route = createFileRoute("/_authenticated/home/")({
	head: pageHead("Home"),
	validateSearch: z.object({ feedback: z.uuid().optional().catch(undefined) }),
	component: HomeRoute,
});

const GlobalConversationPanel = lazy(async () => import("@/routes/-GlobalConversationPanel"));

const NO_PLANS: HomePlan[] = [];
const NO_FEEDBACK: HomeFeedback[] = [];

function unavailableNames(...groups: readonly (readonly { name: string }[])[]) {
	return [...new Set(groups.flatMap((rows) => rows.map(({ name }) => name)))];
}

function HomeRoute() {
	const { workspaces, isLoading, error } = useActiveWorkspaceSlug();
	const { isAppAdmin } = useAuth();
	if (isLoading) {
		return <HomePage empty={<Skeleton className="h-28 w-full" />} />;
	}
	if (workspaces.length === 0 && error === null) {
		return (
			<HomePage
				goal={<HomeGoal />}
				empty={
					<NoWorkspaceContainer
						headingLevel={2}
						secondaryAction={
							isAppAdmin ? (
								<InlineLink tone="action" render={<Link to="/admin" />}>
									Instance administration <ArrowRight className="size-3.5" aria-hidden />
								</InlineLink>
							) : undefined
						}
					/>
				}
			/>
		);
	}
	return <WorkspaceHomeRoute active={workspaces.filter(({ status }) => status === "ACTIVE")} />;
}

function WorkspaceHomeRoute({ active }: { active: WorkspaceListItem[] }) {
	const { feedback: selected } = Route.useSearch();
	const navigate = useNavigate({ from: Route.fullPath });
	const href = useLocation({ select: (location) => location.href });
	const showWorkspace = active.length > 1;
	const [closed, setClosed] = useState(false);
	const [discussion, setDiscussion] = useState<{ workspace: string; label: string; id: string }>();
	const returnFocus = useRef<HTMLElement>(null);
	const mobile = useIsMobile();

	const {
		feedbackRead,
		plans,
		planRows,
		five,
		hasMoreNew,
		plansFirst,
		current,
		failures,
		last,
		attempts,
		reviewFailures,
		quiet,
		comparison,
		showCards,
		showPlans,
		showHistory,
	} = useHomeContent(active, selected, closed);
	const select = (id: string | undefined) => {
		setClosed(id === undefined);
		void navigate({
			search: (previous) => ({ ...previous, feedback: id }),
			replace: true,
			resetScroll: false,
		});
	};
	const discuss = (row: HomeFeedback, label: string) => {
		const workspace = row.workspace.slug;
		const { id } = row.feedback;
		if (mobile) {
			void navigate({
				to: "/w/$workspaceSlug/conversation",
				params: { workspaceSlug: workspace },
				state: { feedbackDiscussion: { label, id, returnTo: href } },
			});
		} else {
			returnFocus.current =
				document.activeElement instanceof HTMLElement ? document.activeElement : null;
			setDiscussion({ workspace, label, id });
		}
	};
	return (
		<>
			<HomePage
				plansFirst={plansFirst}
				ask={<AskInWorkspace active={active} quiet={quiet} />}
				feedbackLink={
					<InlineLink tone="action" size="sm" render={<Link to="/home/feedback" />}>
						{hasMoreNew ? "See more new feedback" : "All feedback"}
						<ArrowRight className="size-3.5" aria-hidden />
					</InlineLink>
				}
				plansLink={
					<InlineLink tone="action" size="sm" render={<Link to="/home/plans" />}>
						All plans <ArrowRight className="size-3.5" aria-hidden />
					</InlineLink>
				}
				feedback={
					showCards && (
						<>
							{feedbackRead.isPending && <Skeleton className="h-28 w-full" />}
							{feedbackRead.isError && (
								<QueryErrorAlert
									title="We could not load your feedback"
									error={feedbackRead.error}
									pending={feedbackRead.isFetching}
									onRetry={() => {
										void feedbackRead.refetch();
									}}
								/>
							)}
							{failures.map((name) => (
								<div
									key={name}
									role="status"
									className="flex flex-wrap items-center justify-between gap-2 rounded-md border p-3 text-sm"
								>
									<span>We could not read {name}.</span>
									<Button
										variant="outline"
										size="sm"
										pending={feedbackRead.isFetching || plans.isFetching}
										onClick={() => {
											void feedbackRead.refetch();
											void plans.refetch();
										}}
									>
										Try again
									</Button>
								</div>
							))}
							{feedbackRead.isSuccess && five.length > 0 && (
								<HomeFeedbackList
									rows={five}
									showWorkspace={showWorkspace}
									selected={current}
									onSelect={select}
									onDiscuss={discuss}
								/>
							)}
						</>
					)
				}
				progress={
					showHistory && (
						<Section title={quiet ? "Your recent work" : "Your progress"}>
							{comparison && (
								<PracticeComparison
									key={JSON.stringify(comparison)}
									{...comparison}
									workspace={
										showWorkspace
											? active.find((w) => w.workspaceSlug === comparison.workspaceSlug)
													?.displayName
											: undefined
									}
								/>
							)}
							{reviewFailures.map(({ workspace, error, retry }) => (
								<QueryErrorAlert
									key={workspace.workspaceSlug}
									title="We could not load one of your review histories"
									error={error}
									{...retry}
								/>
							))}
							{attempts.map(({ workspace, review }) => (
								<div
									key={workspace.workspaceSlug}
									className="flex flex-wrap items-center gap-2 text-sm"
								>
									{showWorkspace && <span>{workspace.displayName}</span>}
									<LatestReviewChip attempt={review} />
								</div>
							))}
							{quiet ? (
								<QuietDay last={last} showWorkspace={showWorkspace} />
							) : (
								last && <LastReview last={last} showWorkspace={showWorkspace} />
							)}
							{active
								.filter((w) => w.practicesEnabled)
								.map((workspace) => (
									<StandingLink
										key={workspace.workspaceSlug}
										workspace={workspace}
										showWorkspace={showWorkspace}
									/>
								))}
						</Section>
					)
				}
				firstSteps={active.map(({ workspaceSlug, displayName, practicesEnabled }) => (
					<FirstSteps
						key={workspaceSlug}
						workspaceSlug={workspaceSlug}
						label={showWorkspace ? displayName : undefined}
						practicesEnabled={practicesEnabled}
					/>
				))}
				steps={
					showPlans && (
						<>
							{plans.isPending && <Skeleton className="h-16 w-full" />}
							{plans.isError && (
								<QueryErrorAlert
									title="We could not load your plans"
									error={plans.error}
									pending={plans.isFetching}
									onRetry={() => {
										void plans.refetch();
									}}
								/>
							)}
							{plans.isSuccess && <HomePlanSteps rows={planRows} showWorkspace={showWorkspace} />}
						</>
					)
				}
				goal={<HomeGoal />}
			/>
			{discussion && (
				<Suspense fallback={null}>
					<GlobalConversationPanel
						key={discussion.workspace}
						workspaceSlug={discussion.workspace}
						returnFocus={returnFocus}
						request={{ draft: false, feedback: discussion }}
						onClose={() => setDiscussion(undefined)}
					/>
				</Suspense>
			)}
		</>
	);
}

function useHomePreview(
	feedbackRows: readonly HomeFeedback[],
	selected: string | undefined,
	loaded: boolean,
) {
	const [seenOnArrival, setSeenOnArrival] = useState<string[]>();
	const ordered = [...feedbackRows].filter(
		({ feedback: card }) => card.open || card.isNew || selected === card.id,
	);
	ordered.sort((a, b) => Number(b.feedback.isNew) - Number(a.feedback.isNew));
	if (seenOnArrival === undefined && loaded) {
		setSeenOnArrival(ordered.slice(0, 5).map(({ feedback }) => feedback.id));
	}
	const known = seenOnArrival ?? [];
	const five = [
		...known.flatMap((id) => feedbackRows.find(({ feedback }) => feedback.id === id) ?? []),
		...ordered.filter(({ feedback }) => !known.includes(feedback.id)),
	].slice(0, 5);
	const selectedRow = feedbackRows.find(({ feedback }) => feedback.id === selected);
	if (selectedRow && !five.includes(selectedRow)) {
		five.splice(4, 1, selectedRow);
	}
	return { five, hasMoreNew: ordered.filter(({ feedback }) => feedback.isNew).length > 5 };
}

interface ReviewedAt {
	review: ProfileReviewRef;
	workspace: WorkspaceListItem;
}

function useLatestReview(workspaces: readonly WorkspaceListItem[]) {
	const readable = workspaces.filter(({ practicesEnabled }) => practicesEnabled);
	const queries = useQueries({
		queries: readable.map(({ workspaceSlug }) => ({
			...getOwnPracticeProfileOverviewOptions({ path: { workspaceSlug } }),
			retry: false,
		})),
	});
	let last: ReviewedAt | undefined;
	const attempts: ReviewedAt[] = [];
	const moves = [];
	const failures = [];
	for (const [index, query] of queries.entries()) {
		const workspace = readable[index];
		if (workspace === undefined) {
			continue;
		}
		if (query.isError && problemIsRetryable(query.error)) {
			failures.push({ workspace, error: query.error, retry: readRetry(query) });
		}
		if (query.isSuccess) {
			for (const change of query.data.changes) {
				if (change.practiceSlug !== undefined) {
					moves.push({
						practiceSlug: change.practiceSlug,
						workspaceSlug: workspace.workspaceSlug,
						at: change.at,
						improved: change.direction === "UP" || change.resolvedBy === "WORK",
					});
				}
			}
		}
		const review = query.isSuccess ? query.data.latestReview : null;
		if (review && (!last || review.at > last.review.at)) {
			last = { review, workspace };
		}
		const attempt = query.data?.activeReview ?? query.data?.finishedWithoutObservations;
		if (query.isSuccess && attempt) {
			attempts.push({ review: attempt, workspace });
		}
	}
	const move = moves.sort(
		(a, b) => Number(b.improved) - Number(a.improved) || b.at.getTime() - a.at.getTime(),
	)[0];
	return {
		changed: move && { workspaceSlug: move.workspaceSlug, practiceSlug: move.practiceSlug },
		last,
		attempts,
		failures,
		complete: queries.every((query) => query.isSuccess),
	};
}

function QuietDay({ last, showWorkspace }: { last?: ReviewedAt; showWorkspace: boolean }) {
	return (
		<div className="space-y-1 text-sm">
			<p>No open feedback.</p>
			{last && <LastReview last={last} showWorkspace={showWorkspace} />}
		</div>
	);
}

function LastReview({ last, showWorkspace }: { last: ReviewedAt; showWorkspace: boolean }) {
	const { item } = last.review;
	return (
		<p className="text-sm">
			Last review{" "}
			<InlineLink
				tone="action"
				render={
					<Link
						to="/w/$workspaceSlug/practices"
						params={{ workspaceSlug: last.workspace.workspaceSlug }}
						search={{ view: "yours", ...detailSearch(reviewLevel(last.review.reviewId)) }}
					/>
				}
			>
				{[item.label, item.title, formatShortDay(last.review.at)].filter(Boolean).join(" · ")}
				{showWorkspace && ` · ${last.workspace.displayName}`}
				<ArrowRight className="size-3.5" aria-hidden />
			</InlineLink>
		</p>
	);
}

function FirstSteps({
	workspaceSlug,
	label,
	practicesEnabled,
}: {
	workspaceSlug: string;
	label?: string;
	practicesEnabled: boolean;
}) {
	const { hide } = useGetStartedHidden(workspaceSlug);
	const onboarding = useQuery(getMemberOnboardingOptions({ path: { workspaceSlug } }));
	const steps = useGetStartedState(workspaceSlug, "/home");
	if (
		(onboarding.isError && !problemIsRetryable(onboarding.error)) ||
		onboarding.data?.getStartedHidden === true ||
		getStartedDone(steps) ||
		(!practicesEnabled && !onboarding.isError && steps.status === "loading")
	) {
		const needsConnection = onboarding.data?.links.some(
			(link) => link.required && (!link.available || !link.linked),
		);
		return needsConnection === true ? (
			<InlineLink
				tone="action"
				render={<Link to="/w/$workspaceSlug/onboarding" params={{ workspaceSlug }} />}
			>
				Check connections in {onboarding.data?.workspaceName}
			</InlineLink>
		) : null;
	}
	const progress = getStartedProgress(steps);
	const next = steps.status === "ready" ? steps.next : undefined;
	return (
		<Section
			title={onboarding.isSuccess && label !== undefined ? `First steps · ${label}` : "First steps"}
			actions={
				onboarding.isSuccess ? (
					<Button variant="ghost" size="sm" onClick={hide}>
						Hide
					</Button>
				) : undefined
			}
		>
			{(progress !== undefined || next !== undefined) && (
				<div className="flex flex-wrap items-center gap-3 text-sm">
					{progress && (
						<span className="text-muted-foreground">
							{progress.done} of {progress.total} done
						</span>
					)}
					{next && (
						<InlineLink render={next.render} tone="action" aria-label={`Continue: ${next.about}`}>
							Continue <ArrowRight className="size-3.5" aria-hidden />
						</InlineLink>
					)}
				</div>
			)}
			<GetStartedList state={steps} />
			{onboarding.isSuccess && (
				<InlineLink render={<Link to="/w/$workspaceSlug/practices" params={{ workspaceSlug }} />}>
					Explore practices
				</InlineLink>
			)}
		</Section>
	);
}

function PracticeComparison({
	workspaceSlug,
	practiceSlug,
	workspace,
}: {
	workspaceSlug: string;
	practiceSlug: string;
	workspace?: string;
}) {
	const navigate = useNavigate();
	const [page, setPage] = useState(0);
	const results = useQuery(
		listOwnResultsOptions({
			path: { workspaceSlug },
			query: { practiceSlug, size: 100, page, sort: "NEWEST" },
		}),
	);
	if (results.isPending) {
		return <Skeleton className="h-28 w-full" />;
	}
	if (results.isError) {
		return (
			<QueryErrorAlert
				title="We could not load your practice history"
				error={results.error}
				{...readRetry(results)}
			/>
		);
	}
	const visible = results.data.content.filter(
		(row) => row.markedIncorrectAt === undefined && row.currentness !== "UNVERIFIABLE",
	);
	const history = (
		<InlineLink
			tone="action"
			size="sm"
			render={
				<Link
					to="/w/$workspaceSlug/practices"
					params={{ workspaceSlug }}
					search={{
						view: "yours",
						...detailSearch(practiceLevel(practiceSlug)),
						practiceTab: "results",
					}}
				/>
			}
		>
			Practice history
		</InlineLink>
	);
	return (
		<>
			{visible.length > 0 ? (
				<HomeComparison
					workspace={workspace}
					results={visible}
					onOpen={(result) => {
						void navigate({
							to: "/w/$workspaceSlug/practices",
							params: { workspaceSlug },
							search: observationSearch(practiceSlug, {
								reviewId: result.reviewId,
								resultId: result.id,
							}),
						});
					}}
					history={history}
				/>
			) : (
				history
			)}
			{results.data.totalPages > 1 && (
				<div className="flex items-center gap-2">
					{page > 0 && (
						<Button variant="outline" size="sm" onClick={() => setPage(page - 1)}>
							Newer results
						</Button>
					)}
					{page + 1 < results.data.totalPages && (
						<Button variant="outline" size="sm" onClick={() => setPage(page + 1)}>
							Earlier results
						</Button>
					)}
				</div>
			)}
		</>
	);
}

function StandingLink({
	workspace,
	showWorkspace,
}: {
	workspace: WorkspaceListItem;
	showWorkspace: boolean;
}) {
	const { workspaceSlug, displayName } = workspace;
	const standings = useQuery(getOwnPracticeStandingsOptions({ path: { workspaceSlug } }));
	if (standings.isError) {
		return (
			<QueryErrorAlert
				title={`We could not load your practices in ${displayName}`}
				error={standings.error}
				{...readRetry(standings)}
			/>
		);
	}
	if (standings.data?.length === 0) {
		return null;
	}
	return (
		<StandingSummaryBox
			layout="fill"
			loading={standings.isPending}
			counts={countPracticeStandings(standings.data ?? [])}
			label={showWorkspace ? displayName : "Your practices"}
		>
			<InlineLink
				tone="action"
				size="sm"
				render={
					<Link
						to="/w/$workspaceSlug/practices"
						params={{ workspaceSlug }}
						search={{ view: "yours", ...detailSearch(ALL_PRACTICE_GROUPS_LEVEL) }}
					/>
				}
			>
				All practices <ArrowRight className="size-3.5" aria-hidden />
			</InlineLink>
		</StandingSummaryBox>
	);
}

function AskInWorkspace({ active, quiet }: { active: WorkspaceListItem[]; quiet: boolean }) {
	const queries = useQueries({
		queries: active.map(({ workspaceSlug }) =>
			getMemberOnboardingOptions({ path: { workspaceSlug } }),
		),
	});
	const available = active.filter((_, index) => {
		const query = queries[index];
		return query?.isSuccess === true && conversationNotice(query.data) === undefined;
	});
	if (available.length === 0) {
		return null;
	}
	return (
		<div className="flex flex-wrap items-center gap-2">
			{quiet && (
				<span className="text-sm text-muted-foreground">
					What should I keep doing in my next change?
				</span>
			)}
			{available.map(({ workspaceSlug, displayName }) => (
				<Button
					key={workspaceSlug}
					variant="outline"
					size="sm"
					render={<Link to="/w/$workspaceSlug/conversation" params={{ workspaceSlug }} />}
				>
					<MessagesSquare aria-hidden data-icon="inline-start" />
					{active.length === 1 ? "Ask Hephaestus" : `Ask in ${displayName}`}
				</Button>
			))}
		</div>
	);
}

function usePriority(
	planRows: HomePlan[],
	five: HomeFeedback[],
	selected: string | undefined,
	closed: boolean,
) {
	const now = useNow();
	const firstPlan = planRows.find(
		(row) => row.state === "RUNNING" && row.plan.inAudience && row.nextDueAt !== undefined,
	);
	const contact = planRows.some((row) => row.plan.youAreContact && !row.plan.inAudience);
	const urgent =
		firstPlan?.nextDueAt !== undefined && firstPlan.nextDueAt.getTime() <= now + 7 * 86_400_000;
	const plansFirst =
		selected === undefined &&
		(urgent || (five.length === 0 && (contact || firstPlan !== undefined)));
	const current = closed
		? undefined
		: (selected ?? (plansFirst ? undefined : five[0]?.feedback.id));
	return { firstPlan, contact, plansFirst, current };
}

function useHomeContent(
	active: WorkspaceListItem[],
	selected: string | undefined,
	closed: boolean,
) {
	const feedbackRead = useQuery(homeFeedbackOptions());
	const plans = useQuery(listMyHomePlansOptions());
	const feedbackRows = feedbackRead.isError
		? NO_FEEDBACK
		: (feedbackRead.data?.feedback ?? NO_FEEDBACK);
	const planRows = plans.isError ? NO_PLANS : (plans.data?.plans ?? NO_PLANS);
	const { five, hasMoreNew } = useHomePreview(feedbackRows, selected, feedbackRead.isSuccess);
	const { firstPlan, contact, plansFirst, current } = usePriority(planRows, five, selected, closed);
	const failures = unavailableNames(
		feedbackRead.isSuccess ? feedbackRead.data.unavailable : [],
		plans.isSuccess ? plans.data.unavailable : [],
	);
	const nothingToAnswer =
		feedbackRead.isSuccess && plans.isSuccess && failures.length === 0 && five.length === 0;
	const {
		last,
		attempts,
		failures: reviewFailures,
		complete: reviewStatusKnown,
		changed,
	} = useLatestReview(active);
	const firstDay =
		nothingToAnswer &&
		reviewStatusKnown &&
		feedbackRows.length === 0 &&
		last === undefined &&
		attempts.length === 0;
	const quiet =
		nothingToAnswer &&
		reviewStatusKnown &&
		!firstDay &&
		attempts.length === 0 &&
		firstPlan === undefined &&
		!contact;
	const focused = five.find((row) => row.feedback.id === current) ?? five[0];
	const comparison =
		focused !== undefined && focused.feedback.practiceSlug !== ""
			? { workspaceSlug: focused.workspace.slug, practiceSlug: focused.feedback.practiceSlug }
			: changed;
	const showCards =
		feedbackRead.isPending || feedbackRead.isError || failures.length > 0 || five.length > 0;
	const showPlans = plans.isPending || plans.isError || planRows.length > 0;
	const showHistory =
		comparison !== undefined ||
		last !== undefined ||
		attempts.length > 0 ||
		reviewFailures.length > 0 ||
		quiet;
	return {
		feedbackRead,
		plans,
		planRows,
		five,
		hasMoreNew,
		plansFirst,
		current,
		failures,
		last,
		attempts,
		reviewFailures,
		quiet,
		comparison,
		showCards,
		showPlans,
		showHistory,
	};
}
