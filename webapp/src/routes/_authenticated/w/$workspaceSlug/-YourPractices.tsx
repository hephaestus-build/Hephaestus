import { getRouteApi, lazyRouteComponent, Navigate } from "@tanstack/react-router";
import { useEffect } from "react";
import { useOwnCheck } from "@/areas/reviews/runs/use-own-check";
import { ReviewLink } from "@/components/patterns/details/ReviewLink";
import { OwnCheckAnswer, OwnCheckDetail, checkLinkSearch } from "./-OwnCheckDetail";

import type { GroupRef, CheckDetail } from "@/api/types.gen";
import { useActiveWorkspaceSlug } from "@/app/access/use-active-workspace";
import { useWorkspaceAccess } from "@/app/access/use-workspace-access";
import { useWorkspaceFeatures } from "@/app/access/use-workspace-features";
import { usePracticeGuidance } from "@/areas/learning/catalog/use-practice-guidance";
import { offersGuide, PracticeGuidance } from "@/areas/learning/material/guidance/PracticeGuidance";
import { PracticeGuidanceOnly } from "@/areas/learning/material/guidance/PracticeGuidanceOnly";
import {
	composeGroupOverview,
	composeOverview,
} from "@/areas/mentoring/conversations/feedback/compose-overview";
import {
	CopyOnTheWork,
	NoCopyOnTheWork,
} from "@/areas/mentoring/conversations/feedback/CopyOnTheWork";
import type {
	FeedbackTab,
	PracticeTab,
} from "@/areas/mentoring/conversations/feedback/feedback-search";
import {
	PracticeGroupDetailDrawer,
	type PracticeLevelParts,
} from "@/areas/mentoring/conversations/feedback/PracticeGroupDetailDrawer";
import {
	PracticeProfilePage,
	type PracticeProfilePageProps,
} from "@/areas/mentoring/conversations/feedback/PracticeProfilePage";
import {
	PRACTICE_PROFILE_INTRO,
	PRACTICE_PROFILE_TITLE,
	PracticeProfilePageHeader,
	YOUR_FEEDBACK,
} from "@/areas/mentoring/conversations/feedback/PracticeProfilePageHeader";
import {
	AiChoiceStopsReviews,
	firstRunApplies,
	ProfileFirstRun,
} from "@/areas/mentoring/conversations/feedback/ProfileFirstRun";
import { useOwnCopyOnTheWork } from "@/areas/mentoring/conversations/feedback/use-own-copy-on-the-work";
import {
	type PracticeGroupDetail,
	usePracticeGroupDetail,
} from "@/areas/mentoring/conversations/feedback/use-practice-group-detail";
import { usePracticePageFeedback } from "@/areas/mentoring/conversations/feedback/use-practice-page-feedback";
import { usePracticeProfileOverview } from "@/areas/mentoring/conversations/feedback/use-practice-profile-overview";
import { isFocusSwitchStep } from "@/areas/reviews/checks/focus/practice-focus";
import { ProfileFocusFooter } from "@/areas/reviews/checks/focus/profile-focus-footer";
import { usePracticeFocusSwitch } from "@/areas/reviews/checks/focus/use-practice-focus-switch";
import { AllPracticeGroupsTable } from "@/areas/reviews/checks/summary/AllPracticeGroupsTable";
import {
	type CheckFilter,
	listedResultOf,
	type SelectedCheckState,
} from "@/areas/reviews/checks/summary/check-filter";
import { isNeverApplied, NEVER_APPLIED } from "@/areas/reviews/checks/summary/practice-folds";
import {
	practiceChecksTab,
	practiceTimeframe,
} from "@/areas/reviews/checks/summary/practice-level-slots";
import {
	REVIEW_SELECTION_CLEARED,
	reviewRangeStart,
} from "@/areas/reviews/checks/summary/practice-profile-search";
import { PracticeGroupDetailLevel } from "@/areas/reviews/checks/summary/PracticeGroupDetailLevel";
import { PracticeStandingChips } from "@/areas/reviews/checks/summary/PracticeStandingChips";
import { PracticeStandingSummary } from "@/areas/reviews/checks/summary/PracticeStandingSummary";
import { usePracticeProfileReviews } from "@/areas/reviews/hooks/use-practice-profile-reviews";
import {
	REVIEW_PAGE_SIZE,
	usePracticeReviewHistory,
} from "@/areas/reviews/hooks/use-practice-review-history";
import { usePracticeStandings } from "@/areas/reviews/hooks/use-practice-standings";
import { ReviewRequestedNotice } from "@/areas/reviews/runs/ReviewRequestedNotice";
import { sortPracticeGroups } from "@/areas/reviews/vocabulary/practice-group-list-order";
import { countPracticeStandings } from "@/areas/reviews/vocabulary/standing-counts";
import { parseDetailStack } from "@/components/patterns/details/drawer/detail-stack";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { useDetailStack } from "@/components/patterns/details/drawer/use-detail-stack";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { ROW_LINK_CLASS, RowLinkArrow } from "@/components/patterns/results/RecordRow";
import { InlineLink } from "@/components/ui/inline-link";
import type { WorkCheck } from "@/domain/feedback/PracticeFeedbackCard";
import {
	PRACTICE_PROFILE_LEVEL_KINDS,
	openLevelId,
	practiceGroupLevel,
	practiceLevel,
} from "@/domain/navigation/practice-profile-address";
import { useNow } from "@/lib/hooks/use-now";
import { combinePanelStates, type PanelState, queryLoadState } from "@/lib/panel-state";
import { hasText } from "@/lib/text";

import { firstReviewLinks } from "@/domain/items/first-review-links";

import { PRACTICE_PROFILE_LEVEL_PARAMS, type PracticesSearch } from "./-practices-search";

/** The two review levels load when the first level opens, whose stack waits for its own code then. */
const ProfileReviewLevel = lazyRouteComponent(
	async () => import("@/areas/reviews/checks/summary/ProfileReviewLevel"),
	"ProfileReviewLevel",
);
const ProfileReviewsLevel = lazyRouteComponent(
	async () => import("@/areas/reviews/checks/summary/ProfileReviewsLevel"),
	"ProfileReviewsLevel",
);

const Route = getRouteApi("/_authenticated/w/$workspaceSlug/practices");

/** The reader's own practices: feedback for them, their standing, and the reviews behind both. */
export function YourPractices() {
	const { workspaceSlug } = Route.useParams();
	return (
		<OwnPracticeRecord page="practices" workspaceSlug={workspaceSlug} search={Route.useSearch()} />
	);
}

export interface OwnPracticeRecordProps {
	/** Practices: Yours leads with the standing. Mentoring: Feedback lists the same cards without it. */
	page: "practices" | "feedback";
	workspaceSlug: string;
	search: PracticesSearch;
}

/** One record behind both pages, so a card, a rating and each level are the same on them. */
export function OwnPracticeRecord({
	page: shownPage,
	workspaceSlug,
	search,
}: OwnPracticeRecordProps) {
	// From the reader's own membership: an admin read here would ask an admin for a passkey step-up.
	const { isAdmin, hidden } = useWorkspaceAccess();

	const detailStack = parseDetailStack(search.detail, PRACTICE_PROFILE_LEVEL_KINDS);
	const stackControls = useDetailStack({
		levelParams: PRACTICE_PROFILE_LEVEL_PARAMS,
		replaceOnClose: isFocusSwitchStep,
	});

	const setView = (view: Partial<PracticesSearch>) => stackControls.setView(view);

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
	const levelOpen = detailStack.length > 0;
	// A level that opens over another would hide it while its code loads.
	useEffect(() => {
		if (levelOpen) {
			void ProfileReviewsLevel.preload?.();
			void ProfileReviewLevel.preload?.();
		}
	}, [levelOpen]);
	const openPracticeSlug = openLevelId(detailStack, "practice");
	// The practice level's filter. The check a link asked for is read on its own, because its
	// review may sit on a page of the feed that has not loaded.
	const checkFilter: CheckFilter = {
		query: search.checkQuery,
		outcome: search.checkOutcome,
		since: search.checkSince,
		workId: search.checkWork,
		checkId: openPracticeSlug === undefined ? undefined : search.check,
	};
	const askedCheck = useOwnCheck(workspaceSlug, checkFilter.checkId);
	const now = useNow();
	const reviews = usePracticeProfileReviews({
		workspaceSlug,
		listOpen: openLevelId(detailStack, "reviews") !== undefined || openReviewId !== undefined,
		reviewId: openReviewId,
		itemKind: search.reviewKind,
		since: search.reviewSince === undefined ? undefined : reviewRangeStart(now, search.reviewSince),
		status: search.reviewStatus,
		itemId: search.reviewItem,
		order: search.reviewOrder,
	});
	const detail = usePracticeGroupDetail({
		groupSlug: openLevelId(detailStack, "practice-group"),
		practiceSlug: openPracticeSlug,
		practiceStandings,
		reviewedPractices,
		// Its own request, so the words the standing carries show while the picture is on its way.
		guidance: usePracticeGuidance(workspaceSlug, openPracticeSlug),
	});
	const reviewHistory = usePracticeReviewHistory({
		workspaceSlug,
		groupSlug: openLevelId(detailStack, "practice-group"),
		practiceSlug: openPracticeSlug,
		practiceStandings,
		since: search.checkSince === undefined ? undefined : reviewRangeStart(now, search.checkSince),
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
			review={<ReviewLink workspaceSlug={workspaceSlug} reviewId={accepted.reviewId} />}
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
	const pushPractice = (practiceSlug: string, levelSearch?: Partial<PracticesSearch>) => {
		const groupSlug = practiceStandings.find((entry) => entry.slug === practiceSlug)?.groupSlug;
		void stackControls.push(
			[...(hasText(groupSlug) ? [practiceGroupLevel(groupSlug)] : []), practiceLevel(practiceSlug)],
			levelSearch,
		);
	};
	const openPractice = (practiceSlug: string, practiceTab?: PracticeTab) =>
		pushPractice(practiceSlug, practiceTab === undefined ? undefined : { practiceTab });
	// A card's piece of work opens the check that recorded it, as a review row's "Open
	// check" does. The own result read checks it again when it opens.
	const openCheck = (practiceSlug: string, work: WorkCheck) =>
		pushPractice(practiceSlug, {
			practiceTab: "checks",
			...checkLinkSearch({ id: work.checkId, item: work.ref }),
		});

	// The copy of a card on the work is the card owner's alone, and this page lists only their own
	// feedback. The read says so too: any card that is not theirs answers 404. A card draws
	// this only once the reader opens it, so the page reads no card before that.
	const renderCopy = (feedbackId: string, copyOnly = false) => (
		<OwnCopy workspaceSlug={workspaceSlug} feedbackId={feedbackId} copyOnly={copyOnly} />
	);

	const firstRun =
		overview.reviewReadiness === null ||
		// A hidden member gets this reason too, so its text waits for the reader's own membership.
		(overview.reviewReadiness.blocker === "NOT_ELIGIBLE" && hidden === undefined)
			? undefined
			: {
					workspaceName,
					readiness: overview.reviewReadiness,
					activeReview: overview.activeReview ?? undefined,
					finishedWithoutChecks: overview.finishedWithoutChecks ?? undefined,
					hidden,
					...firstReviewLinks({
						workspaceSlug,
						isAdmin,
						returnTo:
							shownPage === "feedback"
								? `/w/${workspaceSlug}/feedback`
								: `/w/${workspaceSlug}/practices?view=yours`,
					}),
				};
	const reviewed = composed.latestReview !== undefined;
	// The open review's row in the list under it, which knows its place among the work's reviews.
	const openListed =
		reviews.list.status === "ready"
			? reviews.list.reviews.find((entry) => entry.review.id === openReviewId)
			: undefined;

	const words = shownPage === "feedback" ? YOUR_FEEDBACK : undefined;
	const pageProps = {
		header: (
			<PracticeProfilePageHeader
				{...words}
				latestReview={composed.latestReview}
				attempt={firstRun?.activeReview ?? firstRun?.finishedWithoutChecks}
				standing={
					shownPage === "practices" && (
						<PracticeStandingSummary
							counts={countPracticeStandings(practiceStandings)}
							practiceCount={practiceStandings.length}
							groupCount={groups.length}
							loading={page.status === "loading"}
						/>
					)
				}
				loading={page.status === "loading"}
			/>
		),
		failedHeader: (
			<PageHeader
				title={words?.title ?? PRACTICE_PROFILE_TITLE}
				description={words?.description ?? PRACTICE_PROFILE_INTRO}
			/>
		),
		errorTitle: words?.errorTitle,
		groups,
		feedbackCards: feedback.cards,
		copyOnlyCards: feedback.copyOnlyCards,
		removalProps: feedback.removalProps,
		ratingProps: feedback.ratingProps,
		renderCopy,
		onOpenGroup: openGroup,
		onOpenPractice: openPractice,
		onOpenCheck: openCheck,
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

	// The practice level's parts that the route draws: the standing and guidance, the Checks
	// tab from the review history, and the timeframe over both tabs.
	const practiceParts: PracticeLevelParts = {
		...practiceLevelParts(detail),
		checks: practiceChecksTab({
			practice: detail.practice,
			feed: reviewHistory,
			filter: checkFilter,
			onFilterChange: (filter) =>
				setView({
					check: filter.checkId,
					checkQuery: filter.query,
					checkOutcome: filter.outcome,
					checkSince: filter.since,
					checkWork: filter.workId,
				}),
			selected: selectedCheckState(askedCheck, checkFilter.checkId, openPracticeSlug),
			renderCheck: (result) => {
				const check = {
					workspaceSlug,
					checkId: result.id,
					practiceSlug: result.practiceSlug,
					practice: detail.practice ?? detail.described,
					onGuide: () => setView({ practiceTab: "guide" }),
				};
				return result.id === checkFilter.checkId ? (
					<OwnCheckAnswer {...check} read={askedCheck} />
				) : (
					<OwnCheckDetail {...check} />
				);
			},
			skeletonRows: REVIEW_PAGE_SIZE,
		}),
		// The timeframe keeps the check a link asked for open while the server reads
		// another range.
		timeframe: practiceTimeframe(now, search.checkSince, (checkSince) => setView({ checkSince })),
	};

	return (
		<>
			<PracticeProfilePage {...pageProps} />
			<PracticeGroupDetailDrawer
				detail={detail}
				detailStack={detailStack}
				pageLabel={words?.title}
				allPracticeGroups={
					<AllPracticeGroupsTable
						unassigned={practiceStandings.filter((practice) => !hasText(practice.groupSlug))}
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
				onOpenCheck={openCheck}
				onOpenPractice={(practiceSlug) => stackControls.open(practiceLevel(practiceSlug))}
				practiceTab={search.practiceTab}
				markedFeedbackId={search.feedbackCard}
				reviewsLevel={(level) => (
					<ProfileReviewsLevel
						{...level}
						feed={reviews.list}
						workspaceSlug={workspaceSlug}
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
						checkLink={(result) => (
							<InlineLink
								className={ROW_LINK_CLASS}
								aria-label={`Open check for ${result.practiceName}`}
								render={
									<DetailStackLink
										entry={practiceLevel(result.practiceSlug)}
										levelSearch={{
											...REVIEW_SELECTION_CLEARED,
											practiceTab: "checks",
											...checkLinkSearch(result),
										}}
									/>
								}
							>
								Open check
								<RowLinkArrow />
							</InlineLink>
						)}
						groupOf={groupOf}
						onOpenPractice={openPractice}
						positionOnWork={openListed?.positionOnWork}
						totalOnWork={openListed?.totalOnWork}
						// The check open over this review, from the address: after a reload the row
						// the reader came from is still marked once they go back.
						openedCheckId={openPracticeSlug === undefined ? undefined : checkFilter.checkId}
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
 * guidance alone; one whose counting checks all say it did not apply says so over its guide.
 */
function practiceLevelParts({
	practice,
	described,
	guidance,
}: PracticeGroupDetail): Omit<PracticeLevelParts, "checks" | "timeframe"> {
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

/**
 * One open card's copy on the work, which its own read feeds. A card that shows only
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
	const state = useOwnCopyOnTheWork(workspaceSlug, feedbackId);
	return state === undefined ? (
		<NoCopyOnTheWork />
	) : (
		<CopyOnTheWork state={state} copyOnly={copyOnly} />
	);
}

/**
 * The asked check's state for the practice level: loading, failed, read, or one of another
 * practice. The own endpoint owns authorization; the level also checks identity, so a stale or
 * misrouted answer never shows another practice's words under this practice.
 */
function selectedCheckState(
	read: PanelState<{ data: CheckDetail }>,
	checkId: string | undefined,
	practiceSlug: string | undefined,
): SelectedCheckState | undefined {
	if (checkId === undefined || practiceSlug === undefined) {
		return undefined;
	}
	if (read.status !== "ready") {
		return read;
	}
	return read.data.id === checkId && read.data.practiceSlug === practiceSlug
		? { status: "ready", result: listedResultOf(read.data) }
		: { status: "elsewhere" };
}
