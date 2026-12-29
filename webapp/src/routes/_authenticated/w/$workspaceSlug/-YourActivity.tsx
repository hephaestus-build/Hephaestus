import { type UseQueryResult, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { getRouteApi, Link } from "@tanstack/react-router";
import { lazy, Suspense } from "react";
import { entryLabel } from "@/lib/navigation-labels";
import { readRetry } from "@/lib/panel-state";
import { toast } from "@/lib/toast";
import { ReviewedItems } from "./-WorkReviews";

import {
	getOwnWorkFeedbackLinksOptions,
	resolveReviewContextOptions,
} from "@/api/@tanstack/react-query.gen";
import type { WorkspaceMembership } from "@/api/types.gen";
import { useRequestPracticeReview } from "@/areas/reviews/hooks/use-request-practice-review";
import { ReviewRequestedNotice } from "@/areas/reviews/practice-trace/ReviewRequestedNotice";
import { selectedActivityWeek } from "@/areas/work/activity/activity-buckets";
import { ACTIVITY_CATEGORY_DEFS } from "@/areas/work/activity/activity-kind-defs";
import { periodFromSearch, periodSearch } from "@/areas/work/activity/activity-period";
import {
	categoryLevel,
	parseActivityStack,
	SELF_ACTIVITY_LEVEL_KINDS,
} from "@/areas/work/activity/activity-search";
import { type ActivityAccount, ActivityPage } from "@/areas/work/activity/ActivityPage";
import type { ActivityWorkLogState } from "@/areas/work/activity/ActivityWorkLog";
import type { OpenWorkState } from "@/areas/work/activity/OpenWorkSections";
import { workLogTitle } from "@/areas/work/activity/work-log-markdown";
import {
	useActivityFacets,
	useActivityPerson,
	useActivityWork,
	useOpenWork,
} from "@/areas/work/hooks/use-activity";
import { PracticeReviewsOffNote } from "@/areas/workspaces/onboarding/PracticeReviewsOffNote";
import { detailSearch } from "@/components/patterns/details/drawer/detail-stack";
import { useDetailStack } from "@/components/patterns/details/drawer/use-detail-stack";
import { utcBucketLabel } from "@/components/patterns/metrics/time-buckets";
import { reviewLevel } from "@/components/practice-vocabulary/practice-profile-address";
import { Button, buttonVariants } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import { useActiveWorkspaceSlug } from "@/hooks/use-active-workspace";
import { pathNumber, usePendingMutationIds } from "@/hooks/use-pending-mutation-ids";
import { useWorkspaceAccess } from "@/hooks/use-workspace-access";
import { problemDetailOf } from "@/lib/problem-detail";
import { type ProviderType, toScmProviderType } from "@/lib/provider/provider-terms";
import { nonEmpty, useSearchState } from "@/lib/search-params";
import { hasText } from "@/lib/text";
import { workspaceMembershipQueryOptions } from "@/runtime/auth/guard";

const Route = getRouteApi("/_authenticated/w/$workspaceSlug/work");
const ActivityDetailDrawer = lazy(async () => {
	const { ActivityDetailDrawer: Component } =
		await import("@/areas/work/activity/ActivityDetailDrawer");
	return { default: Component };
});

const REQUEST_REVIEW_MUTATION_KEY = ["activityRequestReview"];

const NOT_REQUESTABLE = "You cannot request a review of this work.";

/** A row's ask: the provider work it was asked from, and that work's address on the provider. */
interface WorkReviewAsk {
	path: { workspaceSlug: string; id: number };
	url: string | undefined;
}

/** Said the way a problem detail says it, so the failure toast reads it like any other. */
function notRequestable(reason?: string): Error {
	const detail = reason ?? NOT_REQUESTABLE;
	return Object.assign(new Error(detail), { detail });
}

/** What the reader did, and what waits for them. */
export function YourActivity() {
	const { workspaceSlug } = Route.useParams();
	const search = Route.useSearch();
	const setSearch = useSearchState();
	const { workspaces } = useActiveWorkspaceSlug();
	const workspace = workspaces.find((candidate) => candidate.workspaceSlug === workspaceSlug);
	const providerType = toScmProviderType(workspace?.providerType);
	const membership = useQuery(workspaceMembershipQueryOptions(workspaceSlug));
	const login = membership.data && providerLogin(membership.data, providerType);

	const detailStack = parseActivityStack(search.detail, SELF_ACTIVITY_LEVEL_KINDS);
	const stackControls = useDetailStack();
	const openCategory = detailStack.at(-1)?.target;

	const period = periodFromSearch(search);
	const historyFacets = useActivityFacets({ workspaceSlug, period, enabled: false });
	const historyRepos = historyFacets.data?.repositories.map(({ key }) => key);
	const selectedHistory = (search.repo ?? []).filter(
		(repo) => historyRepos?.includes(repo) === true,
	);
	const historyExcluded =
		search.repo !== undefined && historyRepos !== undefined && selectedHistory.length === 0;
	const scope = {
		workspaceSlug,
		period,
		repo: nonEmpty(selectedHistory),
		own: true as const,
		enabled:
			login !== undefined &&
			!historyExcluded &&
			(search.repo === undefined || selectedHistory.length > 0),
	};
	const category = openCategory?.kind === "activity" ? openCategory.category : undefined;
	const openWork = useOpenWork({ workspaceSlug, login, repo: search.repo });
	const unfiltered = useOpenWork({ workspaceSlug, login });
	const availableRepos = [
		...new Set([
			...(search.repo ?? []),
			...(historyRepos ?? []),
			...(unfiltered.status === "ready"
				? Object.values(unfiltered.openWork).flatMap(({ content }) =>
						content.flatMap(({ repository }) => (repository ? [repository.nameWithOwner] : [])),
					)
				: []),
		]),
	].sort();
	const overview = useActivityPerson(scope);
	const timelineScope = {
		...scope,
		// Your own copy is headed by what it is; a member's or a team's names whose it is.
		copy: { title: "Activity", providerType, people: false },
	};
	const timeline = useActivityWork(timelineScope);
	const selectedWeek = selectedActivityWeek(overview, search.week);
	const weeklyTimeline = useActivityWork(
		{ ...timelineScope, enabled: scope.enabled && selectedWeek !== undefined },
		selectedWeek?.span,
	);
	const changeWeek = (week: string | undefined) => {
		void setSearch((previous) => ({ ...previous, week }), { state: true });
	};
	const { feedbackLink, feedbackFailure } = useOwnWorkFeedback(
		workspaceSlug,
		openWork,
		weeklyTimeline,
		timeline,
	);

	const categoryWorkLog = useActivityWork({
		...scope,
		kinds: category ? ACTIVITY_CATEGORY_DEFS[category].kinds : undefined,
		copy: {
			title: workLogTitle(
				category ? ACTIVITY_CATEGORY_DEFS[category].label(providerType) : "Activity",
			),
			providerType,
			people: false,
		},
		enabled: scope.enabled && category !== undefined,
	});

	const mayRequestReview = workspace?.practicesEnabled === true;
	// From the reader's own membership, so this page makes no admin read: one would ask for a passkey.
	const { isAdmin } = useWorkspaceAccess();
	const practiceReviewsOff = isAdmin && workspace?.practicesEnabled === false;
	const queryClient = useQueryClient();
	const reviewRequest = useRequestPracticeReview(workspaceSlug);
	const requestKey = [...REQUEST_REVIEW_MUTATION_KEY, workspaceSlug];
	// The row's work is the provider's; the review is asked for the practice item, which only the
	// work's review context names. One mutation spans both, so the row stays busy until the answer.
	const requestForWork = useMutation({
		mutationKey: requestKey,
		mutationFn: async ({ path, url }: WorkReviewAsk) => {
			if (!hasText(url)) {
				throw notRequestable();
			}
			const context = await queryClient.query({
				...resolveReviewContextOptions({
					path: { workspaceSlug: path.workspaceSlug },
					query: { url },
				}),
				staleTime: 0,
			});
			if (!context.requestAllowed || context.item === undefined) {
				throw notRequestable(context.reasonDescription);
			}
			// The ask reports its own answer and failure; only the lookup's failure is reported below.
			return reviewRequest.askAndSettle(context.item.id);
		},
		onError: (error) =>
			toast.error("We could not request the review", {
				description: problemDetailOf(error, "Try again in a moment."),
			}),
	});
	const requesting = usePendingMutationIds(requestKey, (variables) => pathNumber(variables, "id"));
	// The receipt is the latest row ask's own answer, read off the mutation that spans its lookup and
	// request. The inner ask follows whichever request was sent last, which can be another
	// workspace's that finished its lookup later.
	const answered =
		requestForWork.variables?.path.workspaceSlug === workspaceSlug
			? requestForWork.data
			: undefined;
	const acceptedReviewId = answered?.status === "SUBMITTED" ? answered.reviewId : undefined;

	const reviewRequestedNotice =
		mayRequestReview && acceptedReviewId !== undefined ? (
			<ReviewRequestedNotice
				review={
					<Link
						to="/w/$workspaceSlug/practices"
						params={{ workspaceSlug }}
						search={{ view: "yours", ...detailSearch(reviewLevel(acceptedReviewId)) }}
					/>
				}
			/>
		) : undefined;

	return (
		<>
			<ActivityPage
				reviewNow={
					mayRequestReview
						? {
								onReviewNow: (work) =>
									requestForWork.mutate({
										path: { workspaceSlug, id: work.id },
										url: work.htmlUrl,
									}),
								requesting,
							}
						: undefined
				}
				notice={
					practiceReviewsOff ? (
						<PracticeReviewsOffNote
							workspaceName={workspace.displayName}
							settingsLink={
								<Link to="/w/$workspaceSlug/admin/settings" params={{ workspaceSlug }} />
							}
						/>
					) : (
						reviewRequestedNotice
					)
				}
				providerType={providerType}
				account={accountOf(membership, login)}
				period={period}
				onPeriodChange={(next) => {
					void setSearch((previous) => ({ ...previous, ...periodSearch(next), week: undefined }), {
						state: true,
						replace: true,
					});
				}}
				openWork={openWork}
				reviews={<ReviewedItems workspaceSlug={workspaceSlug} />}
				repositoryFilter={
					availableRepos.length > 1 || search.repo !== undefined
						? {
								options: availableRepos,
								selected: search.repo ?? [],
								onChange: (repo) => {
									void setSearch((previous) => ({ ...previous, repo: nonEmpty(repo) }), {
										replace: true,
									});
								},
							}
						: undefined
				}
				feedbackLink={feedbackLink}
				feedbackFailure={feedbackFailure}
				week={{ day: selectedWeek === undefined ? undefined : search.week, onChange: changeWeek }}
				selectedWeek={
					selectedWeek && {
						label: `Work for ${utcBucketLabel(selectedWeek.start, "WEEK", selectedWeek.span)}`,
						workLog: weeklyTimeline,
						clear: (
							<Button size="sm" variant="outline" onClick={() => changeWeek(undefined)}>
								Clear week
							</Button>
						),
					}
				}
				repositoryLink={(repo, selectedCategory) => (
					<Link
						to="/w/$workspaceSlug/work"
						params={{ workspaceSlug }}
						resetScroll={false}
						search={{
							...search,
							repo: [repo],
							week: undefined,
							detail:
								selectedCategory === undefined
									? undefined
									: detailSearch(categoryLevel(selectedCategory)).detail,
						}}
					/>
				)}
				historyExcluded={historyExcluded}
				historyFailure={search.repo === undefined ? undefined : historyFacets.error}
				overview={overview}
				timeline={timeline}
			/>
			{login !== undefined && detailStack.length > 0 && (
				<Suspense fallback={null}>
					<ActivityDetailDrawer
						stack={detailStack}
						onClose={stackControls.close}
						pageLabel={entryLabel("activity")}
						providerType={providerType}
						period={period}
						owner={{ login, overview, workLog: timeline, categoryWorkLog }}
					/>
				</Suspense>
			)}
		</>
	);
}

function useOwnWorkFeedback(
	workspaceSlug: string,
	openWork: OpenWorkState,
	...logs: ActivityWorkLogState[]
) {
	const workIds = new Set<number>();
	if (openWork.status === "ready") {
		for (const { content } of Object.values(openWork.openWork)) {
			for (const { id } of content) {
				workIds.add(id);
			}
		}
	}
	for (const log of logs) {
		if (log.status === "ready") {
			for (const { work } of log.items) {
				if (work?.id !== undefined) {
					workIds.add(work.id);
				}
			}
		}
	}
	const feedback = useQuery({
		...getOwnWorkFeedbackLinksOptions({
			path: { workspaceSlug },
			query: { workId: [...workIds].slice(0, 250).sort((a, b) => a - b) },
		}),
		enabled: workIds.size > 0,
	});
	const feedbackByWork = new Map(
		(feedback.isError ? [] : (feedback.data ?? [])).map(({ workId, itemId }) => [workId, itemId]),
	);
	return {
		feedbackFailure: feedback.isError
			? { error: feedback.error, ...readRetry(feedback) }
			: undefined,
		feedbackLink: (workId: number) => {
			const itemId = feedbackByWork.get(workId);
			return itemId === undefined ? undefined : (
				<InlineLink
					render={
						<Link to="/w/$workspaceSlug/feedback/$itemId" params={{ workspaceSlug, itemId }} />
					}
				>
					Feedback
				</InlineLink>
			);
		},
	};
}

// Activity uses this workspace provider's identity, including in user view; the sign-in identity can differ.
function providerLogin(
	membership: WorkspaceMembership,
	providerType: ProviderType,
): string | undefined {
	const identityLogin = membership.account.identities.find(
		(identity) => identity.provider === providerType,
	)?.login;
	return hasText(identityLogin) ? identityLogin : undefined;
}

/**
 * Whose activity the page reads. The link to connect an account is offered only to the account's own
 * reader: in a user view, the settings it would open are the viewer's.
 */
function accountOf(
	membership: UseQueryResult<WorkspaceMembership, unknown>,
	login: string | undefined,
): ActivityAccount {
	if (membership.isPending) {
		return { status: "loading" };
	}
	if (membership.isError) {
		return {
			status: "error",
			error: membership.error,
			...readRetry(membership),
		};
	}
	if (login !== undefined) {
		return { status: "ready", login };
	}
	return {
		status: "none",
		settingsLink: (
			<Link
				to="/settings"
				hash="connected-accounts"
				className={buttonVariants({ variant: "outline" })}
			>
				Connect an account
			</Link>
		),
	};
}
