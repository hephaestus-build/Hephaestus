import { useInfiniteQuery, useQueries, useQuery } from "@tanstack/react-query";
import { createFileRoute, Link, useLocation, useNavigate } from "@tanstack/react-router";
import { ArrowRight, MessagesSquare } from "lucide-react";
import { lazy, Suspense, useRef, useState } from "react";
import { z } from "zod";

import {
	getMemberOnboardingOptions,
	getOwnResultOptions,
	listOwnResultsOptions,
	listReviewResultsOptions,
	getOwnPracticeProfileOverviewOptions,
	getOwnPracticeStandingsOptions,
	listOwnResultsInfiniteOptions,
	listMyHomePlansOptions,
	listWorkspacesOptions,
} from "@/api/@tanstack/react-query.gen";
import type { HomeFeedback, HomePlan, ProfileReviewRef, WorkspaceListItem } from "@/api/types.gen";
import {
	HomePage,
	HomeComparison,
	RecentResults,
	type HomeResult,
} from "@/areas/mentor/home/HomePage";
import { homeFeedbackOptions } from "@/areas/mentor/hooks/home-feedback-options";
import { resultLevel } from "@/areas/reviews/admin/practice-reviews/review-levels";
import { LatestReviewChip } from "@/areas/reviews/practice-profile/PracticeProfilePageHeader";
import { HomeStandings } from "@/areas/reviews/vocabulary/StandingSummaryBox";
import { itemName } from "@/lib/item-kinds";
import { hasMinimumWorkspaceRole } from "@/lib/workspace-roles";
import { workspaceMembershipQueryOptions } from "@/runtime/auth/guard";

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

import { useIsMobile } from "@/hooks/use-mobile";
import { useNow } from "@/hooks/use-now";
import { conversationNotice } from "@/lib/conversation-availability";
import { formatDate } from "@/lib/dates";
import { pageHead } from "@/lib/page-title";
import { readRetry } from "@/lib/panel-state";
import { problemIsRetryable } from "@/lib/problem-detail";
import { hasText } from "@/lib/text";
import { HomeFeedbackList, observationSearch } from "@/routes/-HomeFeedbackList";

import { HomeGoal } from "@/routes/-HomeGoal";
import { HomePlanSteps } from "@/routes/-HomePlanSteps";
import { NoWorkspaceContainer } from "@/routes/-NoWorkspaceContainer";
import { useAuth } from "@/runtime/auth/AuthContext";
import { offsetPageParams, pageContents, loadedPages } from "@/runtime/tanstack-query/list-pages";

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
	const list = useQuery(listWorkspacesOptions());
	const { data: workspaces = [], isLoading, error } = list;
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
	return (
		<WorkspaceHomeRoute
			failure={
				list.isError ? (
					<QueryErrorAlert
						title="We could not load your workspaces"
						error={list.error}
						{...readRetry(list)}
					/>
				) : undefined
			}
			active={workspaces.filter(({ status }) => status === "ACTIVE")}
		/>
	);
}

function WorkspaceHomeRoute({
	active,
	failure,
}: {
	active: WorkspaceListItem[];
	failure?: React.ReactElement;
}) {
	const { feedback: selected } = Route.useSearch();
	const navigate = useNavigate({ from: Route.fullPath });
	const href = useLocation({ select: (location) => location.href });
	const showWorkspace = active.length > 1 || failure !== undefined;
	const [closed, setClosed] = useState(false);
	const [discussion, setDiscussion] = useState<{ workspace: string; label: string; id: string }>();
	const returnFocus = useRef<HTMLElement>(null);
	const mobile = useIsMobile();
	const [expanded, setExpanded] = useState<string>();
	const onboarding = useQueries({
		queries: active.map(({ workspaceSlug }) =>
			getMemberOnboardingOptions({ path: { workspaceSlug } }),
		),
	});
	const firstIncomplete = active.find((_, index) => {
		const setup = onboarding[index]?.data;
		return (
			setup !== undefined &&
			!setup.getStartedHidden &&
			(setup.needsSetup || (setup.enabled && setup.aiChoice === undefined))
		);
	});
	const leading = expanded ?? firstIncomplete?.workspaceSlug ?? active[0]?.workspaceSlug;
	const available = active.filter((_, index) => {
		const query = onboarding[index];
		return query?.isSuccess === true && conversationNotice(query.data) === undefined;
	});

	const {
		feedbackRead,
		plans,
		planRows,
		five,
		plansFirst,
		current,
		failures,
		last,
		attempts,
		reviewFailures,
		firstDay,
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
				empty={failure}
				plansFirst={plansFirst}
				ask={<AskInWorkspace available={available} showWorkspace={showWorkspace} quiet={quiet} />}
				feedbackLink={
					<InlineLink tone="action" size="sm" render={<Link to="/home/feedback" />}>
						All feedback
						<ArrowRight className="size-3.5" aria-hidden />
					</InlineLink>
				}
				plansLink={
					<InlineLink tone="action" size="sm" render={<Link to="/home/plans" />}>
						All plans <ArrowRight className="size-3.5" aria-hidden />
					</InlineLink>
				}
				feedback={
					(showCards || (firstDay && failure === undefined)) && (
						<>
							{firstDay && (
								<p className="text-sm">
									No feedback yet. Feedback from reviews of your work appears here.
								</p>
							)}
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
									<span>Hephaestus could not load some feedback or plan details for {name}.</span>
									<Button
										variant="outline"
										size="sm"
										aria-label={`Reload feedback and plans for ${name}`}
										pending={feedbackRead.isFetching || plans.isFetching}
										onClick={() => {
											void feedbackRead.refetch();
											void plans.refetch();
										}}
									>
										Reload feedback and plans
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
						<>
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
							{!comparison && last && (
								<LatestPractice workspace={last.workspace} showWorkspace={showWorkspace} />
							)}
							{reviewFailures.map(({ workspace, error, retry }) => (
								<QueryErrorAlert
									key={workspace.workspaceSlug}
									title={`Hephaestus could not load your review history for ${workspace.displayName}`}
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
							{quiet && <p className="text-sm">No new or open feedback</p>}
							{active
								.filter((w) => w.practicesEnabled)
								.map((workspace) => (
									<StandingLink
										last={
											last?.workspace.workspaceSlug === workspace.workspaceSlug ? last : undefined
										}
										key={workspace.workspaceSlug}
										workspace={workspace}
										showWorkspace={showWorkspace}
									/>
								))}
						</>
					)
				}
				firstSteps={active.map(({ workspaceSlug, displayName, practicesEnabled }) => (
					<FirstSteps
						key={workspaceSlug}
						workspaceSlug={workspaceSlug}
						label={showWorkspace ? displayName : undefined}
						fold={
							showWorkspace
								? {
										open: workspaceSlug === leading,
										onOpenChange: (open) => setExpanded(open ? workspaceSlug : ""),
									}
								: undefined
						}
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
				reviews={active
					.filter(
						(w) =>
							w.practicesEnabled &&
							planRows.some(
								(row) =>
									row.workspace.slug === w.workspaceSlug &&
									row.plan.youAreContact &&
									!row.plan.inAudience,
							),
					)
					.map((w) => (
						<ContactReviews key={w.workspaceSlug} workspace={w} showWorkspace={showWorkspace} />
					))}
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
	return { five };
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

function LastReview({ last, showWorkspace }: { last: ReviewedAt; showWorkspace: boolean }) {
	const { item } = last.review;
	return (
		<p className="w-full border-t pt-3 text-sm text-muted-foreground">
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
				{[itemName(item), item.title, formatDate(last.review.at)].filter(Boolean).join(" · ")}
				{showWorkspace && ` · ${last.workspace.displayName}`}
				<ArrowRight className="size-3.5" aria-hidden />
			</InlineLink>
		</p>
	);
}

function FirstSteps({
	fold,
	workspaceSlug,
	label,
	practicesEnabled,
}: {
	workspaceSlug: string;
	label?: string;
	practicesEnabled: boolean;
	fold?: { open: boolean; onOpenChange: (open: boolean) => void };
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
		const needsConnection = onboarding.data?.links.filter(
			(link) => link.required && (!link.available || !link.linked),
		);
		return needsConnection !== undefined && needsConnection.length > 0 ? (
			<div role="status" className="rounded-lg border border-warning/40 bg-warning/5 p-3 text-sm">
				<InlineLink
					tone="action"
					render={<Link to="/w/$workspaceSlug/onboarding" params={{ workspaceSlug }} />}
				>
					Check {needsConnection.map((link) => link.displayName).join(", ")} in{" "}
					{onboarding.data?.workspaceName} <ArrowRight className="size-3.5" aria-hidden />
				</InlineLink>
			</div>
		) : null;
	}
	const progress = getStartedProgress(steps);
	const next = steps.status === "ready" ? steps.next : undefined;
	return (
		<Section
			fold={fold}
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
						<InlineLink render={next.render} tone="action">
							Next · {next.about} <ArrowRight className="size-3.5" aria-hidden />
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
	const results = useInfiniteQuery({
		...listOwnResultsInfiniteOptions({
			path: { workspaceSlug },
			query: { practiceSlug, size: 100, sort: "NEWEST" },
		}),
		...offsetPageParams,
	});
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
	const visible = pageContents(loadedPages(results.data)).filter(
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
			Practice history <ArrowRight className="size-3.5" aria-hidden />
		</InlineLink>
	);
	return (
		<>
			{visible.length > 0 ? (
				<HomeComparison
					workspace={workspace}
					results={visible}
					evidence={(row) => <ResultEvidence workspaceSlug={workspaceSlug} row={row} />}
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
			{results.hasNextPage && (
				<Button
					variant="outline"
					size="sm"
					pending={results.isFetchingNextPage}
					onClick={() => {
						void results.fetchNextPage();
					}}
				>
					Earlier results
				</Button>
			)}
		</>
	);
}

function StandingLink({
	workspace,
	showWorkspace,
	last,
}: {
	last?: ReviewedAt;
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
	if (standings.isPending) {
		return <Skeleton className="h-20 w-full" />;
	}
	const footer = last && <LastReview last={last} showWorkspace={showWorkspace} />;
	if (standings.data.length === 0) {
		return footer ?? null;
	}
	return (
		<HomeStandings
			footer={footer}
			label={showWorkspace ? displayName : "Your practices"}
			rows={standings.data}
			link={(slug) => (
				<Link
					to="/w/$workspaceSlug/practices"
					params={{ workspaceSlug }}
					search={{ view: "yours", ...detailSearch(practiceLevel(slug)) }}
				/>
			)}
			all={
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
			}
		/>
	);
}

function LatestPractice({
	workspace,
	showWorkspace,
}: {
	workspace: WorkspaceListItem;
	showWorkspace: boolean;
}) {
	const { workspaceSlug } = workspace;
	const latest = useQuery(
		listOwnResultsOptions({
			path: { workspaceSlug },
			query: { size: 1, page: 0, sort: "NEWEST", displayableOnly: true },
		}),
	);
	const practiceSlug = latest.data?.content[0]?.practiceSlug;
	if (latest.isError) {
		return (
			<QueryErrorAlert
				title="We could not load your latest result"
				error={latest.error}
				{...readRetry(latest)}
			/>
		);
	}
	return hasText(practiceSlug) ? (
		<PracticeComparison
			workspaceSlug={workspaceSlug}
			practiceSlug={practiceSlug}
			workspace={showWorkspace ? workspace.displayName : undefined}
		/>
	) : null;
}

function ResultEvidence({ workspaceSlug, row }: { workspaceSlug: string; row: HomeResult }) {
	const detail = useQuery({
		...getOwnResultOptions({ path: { workspaceSlug, resultId: row.id } }),
		enabled: !hasText(row.summary) || row.outcome === "COULD_NOT_DETERMINE",
		retry: false,
	});
	if (detail.isError) {
		return (
			<QueryErrorAlert
				title="We could not load the evidence"
				error={detail.error}
				{...readRetry(detail)}
			/>
		);
	}
	const result = detail.data;
	if (result && (result.markedIncorrectAt !== null || result.currentness === "UNVERIFIABLE")) {
		return null;
	}
	const question = result?.evidence?.openQuestions[0];
	const words = result
		? (result.example?.note ?? result.summary ?? result.explanation)
		: row.summary;
	return (
		<>
			{hasText(words) && words !== question?.openQuestion && (
				<p className="wrap-anywhere">{words}</p>
			)}
			{question && (
				<>
					<p>{question.openQuestion}</p>
					<p>{question.wouldSettleIt}</p>
				</>
			)}
		</>
	);
}

function ContactReviews({
	workspace,
	showWorkspace,
}: {
	workspace: WorkspaceListItem;
	showWorkspace: boolean;
}) {
	const { workspaceSlug } = workspace;
	const membership = useQuery(workspaceMembershipQueryOptions(workspaceSlug));
	const allowed = membership.isSuccess && hasMinimumWorkspaceRole(membership.data.role, "ADMIN");
	const results = useQuery({
		...listReviewResultsOptions({
			path: { workspaceSlug },
			query: { page: 0, size: 3, sort: "NEWEST", markedIncorrect: false },
		}),
		enabled: allowed,
		retry: false,
	});
	if (!allowed || results.isPending || results.data?.content.length === 0) {
		return null;
	}
	if (results.isError) {
		return (
			<QueryErrorAlert
				title="We could not load recent review results"
				error={results.error}
				{...readRetry(results)}
			/>
		);
	}
	return (
		<Section
			title={
				showWorkspace ? `Recent review results · ${workspace.displayName}` : "Recent review results"
			}
		>
			<RecentResults
				rows={results.data.content}
				link={(id) => (
					<Link
						to="/w/$workspaceSlug/admin/practices/reviews/results"
						params={{ workspaceSlug }}
						search={detailSearch(resultLevel(id))}
					/>
				)}
			/>
		</Section>
	);
}

function AskInWorkspace({
	available,
	showWorkspace,
	quiet,
}: {
	available: WorkspaceListItem[];
	showWorkspace: boolean;
	quiet: boolean;
}) {
	if (available.length === 0) {
		return null;
	}
	return (
		<div className="flex max-w-sm flex-col items-end gap-1">
			<div className="flex flex-wrap items-center justify-end gap-2">
				{available.map(({ workspaceSlug, displayName }) => (
					<Button
						key={workspaceSlug}
						variant="outline"
						size="sm"
						render={<Link to="/w/$workspaceSlug/conversation" params={{ workspaceSlug }} />}
					>
						<MessagesSquare aria-hidden data-icon="inline-start" />
						{showWorkspace ? `Ask in ${displayName}` : "Ask Hephaestus"}
					</Button>
				))}
			</div>
			{quiet && (
				<span className="text-xs text-muted-foreground">
					What should I keep doing in my next change?
				</span>
			)}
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
		firstPlan?.nextDueAt !== undefined &&
		firstPlan.nextDueAt.getTime() <=
			now + (five.some((row) => row.feedback.isNew) ? 1 : 7) * 86_400_000;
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
	const { five } = useHomePreview(feedbackRows, selected, feedbackRead.isSuccess);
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
		plansFirst,
		current,
		failures,
		last,
		attempts,
		reviewFailures,
		firstDay: firstDay && !contact && active.some((workspace) => workspace.practicesEnabled),
		quiet,
		comparison,
		showCards,
		showPlans,
		showHistory,
	};
}
