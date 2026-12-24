import { skipToken, type UseQueryResult, useQuery } from "@tanstack/react-query";
import {
	createFileRoute,
	Link,
	Navigate,
	retainSearchParams,
	stripSearchParams,
} from "@tanstack/react-router";
import { z } from "zod";

import { getOwnResultOptions } from "@/api/@tanstack/react-query.gen";
import type { GroupRef, ResultDetail, ResultList } from "@/api/types.gen";
import { composeGroupOverview, composeOverview } from "@/areas/mentor/feedback/compose-overview";
import { CopyOnTheWork, NoCopyOnTheWork } from "@/areas/mentor/feedback/CopyOnTheWork";
import {
	feedbackSearch,
	type PracticeTab,
	type FeedbackTab,
} from "@/areas/mentor/feedback/feedback-search";
import { ObservationFeedback } from "@/areas/mentor/feedback/ObservationFeedback";
import {
	PracticeGroupDetailDrawer,
	type PracticeLevelParts,
} from "@/areas/mentor/feedback/PracticeGroupDetailDrawer";
import {
	PracticeProfilePage,
	type PracticeProfilePageProps,
} from "@/areas/mentor/feedback/PracticeProfilePage";
import {
	useFollowClosedCopy,
	useOwnCopyOnTheWork,
} from "@/areas/mentor/hooks/use-own-copy-on-the-work";
import {
	type PracticeGroupDetail,
	usePracticeGroupDetail,
} from "@/areas/mentor/hooks/use-practice-group-detail";
import { usePracticePageFeedback } from "@/areas/mentor/hooks/use-practice-page-feedback";
import { usePracticeProfileOverview } from "@/areas/mentor/hooks/use-practice-profile-overview";
import {
	offersGuide,
	PracticeGuidance,
} from "@/areas/practices/practice-guidance/PracticeGuidance";
import { PracticeGuidanceOnly } from "@/areas/practices/practice-guidance/PracticeGuidanceOnly";
import { usePracticeProfileReviews } from "@/areas/reviews/hooks/use-practice-profile-reviews";
import {
	REVIEW_PAGE_SIZE,
	usePracticeReviewHistory,
} from "@/areas/reviews/hooks/use-practice-review-history";
import { usePracticeStandings } from "@/areas/reviews/hooks/use-practice-standings";
import { isFocusSwitchStep } from "@/areas/reviews/practice-focus/practice-focus";
import { ProfileFocusFooter } from "@/areas/reviews/practice-focus/profile-focus-footer";
import { usePracticeFocusSwitch } from "@/areas/reviews/practice-focus/use-practice-focus-switch";
import { AllPracticeGroupsTable } from "@/areas/reviews/practice-profile/AllPracticeGroupsTable";
import {
	type ObservationFilter,
	observationLinkFilter,
	listedResultOf,
	type SelectedObservationState,
} from "@/areas/reviews/practice-profile/observation-filter";
import { isNeverApplied, NEVER_APPLIED } from "@/areas/reviews/practice-profile/practice-folds";
import {
	practiceObservationsTab,
	practiceTimeframe,
} from "@/areas/reviews/practice-profile/practice-level-slots";
import {
	observationFilters,
	observationWorkSchema,
	practiceGroupSortSchema,
	profileReviewSearchSchema,
	REVIEW_SELECTION_CLEARED,
	reviewRangeStart,
} from "@/areas/reviews/practice-profile/practice-profile-search";
import { PracticeGroupDetailLevel } from "@/areas/reviews/practice-profile/PracticeGroupDetailLevel";
import {
	PRACTICE_PROFILE_INTRO,
	PRACTICE_PROFILE_TITLE,
	PracticeProfilePageHeader,
} from "@/areas/reviews/practice-profile/PracticeProfilePageHeader";
import { PracticeStandingChips } from "@/areas/reviews/practice-profile/PracticeStandingChips";
import {
	AiChoiceStopsReviews,
	firstRunApplies,
	ProfileFirstRun,
} from "@/areas/reviews/practice-profile/ProfileFirstRun";
import { ProfileReviewLevel } from "@/areas/reviews/practice-profile/ProfileReviewLevel";
import { ProfileReviewsLevel } from "@/areas/reviews/practice-profile/ProfileReviewsLevel";
import { ReviewRequestedNotice } from "@/areas/reviews/practice-trace/ReviewRequestedNotice";
import {
	ObservationDetailSkeleton,
	ReviewResultDetails,
} from "@/areas/reviews/profile/ReviewResultRow";
import { sortPracticeGroups } from "@/areas/reviews/vocabulary/practice-group-list-order";
import { ROW_LINK_CLASS, RowLinkArrow } from "@/areas/reviews/vocabulary/PracticeTable";
import { countPracticeStandings } from "@/areas/reviews/vocabulary/standing-counts";
import { InlineLink } from "@/components/common/InlineLink";
import {
	combinePanelStates,
	panelState,
	queryLoadState,
	readRetry,
} from "@/components/common/panel-state";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { useNow } from "@/components/common/use-now";
import {
	detailStackSchema,
	parseDetailStack,
} from "@/components/layout/detail-drawer/detail-stack";
import { DetailStackLink } from "@/components/layout/detail-drawer/DetailStackLink";
import { useDetailStack } from "@/components/layout/detail-drawer/use-detail-stack";
import { PageBack } from "@/components/layout/PageBack";
import { PageHeader } from "@/components/layout/PageHeader";
import {
	PRACTICE_PROFILE_LEVEL_KINDS,
	openLevelId,
	practiceGroupLevel,
	practiceLevel,
	reviewLevel,
} from "@/components/practice-vocabulary/practice-profile-address";
import type { WorkObservation } from "@/components/practice-vocabulary/PracticeFeedbackCard";
import { useActiveWorkspaceSlug } from "@/hooks/use-active-workspace";
import { useWorkspaceAccess } from "@/hooks/use-workspace-access";
import { useWorkspaceFeatures } from "@/hooks/use-workspace-features";
import { pageHead } from "@/lib/page-title";
import { hasText } from "@/lib/text";

import { firstRunLinks } from "@/areas/reviews/practice-profile/first-run-links";

// A forward navigation clears the previous level's selection before it opens the next level.
const levelSearchSchema = z.object({
	practiceTab: feedbackSearch.practiceTab,
	...observationFilters,
	feedbackCard: feedbackSearch.feedbackCard,
	observationWork: observationWorkSchema,
	...profileReviewSearchSchema.shape,
});

const practiceProfileFilterSchema = z.object({
	dir: practiceGroupSortSchema,
	feedback: feedbackSearch.feedback,
	...levelSearchSchema.shape,
});

const practiceProfileSearchSchema = practiceProfileFilterSchema.extend(
	detailStackSchema(PRACTICE_PROFILE_LEVEL_KINDS).shape,
);

type PracticeProfileSearch = z.infer<typeof practiceProfileSearchSchema>;

const PRACTICE_PROFILE_LEVEL_PARAMS = levelSearchSchema.keyof().options;

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/practice-profile")({
	component: PracticeProfile,
	head: pageHead("Practice profile"),
	// A workspace switch starts the page afresh, so no step seen in the last workspace reads as done here.
	remountDeps: ({ params }) => params.workspaceSlug,
	validateSearch: practiceProfileSearchSchema,
	search: {
		middlewares: [
			// The shortest address that means the same is the one a reader shares. Outermost, so it
			// also strips the defaults the retain below copies into a link that names no search,
			// such as the sidebar's.
			stripSearchParams(practiceProfileFilterSchema.parse({})),
			retainSearchParams(["dir", "feedback"]),
		],
	},
});

function PracticeProfile() {
	// From the reader's own membership: an admin read here would ask an admin for a passkey step-up.
	const { isAdmin } = useWorkspaceAccess();
	const { workspaceSlug } = Route.useParams();
	const search = Route.useSearch();

	const detailStack = parseDetailStack(search.detail, PRACTICE_PROFILE_LEVEL_KINDS);
	const stackControls = useDetailStack({
		levelParams: PRACTICE_PROFILE_LEVEL_PARAMS,
		replaceOnClose: isFocusSwitchStep,
	});

	const setView = (view: Partial<PracticeProfileSearch>) => stackControls.setView(view);

	const featureState = useWorkspaceFeatures(workspaceSlug);
	const focusSwitch = usePracticeFocusSwitch(workspaceSlug);
	const {
		groups,
		emptyGroups,
		groupStandings,
		practiceStandings,
		reviewedPractices,
		practicesByGroup,
		...standings
	} = usePracticeStandings(workspaceSlug);
	const { overview, ...overviewQuery } = usePracticeProfileOverview(workspaceSlug);
	const workspace = useActiveWorkspaceSlug().workspaces.find(
		(each) => each.workspaceSlug === workspaceSlug,
	);
	const workspaceName = workspace?.displayName ?? workspaceSlug;
	// The cards: read here, which is also what delivers the unread ones — so the read waits for a
	// definite "this workspace reviews practices", or it would mark feedback delivered for a reader
	// the answer below is about to send away.
	const feedback = usePracticePageFeedback({
		workspaceSlug,
		groups,
		enabled: featureState.practicesEnabled === true,
	});
	const openReviewId = openLevelId(detailStack, "review");
	const openPracticeSlug = openLevelId(detailStack, "practice");
	// The practice level's filter. The observation a link asked for is read on its own, because its
	// review may sit on a page of the feed that has not loaded.
	const observationFilter: ObservationFilter = {
		query: search.observationQuery,
		outcome: search.observationOutcome,
		since: search.observationSince,
		workId: search.observationWork,
		observationId: openPracticeSlug === undefined ? undefined : search.observation,
	};
	const askedObservationOptions = getOwnResultOptions({
		path: { workspaceSlug, resultId: observationFilter.observationId ?? "" },
	});
	const askedObservation = useQuery({
		...askedObservationOptions,
		queryFn:
			observationFilter.observationId === undefined ? skipToken : askedObservationOptions.queryFn,
	});
	const reviews = usePracticeProfileReviews({
		workspaceSlug,
		listOpen: openLevelId(detailStack, "reviews") !== undefined || openReviewId !== undefined,
		reviewId: openReviewId,
		itemKind: search.reviewKind,
		since: search.reviewSince,
		status: search.reviewStatus,
		itemId: search.reviewItem,
		order: search.reviewOrder,
	});
	const now = useNow();
	const detail = usePracticeGroupDetail({
		workspaceSlug,
		groupSlug: openLevelId(detailStack, "practice-group"),
		practiceSlug: openPracticeSlug,
		practiceStandings,
		reviewedPractices,
	});
	const reviewHistory = usePracticeReviewHistory({
		workspaceSlug,
		groupSlug: openLevelId(detailStack, "practice-group"),
		practiceSlug: openPracticeSlug,
		practiceStandings,
		since:
			search.observationSince === undefined
				? undefined
				: reviewRangeStart(now, search.observationSince),
	});

	// The page and every level over it show the three together, so they load and fail as one;
	// whether this workspace reviews practices at all is read with them, since without that answer
	// nothing here is known to exist.
	const page = combinePanelStates([
		queryLoadState({ ...featureState, isPending: featureState.isLoading }),
		standings.state,
		overviewQuery.state,
		feedback.state,
	]);

	// Only a definite "off" redirects: the surface exists only where practices review the work, and
	// sending someone away before the answer arrives would bounce them out of a workspace that does.
	if (featureState.practicesEnabled === false) {
		return <Navigate to="/w/$workspaceSlug" params={{ workspaceSlug }} replace />;
	}

	const composed = composeOverview(overview);
	const { onReviewNow, accepted } = reviews;
	// The new review opens over the list, without the tab and filters chosen on a review.
	const requestedReview = accepted && (
		<ReviewRequestedNotice
			review={
				<DetailStackLink
					entry={reviewLevel(accepted.reviewId)}
					levelSearch={REVIEW_SELECTION_CLEARED}
				/>
			}
		/>
	);
	const openGroup = (group: GroupRef) => stackControls.open(practiceGroupLevel(group.slug));
	const groupOf = (practiceSlug: string) => {
		const groupSlug = practiceStandings.find((entry) => entry.slug === practiceSlug)?.groupSlug;
		return groups.find((group) => group.slug === groupSlug);
	};
	// One level in, one level out: a practice is its group, then the practice over it, so the
	// level's back arrow lands on the group and the browser's Back button agrees with it. A list
	// that is open stays underneath. A practice whose standing this workspace does not carry opens
	// alone and the level says so. A tab asked for, such as a card's "Learn more" asking for the
	// guide, is the practice level's own search; without one the level opens on its default tab.
	const pushPractice = (practiceSlug: string, levelSearch?: Partial<PracticeProfileSearch>) => {
		const groupSlug = practiceStandings.find((entry) => entry.slug === practiceSlug)?.groupSlug;
		void stackControls.push(
			[...(hasText(groupSlug) ? [practiceGroupLevel(groupSlug)] : []), practiceLevel(practiceSlug)],
			levelSearch,
		);
	};
	const openPractice = (practiceSlug: string, practiceTab?: PracticeTab) =>
		pushPractice(practiceSlug, practiceTab === undefined ? undefined : { practiceTab });
	// A card's piece of work opens the observation that recorded it, as a review row's "Open
	// observation" does. The own result read checks it again when it opens.
	const openObservation = (practiceSlug: string, work: WorkObservation) =>
		pushPractice(practiceSlug, {
			practiceTab: "results",
			...observationLinkSearch({ id: work.observationId, item: work.ref }),
		});

	// The copy of a card on the work is the card owner's alone, and this page lists only their own
	// feedback. The read says so too: any card that is not theirs to act on answers 404. A card draws
	// this only once the reader opens it, so the page reads no card before that.
	const renderCopy = (feedbackId: string, copyOnly = false) => (
		<OwnCopy workspaceSlug={workspaceSlug} feedbackId={feedbackId} copyOnly={copyOnly} />
	);
	const renderCopyWhileClosed = (feedbackId: string) => (
		<ClosedCopy workspaceSlug={workspaceSlug} feedbackId={feedbackId} />
	);

	const back =
		detailStack.length === 0 ? (
			<PageBack
				parent={{ path: `/w/${encodeURIComponent(workspaceSlug)}/activity`, name: "Activity" }}
			/>
		) : undefined;
	const firstRun =
		overview.reviewReadiness === null
			? undefined
			: {
					workspaceName,
					readiness: overview.reviewReadiness,
					activeReview: overview.activeReview ?? undefined,
					finishedWithoutObservations: overview.finishedWithoutObservations ?? undefined,
					...firstRunLinks({
						workspaceSlug,
						isAdmin,
						returnTo: `/w/${workspaceSlug}/practice-profile`,
					}),
				};
	const reviewed = composed.latestReview !== undefined;
	// The open review's row in the list under it, which knows its place among the work's reviews.
	const openListed =
		reviews.list.status === "ready"
			? reviews.list.reviews.find((entry) => entry.review.id === openReviewId)
			: undefined;

	const pageProps = {
		back,
		header: (
			<PracticeProfilePageHeader
				latestReview={composed.latestReview}
				attempt={firstRun?.activeReview ?? firstRun?.finishedWithoutObservations}
				counts={countPracticeStandings(practiceStandings)}
				practiceCount={practiceStandings.length}
				groupCount={groups.length}
				loading={page.status === "loading"}
			/>
		),
		failedHeader: (
			<PageHeader back={back} title={PRACTICE_PROFILE_TITLE} description={PRACTICE_PROFILE_INTRO} />
		),
		groups,
		feedbackCards: feedback.cards,
		copyOnlyCards: feedback.copyOnlyCards,
		ratingProps: feedback.ratingProps,
		renderCopy,
		renderCopyWhileClosed,
		onOpenGroup: openGroup,
		onOpenPractice: openPractice,
		onOpenObservation: openObservation,
		feedbackTab: search.feedback,
		onFeedbackTabChange: (tab: FeedbackTab) => setView({ feedback: tab }),
		firstRun:
			firstRun !== undefined &&
			firstRunApplies(firstRun.readiness, reviewed, firstRun.activeReview) ? (
				<ProfileFirstRun {...firstRun} reviewed={reviewed} />
			) : undefined,
		aiChoiceNotice: firstRun && <AiChoiceStopsReviews {...firstRun} reviewed={reviewed} />,
		state: page,
	} satisfies PracticeProfilePageProps;

	// The practice level's parts that the route draws: the standing and guidance, the Observations
	// tab from the review history, and the timeframe over both tabs.
	const practiceParts: PracticeLevelParts = {
		...practiceLevelParts(detail),
		observations: practiceObservationsTab({
			practice: detail.practice,
			feed: reviewHistory,
			filter: observationFilter,
			onFilterChange: (filter) =>
				setView({
					observation: filter.observationId,
					observationQuery: filter.query,
					observationOutcome: filter.outcome,
					observationSince: filter.since,
					observationWork: filter.workId,
				}),
			selected: selectedObservationState(
				askedObservation,
				observationFilter.observationId,
				openPracticeSlug,
			),
			renderObservation: (result) => (
				<OwnObservationDetail
					workspaceSlug={workspaceSlug}
					resultId={result.id}
					practiceSlug={result.practiceSlug}
				/>
			),
			skeletonRows: REVIEW_PAGE_SIZE,
		}),
		// The timeframe keeps the observation a link asked for open while the server reads
		// another range.
		timeframe: practiceTimeframe(now, search.observationSince, (observationSince) =>
			setView({ observationSince }),
		),
	};

	return (
		<>
			<PracticeProfilePage {...pageProps} />
			<PracticeGroupDetailDrawer
				detail={detail}
				detailStack={detailStack}
				allPracticeGroups={
					<AllPracticeGroupsTable
						groups={sortPracticeGroups(groups, groupStandings, search.dir)}
						standings={groupStandings}
						practicesByGroup={practicesByGroup}
						sentences={composed.groupSentences}
						sort={search.dir}
						onSortChange={(dir) => setView({ dir })}
						onOpenGroup={openGroup}
						openGroupSlug={openLevelId(detailStack, "practice-group")}
						onOpenPractice={(slug) => openPractice(slug)}
						state={page}
						emptyGroups={emptyGroups}
					/>
				}
				groupLevel={(level) => <PracticeGroupDetailLevel {...level} />}
				onClose={stackControls.close}
				groups={groups}
				emptyGroups={emptyGroups}
				groupStandings={groupStandings}
				state={page}
				feedbackCards={feedback.cards}
				practiceParts={practiceParts}
				groupOverview={(groupSlug) => composeGroupOverview(overview, groupSlug)}
				ratingProps={feedback.ratingProps}
				renderCopy={renderCopy}
				renderCopyWhileClosed={renderCopyWhileClosed}
				onOpenObservation={openObservation}
				onOpenPractice={(practiceSlug) => stackControls.open(practiceLevel(practiceSlug))}
				practiceTab={search.practiceTab}
				markedFeedbackId={search.feedbackCard}
				reviewsLevel={(level) => (
					<ProfileReviewsLevel
						{...level}
						feed={reviews.list}
						onOpenReview={(reviewId) => stackControls.open(reviewLevel(reviewId))}
						kind={search.reviewKind}
						onKindChange={(reviewKind) => setView({ reviewKind })}
						since={search.reviewSince}
						onSinceChange={(reviewSince) => setView({ reviewSince })}
						status={search.reviewStatus}
						onStatusChange={(reviewStatus) => setView({ reviewStatus })}
						order={search.reviewOrder}
						onOrderChange={(reviewOrder) => setView({ reviewOrder })}
						total={reviews.total}
						trackedItemId={search.reviewItem}
						onTrack={(item) => setView({ reviewItem: item?.id })}
						onReviewNow={onReviewNow}
						requesting={reviews.requesting}
						// Only while no review is open over the list: that review says its own answer.
						requestOutcome={openReviewId === undefined && requestedReview}
						openReviewId={openReviewId}
					/>
				)}
				reviewLevel={(level) => (
					<ProfileReviewLevel
						{...level}
						state={reviews.open}
						filters={{
							group: search.reviewGroup,
							practice: search.reviewPractice,
							outcome: search.reviewOutcome,
						}}
						onFiltersChange={(next) =>
							setView({
								reviewGroup: next.group,
								reviewPractice: next.practice,
								reviewOutcome: next.outcome,
							})
						}
						observationLink={(result) => (
							<InlineLink
								className={ROW_LINK_CLASS}
								aria-label={`Open observation for ${result.practiceName}`}
								render={
									<DetailStackLink
										entry={practiceLevel(result.practiceSlug)}
										levelSearch={{
											...REVIEW_SELECTION_CLEARED,
											practiceTab: "results",
											...observationLinkSearch(result),
										}}
									/>
								}
							>
								Open observation
								<RowLinkArrow />
							</InlineLink>
						)}
						groupOf={groupOf}
						onOpenPractice={openPractice}
						positionOnWork={openListed?.positionOnWork}
						totalOnWork={openListed?.totalOnWork}
						// The observation open over this review, from the address: after a reload the row
						// the reader came from is still marked once they go back.
						openedObservationId={
							openPracticeSlug === undefined ? undefined : observationFilter.observationId
						}
					/>
				)}
				onSelectionChange={setView}
				// The way to the same group or practice across the workspace.
				levelFooter={(entry) => (
					<ProfileFocusFooter
						entry={entry}
						stack={detailStack}
						groupOf={(slug) => groupOf(slug)?.slug}
						nameOf={(focus) =>
							focus.practiceSlug === undefined
								? groups.find((each) => each.slug === focus.groupSlug)?.name
								: practiceStandings.find((each) => each.slug === focus.practiceSlug)?.name
						}
						onSwitch={focusSwitch.toWorkspace}
					/>
				)}
			/>
		</>
	);
}

const NO_WORDS = { whyItMatters: null, whatGoodLooksLike: null };

/**
 * The practice level's standing and guidance. A practice with no standing shows its words and
 * guidance alone; one whose counting observations all say it did not apply says so over its guide.
 */
function practiceLevelParts({
	practice,
	described,
	guidance,
}: PracticeGroupDetail): Omit<PracticeLevelParts, "observations" | "timeframe"> {
	const words = practice ?? described ?? NO_WORDS;
	const note =
		practice !== undefined && isNeverApplied(practice) ? NEVER_APPLIED.description : undefined;
	return {
		chips: practice && <PracticeStandingChips practice={practice} />,
		guide: offersGuide(words, guidance, note !== undefined) ? (
			<PracticeGuidance words={words} guidance={guidance} note={note} />
		) : undefined,
		guidanceOnly: <PracticeGuidanceOnly words={words} guidance={guidance} />,
	};
}

/** A closed card's copy, which draws nothing and only follows a command until the line can change. */
function ClosedCopy({ workspaceSlug, feedbackId }: { workspaceSlug: string; feedbackId: string }) {
	useFollowClosedCopy(workspaceSlug, feedbackId);
	return null;
}

/**
 * One open card's copy on the work, which its own read and commands feed. A card that shows only
 * its copy says nothing of the page keeping its feedback.
 */
function OwnCopy({
	workspaceSlug,
	feedbackId,
	copyOnly,
}: {
	workspaceSlug: string;
	feedbackId: string;
	copyOnly: boolean;
}) {
	const copy = useOwnCopyOnTheWork(workspaceSlug, feedbackId);
	return copy === undefined ? <NoCopyOnTheWork /> : <CopyOnTheWork {...copy} copyOnly={copyOnly} />;
}

/**
 * The asked observation's state for the practice level: loading, failed, read, or one of another
 * practice. The own endpoint owns authorization; the level also checks identity, so a stale or
 * misrouted answer never shows another practice's words under this practice.
 */
function selectedObservationState(
	query: UseQueryResult<ResultDetail, unknown>,
	resultId: string | undefined,
	practiceSlug: string | undefined,
): SelectedObservationState | undefined {
	if (resultId === undefined || practiceSlug === undefined) {
		return undefined;
	}
	return panelState(query, (result): SelectedObservationState =>
		result.id === resultId && result.practiceSlug === practiceSlug
			? { status: "ready", result: listedResultOf(result) }
			: { status: "elsewhere" },
	);
}

/** An observation link opens the result and filters the practice level to its work. */
function observationLinkSearch(result: Pick<ResultList, "id" | "item">) {
	const filter = observationLinkFilter(result);
	return {
		observation: filter.observationId,
		observationQuery: filter.query,
		observationWork: filter.workId,
		observationOutcome: undefined,
		observationSince: undefined,
	};
}

function OwnObservationDetail({
	workspaceSlug,
	resultId,
	practiceSlug,
}: {
	workspaceSlug: string;
	resultId: string;
	practiceSlug: string;
}) {
	// The asked observation's own read fills this cache entry first; opening its row reuses it.
	const result = useQuery({
		...getOwnResultOptions({ path: { workspaceSlug, resultId } }),
		refetchOnMount: false,
	});
	if (result.isError) {
		return (
			<QueryErrorAlert
				error={result.error}
				title="We could not load this observation"
				{...readRetry(result)}
			/>
		);
	}
	if (result.isPending) {
		return <ObservationDetailSkeleton />;
	}
	// The own endpoint owns authorization. The destination also checks identity, so a stale or
	// incorrectly routed response never places another practice's words under this practice.
	if (result.data.id !== resultId || result.data.practiceSlug !== practiceSlug) {
		return (
			<p className="text-sm">
				This observation does not belong to this practice. Open it from its review.
			</p>
		);
	}
	return (
		<ReviewResultDetails
			result={result.data}
			renderFeedback={(feedback) => (
				<ObservationFeedback
					feedback={feedback}
					links={{
						// The practice level this observation is open in: its Feedback tab holds the card.
						// The observation stays the Observations tab's filter, as a review's link sets it, so
						// the way back to the tab finds it open again.
						practicePage: (feedbackId) => (
							<Link
								to="."
								resetScroll={false}
								search={(previous) => ({
									...previous,
									...observationLinkSearch(result.data),
									practiceTab: "feedback",
									// The card this observation's feedback became, which the tab shows and marks.
									feedbackCard: feedbackId,
								})}
							/>
						),
						conversation: <Link to="/w/$workspaceSlug/conversation" params={{ workspaceSlug }} />,
					}}
				/>
			)}
		/>
	);
}
