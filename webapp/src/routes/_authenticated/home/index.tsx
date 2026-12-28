import { useQueries, useQuery } from "@tanstack/react-query";
import { createFileRoute, Link, useNavigate } from "@tanstack/react-router";
import { ArrowRight } from "lucide-react";
import { lazy, Suspense, useRef, useState } from "react";
import { z } from "zod";

import {
	getMemberOnboardingOptions,
	getOwnPracticeProfileOverviewOptions,
	listMyHomeFeedbackOptions,
	listMyHomePlansOptions,
} from "@/api/@tanstack/react-query.gen";
import type { HomeFeedback, HomePlan, ProfileReviewRef, WorkspaceListItem } from "@/api/types.gen";
import { HomePage } from "@/areas/mentor/home/HomePage";
import { LatestReviewChip } from "@/areas/reviews/practice-profile/PracticeProfilePageHeader";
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
import { reviewLevel } from "@/components/practice-vocabulary/practice-profile-address";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";
import { useActiveWorkspaceSlug } from "@/hooks/use-active-workspace";
import { useIsMobile } from "@/hooks/use-mobile";
import { formatShortDay } from "@/lib/dates";
import { pageHead } from "@/lib/page-title";
import { readRetry } from "@/lib/panel-state";
import { problemIsRetryable } from "@/lib/problem-detail";
import { HomeFeedbackList } from "@/routes/-HomeFeedbackList";
import { HomeGoal } from "@/routes/-HomeGoal";
import { HomePlanSteps, NearestPlanStep } from "@/routes/-HomePlanSteps";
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
	const feedbackRead = useQuery(listMyHomeFeedbackOptions());
	const plans = useQuery(listMyHomePlansOptions());
	const showWorkspace = active.length > 1;
	const [closed, setClosed] = useState(false);
	const [discussion, setDiscussion] = useState<{ workspace: string; label: string; id: string }>();
	const returnFocus = useRef<HTMLElement>(null);
	const mobile = useIsMobile();

	const feedbackRows = feedbackRead.isError
		? NO_FEEDBACK
		: (feedbackRead.data?.feedback ?? NO_FEEDBACK);
	const planRows = plans.isError ? NO_PLANS : (plans.data?.plans ?? NO_PLANS);
	const { five, hasMoreNew } = useHomePreview(feedbackRows, selected, feedbackRead.isSuccess);
	const current = closed ? undefined : (selected ?? five[0]?.feedback.id);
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
		pending,
	} = useLatestReview(active, nothingToAnswer);
	const reviewStatusKnown = nothingToAnswer && !pending && reviewFailures.length === 0;
	const firstDay =
		reviewStatusKnown && feedbackRows.length === 0 && last === undefined && attempts.length === 0;
	const quiet = reviewStatusKnown && !firstDay && attempts.length === 0;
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
				state: { feedbackDiscussion: { label, id } },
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
				nearest={<NearestPlanStep rows={planRows} showWorkspace={showWorkspace} />}
				feedback={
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
						{firstDay && (
							<p className="text-sm text-muted-foreground">
								Nothing for you yet. Hephaestus writes here when a review of your work has something
								to say.
							</p>
						)}
						{feedbackRead.isSuccess && (
							<InlineLink tone="action" render={<Link to="/home/feedback" />}>
								{hasMoreNew ? "See more new feedback" : "All feedback"}
								<ArrowRight className="size-3.5" aria-hidden />
							</InlineLink>
						)}
					</>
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
						{plans.isSuccess && (
							<InlineLink tone="action" render={<Link to="/home/plans" />}>
								All plans <ArrowRight className="size-3.5" aria-hidden />
							</InlineLink>
						)}
					</>
				}
				goal={<HomeGoal />}
				goalFirst={quiet && planRows.every(({ state }) => state !== "RUNNING")}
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

function useLatestReview(workspaces: readonly WorkspaceListItem[], enabled: boolean) {
	const readable = workspaces.filter(({ practicesEnabled }) => practicesEnabled);
	const queries = useQueries({
		queries: readable.map(({ workspaceSlug }) => ({
			...getOwnPracticeProfileOverviewOptions({ path: { workspaceSlug } }),
			enabled,
			retry: false,
		})),
	});
	let last: ReviewedAt | undefined;
	const attempts: ReviewedAt[] = [];
	const failures = [];
	for (const [index, query] of queries.entries()) {
		const workspace = readable[index];
		if (workspace === undefined) {
			continue;
		}
		if (query.isError && enabled && problemIsRetryable(query.error)) {
			failures.push({ workspace, error: query.error, retry: readRetry(query) });
		}
		const review = query.isSuccess ? query.data.latestReview : null;
		if (enabled && review && (!last || review.at > last.review.at)) {
			last = { review, workspace };
		}
		const attempt = query.data?.activeReview ?? query.data?.finishedWithoutObservations;
		if (enabled && query.isSuccess && attempt) {
			attempts.push({ review: attempt, workspace });
		}
	}
	return { last, attempts, failures, pending: enabled && queries.some((query) => query.isPending) };
}

function QuietDay({ last, showWorkspace }: { last?: ReviewedAt; showWorkspace: boolean }) {
	return (
		<div className="space-y-1 text-sm">
			<p>Nothing new.</p>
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
		return null;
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
