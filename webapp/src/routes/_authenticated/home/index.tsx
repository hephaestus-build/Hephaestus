import { useQueries, useQuery } from "@tanstack/react-query";
import { createFileRoute, Link, useNavigate } from "@tanstack/react-router";
import { lazy, Suspense, useRef, useState } from "react";
import { z } from "zod";

import {
	getMemberOnboardingOptions,
	getOwnPracticeProfileOverviewOptions,
	listMyHomeFeedbackOptions,
	listMyHomePlansOptions,
} from "@/api/@tanstack/react-query.gen";
import type { HomeFeedback, HomePlan, ProfileReviewRef } from "@/api/types.gen";
import { HomePage } from "@/areas/mentor/home/HomePage";
import { dateText, milestonesOf } from "@/areas/mentor/plans/own-plan";
import { useGetStartedHidden } from "@/areas/workspaces/hooks/use-get-started-hidden";
import { useGetStartedState } from "@/areas/workspaces/hooks/use-get-started-state";
import { GetStartedList } from "@/areas/workspaces/onboarding/GetStarted";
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
import { HomeFeedbackList } from "@/routes/-HomeFeedbackList";
import { HomeGoal } from "@/routes/-HomeGoal";
import { HomePlanSteps, PlanStepLink } from "@/routes/-HomePlanSteps";
import { NoWorkspaceContainer } from "@/routes/-NoWorkspaceContainer";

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
	const { feedback: selected } = Route.useSearch();
	const navigate = useNavigate({ from: Route.fullPath });
	const feedbackRead = useQuery(listMyHomeFeedbackOptions());
	const plans = useQuery(listMyHomePlansOptions());
	const { workspaces, isLoading } = useActiveWorkspaceSlug();
	const active = workspaces.filter(({ status }) => status === "ACTIVE");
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
	const next = planRows.find(
		(row) => row.state === "RUNNING" && row.plan.inAudience && row.nextMilestone !== undefined,
	);
	const step =
		next && milestonesOf(next.plan).find(({ milestone }) => milestone === next.nextMilestone);
	const failures = unavailableNames(
		feedbackRead.isSuccess ? feedbackRead.data.unavailable : [],
		plans.isSuccess ? plans.data.unavailable : [],
	);
	const nothingToAnswer = feedbackRead.isSuccess && failures.length === 0 && five.length === 0;
	const { last, pending } = useLatestReview(
		active.map(({ workspaceSlug }) => workspaceSlug),
		nothingToAnswer,
	);
	const firstDay = nothingToAnswer && !pending && feedbackRows.length === 0 && last === undefined;
	const quiet = nothingToAnswer && !pending && !firstDay;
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
				quiet={quiet}
				nearest={
					next &&
					step && (
						<>
							{dateText(step.date)} · <PlanStepLink row={next} label={step.name} />
							{showWorkspace && ` · ${next.workspace.name}`}
						</>
					)
				}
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
						{quiet && <QuietDay last={last} />}
						{firstDay && (
							<p className="text-sm text-muted-foreground">
								Nothing for you yet. Hephaestus writes here when a review of your work has something
								to say.
							</p>
						)}
						{feedbackRead.isSuccess && (
							<InlineLink render={<Link to="/home/feedback" />}>
								{hasMoreNew ? "See more new feedback" : "All feedback"}
							</InlineLink>
						)}
					</>
				}
				firstSteps={
					firstDay &&
					!isLoading &&
					(active.length === 0 ? (
						<NoWorkspaceContainer />
					) : (
						active.map(({ workspaceSlug, displayName }) => (
							<FirstSteps
								key={workspaceSlug}
								workspaceSlug={workspaceSlug}
								label={showWorkspace ? displayName : undefined}
							/>
						))
					))
				}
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
							<InlineLink render={<Link to="/home/plans" />}>All plans</InlineLink>
						)}
					</>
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
	workspaceSlug: string;
}

function useLatestReview(workspaces: readonly string[], enabled: boolean) {
	const queries = useQueries({
		queries: workspaces.map((workspaceSlug) => ({
			...getOwnPracticeProfileOverviewOptions({ path: { workspaceSlug } }),
			enabled,
			retry: false,
		})),
	});
	let last: ReviewedAt | undefined;
	for (const [index, query] of queries.entries()) {
		const review = query.isSuccess ? query.data.latestReview : null;
		const workspaceSlug = workspaces[index];
		if (review && workspaceSlug !== undefined && (!last || review.at > last.review.at)) {
			last = { review, workspaceSlug };
		}
	}
	return { last, pending: enabled && queries.some((query) => query.isPending) };
}

function QuietDay({ last }: { last?: ReviewedAt }) {
	return (
		<p className="text-sm">
			Nothing new.
			{last && (
				<>
					{" "}
					Last review:{" "}
					<InlineLink
						render={
							<Link
								to="/w/$workspaceSlug/practices"
								params={{ workspaceSlug: last.workspaceSlug }}
								search={{ view: "yours", ...detailSearch(reviewLevel(last.review.reviewId)) }}
							/>
						}
					>
						{formatShortDay(last.review.at)}
					</InlineLink>
				</>
			)}
		</p>
	);
}

function FirstSteps({ workspaceSlug, label }: { workspaceSlug: string; label?: string }) {
	const { hide } = useGetStartedHidden(workspaceSlug);
	const onboarding = useQuery(getMemberOnboardingOptions({ path: { workspaceSlug } }));
	const steps = useGetStartedState(workspaceSlug, "/home");
	if (!onboarding.isSuccess || onboarding.data.getStartedHidden) {
		return null;
	}
	return (
		<Section
			title={label === undefined ? "First steps" : `First steps · ${label}`}
			actions={
				<Button variant="ghost" size="sm" onClick={hide}>
					Hide
				</Button>
			}
		>
			<GetStartedList state={steps} />
			<InlineLink render={<Link to="/w/$workspaceSlug/practices" params={{ workspaceSlug }} />}>
				Explore practices
			</InlineLink>
		</Section>
	);
}
