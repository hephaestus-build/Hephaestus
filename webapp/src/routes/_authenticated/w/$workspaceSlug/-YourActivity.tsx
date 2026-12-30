import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { getRouteApi, Link } from "@tanstack/react-router";
import {
	getOwnActivityBySourceOptions,
	getSourceActivitySummaryOptions,
	getWorkspaceOptions,
	resolveReviewContextOptions,
} from "@/api/@tanstack/react-query.gen";
import { periodQuery, periodFromSearch, periodSearch } from "@/areas/work/activity/activity-period";
import { panelState, combinePanelStates, queryLoadState, type LoadState } from "@/lib/panel-state";

import { ActivityProvider } from "@/areas/work/activity/activity-grammar";

import { useActivityFilters } from "./-use-activity-filters";

import { settingsLink } from "@/lib/commands/settings-pages";
import { address } from "@/lib/external-address";
import { isAvailableReference, type ProviderReference } from "@/lib/item-reference";
import { entryLabel } from "@/lib/navigation-labels";

import { toast } from "@/lib/toast";

import { useRequestPracticeReview } from "@/areas/reviews/hooks/use-request-practice-review";
import { ReviewRequestedNotice } from "@/areas/reviews/practice-trace/ReviewRequestedNotice";
import { ACTIVITY_CATEGORY_DEFS, activityCategory } from "@/areas/work/activity/activity-kind-defs";

import { ReviewLink } from "@/areas/reviews/ReviewLink";
import {
	parseActivityStack,
	SELF_ACTIVITY_LEVEL_KINDS,
} from "@/areas/work/activity/activity-search";
import { ActivityDetailDrawer } from "@/areas/work/activity/ActivityDetailDrawer";
import { type ActivityAccount, ActivityPage } from "@/areas/work/activity/ActivityPage";
import { workLogTitle } from "@/areas/work/activity/work-log-markdown";
import {
	useActivityPerson,
	useMemberTimeline,
	useActivityWork,
	useOpenWork,
} from "@/areas/work/hooks/use-activity";
import { PracticeReviewsOffNote } from "@/areas/workspaces/onboarding/PracticeReviewsOffNote";
import { useDetailStack } from "@/components/patterns/details/drawer/use-detail-stack";

import { buttonVariants } from "@/components/ui/button";
import { useActiveWorkspaceSlug } from "@/hooks/use-active-workspace";
import { pathNumber, usePendingMutationIds } from "@/hooks/use-pending-mutation-ids";
import { useWorkspaceAccess } from "@/hooks/use-workspace-access";
import { problemDetailOf } from "@/lib/problem-detail";
import { useSearchState } from "@/lib/search-params";
import { hasText } from "@/lib/text";
import { workspaceMembershipQueryOptions } from "@/runtime/auth/guard";
import { WorkItem } from "./-WorkItem";

const Route = getRouteApi("/_authenticated/w/$workspaceSlug/work");

const REQUEST_REVIEW_MUTATION_KEY = ["activityRequestReview"];

const NOT_REQUESTABLE = "You cannot request a review of this work.";

/** A row's ask: the provider work and the import that the row identifies. */
interface WorkReviewAsk {
	path: { workspaceSlug: string; id: number };
	reference: ProviderReference;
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
	const detailStack = parseActivityStack(search.detail, SELF_ACTIVITY_LEVEL_KINDS);
	const view = search.list === "people" ? "timeline" : search.list;
	const { selection, grammar, provider, toolFilter } = useActivityFilters(workspace, search);
	const membership = useQuery(workspaceMembershipQueryOptions(workspaceSlug));
	const details = useQuery(getWorkspaceOptions({ path: { workspaceSlug } }));
	const account = accountOf(
		combinePanelStates([queryLoadState(membership), queryLoadState(details)]),
		details.data !== undefined && selection.hasOwnCode(details.data),
		workspace?.activitySources.some((site) => site.availability === "AVAILABLE") === true,
	);

	const stackControls = useDetailStack();
	const openCategory = detailStack.find(({ target }) => target.kind === "activity")?.target;

	const period = periodFromSearch(search);
	const scope = {
		workspaceSlug,
		period,
		own: true as const,
		repo: selection.repo,
		enabled: selection.readCode && account.status === "ready",
	};
	const category = openCategory?.kind === "activity" ? openCategory.category : undefined;
	const singleAccount = scope.enabled && !selection.all;
	const openWork = useOpenWork({
		workspaceSlug,
		source: selection.sourceKey,
		enabled: singleAccount,
	});
	const overview = useActivityPerson({ ...scope, enabled: singleAccount });
	const grouped = selection.all && scope.enabled && view !== "timeline";
	const groupedRead = useQuery({
		...getOwnActivityBySourceOptions({ path: { workspaceSlug }, query: periodQuery(period) }),
		enabled: grouped,
		gcTime: 0,
	});
	const summaryRead = useQuery({
		...getSourceActivitySummaryOptions({
			path: { workspaceSlug },
			query: { ...periodQuery(period), own: true, source: selection.sourceKey },
		}),
		enabled:
			selection.readOther &&
			view === "trends" &&
			account.status !== "loading" &&
			account.status !== "error",
		gcTime: 0,
	});
	const timelineRequest = {
		...scope,
		repo: selection.timelineRepo,
		// Your own copy is headed by what it is; a member's or a team's names whose it is.
		copy: { title: "Activity", people: false },
	} as const;
	const timeline = useMemberTimeline(
		timelineRequest,
		selection.readOther,
		selection.sourceKey,
		view !== "trends" && (account.status === "ready" || account.status === "none"),
	);
	const categoryWorkLog = useActivityWork({
		...scope,
		kinds: category ? ACTIVITY_CATEGORY_DEFS[category].kinds : undefined,
		copy: {
			title: workLogTitle(category ? activityCategory(category, grammar).label : "Activity"),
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
		mutationFn: async ({ path, reference }: WorkReviewAsk) => {
			if (!isAvailableReference(reference)) {
				throw notRequestable();
			}
			const url = address(reference.url)?.href;
			const source = reference.origin.sourceKey;
			if (!hasText(url) || !hasText(source)) {
				throw notRequestable();
			}
			const context = await queryClient.query({
				...resolveReviewContextOptions({
					path: { workspaceSlug: path.workspaceSlug },
					query: { url, source },
				}),
				staleTime: 0,
			});
			const resolved = context.item?.reference;
			if (
				!context.requestAllowed ||
				context.item === undefined ||
				!isAvailableReference(resolved) ||
				resolved.origin.sourceKey !== source ||
				resolved.kind !== reference.kind ||
				resolved.id !== reference.id
			) {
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
				review={<ReviewLink workspaceSlug={workspaceSlug} reviewId={acceptedReviewId} />}
			/>
		) : undefined;

	return (
		<ActivityProvider value={provider}>
			<ActivityPage
				view={view}
				onViewChange={(list) => {
					void setSearch((previous) => ({ ...previous, list }), { state: true, replace: true });
				}}
				toolFilter={toolFilter}
				groups={
					grouped
						? panelState(groupedRead, (groups) => ({ status: "ready" as const, groups }))
						: undefined
				}
				summary={
					selection.readOther && view === "trends"
						? panelState(summaryRead, (summary) => ({ status: "ready" as const, summary }))
						: undefined
				}
				itemsOnly={selection.readOther && (!selection.readCode || account.status === "none")}
				reviewNow={
					mayRequestReview
						? {
								onReviewNow: (work) =>
									requestForWork.mutate({
										path: { workspaceSlug, id: work.id },
										reference: work.reference,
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
				account={account}
				period={period}
				onPeriodChange={(next) => {
					void setSearch((previous) => ({ ...previous, ...periodSearch(next) }), {
						state: true,
						replace: true,
					});
				}}
				openWork={openWork}
				overview={overview}
				timeline={timeline}
			/>
			<ActivityDetailDrawer
				renderItem={({ itemId, ...drawer }) => (
					<WorkItem workspaceSlug={workspaceSlug} itemId={itemId} drawer={drawer} />
				)}
				stack={scope.enabled || selection.readOther ? detailStack : []}
				onClose={stackControls.close}
				pageLabel={entryLabel("activity")}
				period={period}
				owner={{ overview, workLog: timeline, categoryWorkLog }}
			/>
		</ActivityProvider>
	);
}

function accountOf(state: LoadState, hasScmIdentity: boolean, hasCode: boolean): ActivityAccount {
	if (state.status !== "ready" || hasScmIdentity) {
		return state;
	}
	if (!hasCode) {
		return { status: "none" };
	}
	return {
		status: "none",
		settingsLink: (
			<Link
				{...settingsLink("account", "connected-accounts")}
				className={buttonVariants({ variant: "outline" })}
			>
				Connect an account
			</Link>
		),
	};
}
