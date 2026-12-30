import { hashKey, skipToken, type UseQueryResult, useQuery } from "@tanstack/react-query";
import { getRouteApi, Link, Navigate } from "@tanstack/react-router";
import { use } from "react";

import { getOwnResultOptions } from "@/api/@tanstack/react-query.gen";
import type { GroupRef, ResultDetail, ResultList } from "@/api/types.gen";
import { composeGroupOverview, composeOverview } from "@/areas/mentor/feedback/compose-overview";
import { CopyOnTheWork, NoCopyOnTheWork } from "@/areas/mentor/feedback/CopyOnTheWork";
import type { FeedbackTab, PracticeTab } from "@/areas/mentor/feedback/feedback-search";
import { ObservationFeedback } from "@/areas/mentor/feedback/ObservationFeedback";
import {
	PracticeGroupDetailDrawer,
	type PracticeLevelParts,
} from "@/areas/mentor/feedback/PracticeGroupDetailDrawer";
import {
	PracticeProfilePage,
	type PracticeProfilePageProps,
} from "@/areas/mentor/feedback/PracticeProfilePage";
import { useOwnCopyOnTheWork } from "@/areas/mentor/hooks/use-own-copy-on-the-work";
import {
	type PracticeGroupDetail,
	usePracticeGroupDetail,
} from "@/areas/mentor/hooks/use-practice-group-detail";
import { usePracticePageFeedback } from "@/areas/mentor/hooks/use-practice-page-feedback";
import { usePracticeProfileOverview } from "@/areas/mentor/hooks/use-practice-profile-overview";
import { prefillConversationDraft } from "@/areas/mentor/lib/composer-drafts";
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
	ProblemFollowUp,
	type ProblemFollowUpProps,
} from "@/areas/reviews/profile/ProblemFollowUp";
import {
	ObservationDetailSkeleton,
	ReviewResultDetails,
} from "@/areas/reviews/profile/ReviewResultRow";
import { sortPracticeGroups } from "@/areas/reviews/vocabulary/practice-group-list-order";
import { ROW_LINK_CLASS, RowLinkArrow } from "@/areas/reviews/vocabulary/PracticeTable";
import { countPracticeStandings } from "@/areas/reviews/vocabulary/standing-counts";
import { parseDetailStack } from "@/components/patterns/details/drawer/detail-stack";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { useDetailStack } from "@/components/patterns/details/drawer/use-detail-stack";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import {
	PRACTICE_PROFILE_LEVEL_KINDS,
	openLevelId,
	practiceGroupLevel,
	practiceLevel,
	reviewLevel,
} from "@/components/practice-vocabulary/practice-profile-address";
import { PracticeLead } from "@/components/practice-vocabulary/PracticeLead";
import { InlineLink } from "@/components/ui/inline-link";
import { useActiveWorkspaceSlug } from "@/hooks/use-active-workspace";
import { useConversationAnswers } from "@/hooks/use-conversation-in-navigation";
import { EvidenceReaderContext } from "@/hooks/use-evidence";
import { useNow } from "@/hooks/use-now";
import { useWorkspaceAccess } from "@/hooks/use-workspace-access";
import { useWorkspaceFeatures } from "@/hooks/use-workspace-features";
import type { WorkObservation } from "@/integrations/items/PracticeFeedbackCard";
import { combinePanelStates, panelState, queryLoadState, readRetry } from "@/lib/panel-state";
import { hasText } from "@/lib/text";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

import { firstReviewLinks } from "@/integrations/items/first-review-links";

import { PRACTICE_PROFILE_LEVEL_PARAMS, type PracticesSearch } from "./-practices-search";

const Route = getRouteApi("/_authenticated/w/$workspaceSlug/practices");

/** The reader's own practices: feedback for them, their standing, and the reviews behind both. */
export function YourPractices() {
	// From the reader's own membership: an admin read here would ask an admin for a passkey step-up.
	const { isAdmin } = useWorkspaceAccess();
	const { workspaceSlug } = Route.useParams();
	const search = Route.useSearch();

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
	useQueryReadRefusal(
		askedObservationOptions.queryKey,
		askedObservation.isError,
		askedObservation.error,
	);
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
	const pushPractice = (practiceSlug: string, levelSearch?: Partial<PracticesSearch>) => {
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
	// feedback. The read says so too: any card that is not theirs answers 404. A card draws
	// this only once the reader opens it, so the page reads no card before that.
	const renderCopy = (feedbackId: string, copyOnly = false) => (
		<OwnCopy workspaceSlug={workspaceSlug} feedbackId={feedbackId} copyOnly={copyOnly} />
	);

	const firstRun =
		overview.reviewReadiness === null
			? undefined
			: {
					workspaceName,
					readiness: overview.reviewReadiness,
					activeReview: overview.activeReview ?? undefined,
					finishedWithoutObservations: overview.finishedWithoutObservations ?? undefined,
					...firstReviewLinks({
						workspaceSlug,
						isAdmin,
						returnTo: `/w/${workspaceSlug}/practices?view=yours`,
					}),
				};
	const reviewed = composed.latestReview !== undefined;
	// The open review's row in the list under it, which knows its place among the work's reviews.
	const openListed =
		reviews.list.status === "ready"
			? reviews.list.reviews.find((entry) => entry.review.id === openReviewId)
			: undefined;

	const pageProps = {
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
			<PageHeader title={PRACTICE_PROFILE_TITLE} description={PRACTICE_PROFILE_INTRO} />
		),
		groups,
		feedbackCards: feedback.cards,
		copyOnlyCards: feedback.copyOnlyCards,
		removalProps: feedback.removalProps,
		ratingProps: feedback.ratingProps,
		renderCopy,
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
					practice={detail.practice ?? detail.described}
					onGuide={() => setView({ practiceTab: "guide" })}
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
	practice,
	onGuide,
}: {
	practice?: PracticeGroupDetail["practice"] | PracticeGroupDetail["described"];
	onGuide: () => void;
	workspaceSlug: string;
	resultId: string;
	practiceSlug: string;
}) {
	const navigate = Route.useNavigate();
	const canAsk = useConversationAnswers();
	const audience = use(EvidenceReaderContext);
	// The asked observation's own read fills this cache entry first; opening its row reuses it.
	const options = getOwnResultOptions({ path: { workspaceSlug, resultId } });
	const result = useQuery({ ...options, refetchOnMount: false });
	useQueryReadRefusal(options.queryKey, result.isError, result.error);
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
	function askAboutObservation() {
		prefillConversationDraft(workspaceSlug, `What can I learn from my observation ${resultId}?`);
		void navigate({ to: "/w/$workspaceSlug/conversation", params: { workspaceSlug } });
	}
	return (
		<ReviewResultDetails
			onAsk={canAsk ? askAboutObservation : undefined}
			followUp={
				audience?.workspaceSlug === workspaceSlug
					? (problem) =>
							result.data.followUps
								.filter(
									(link) =>
										link.priorProblemId === problem.id &&
										problem.resultId === resultId &&
										link.resultId !== resultId,
								)
								.map((link) => (
									<OwnFollowUp
										key={link.resultId}
										workspaceSlug={workspaceSlug}
										reader={audience.reader}
										earlier={result.data}
										problem={problem}
										link={link}
									/>
								))
					: undefined
			}
			practiceGuide={
				practice?.slug === practiceSlug &&
				hasText(practice.whyItMatters) && (
					<PracticeLead>
						<InlineLink tone="prose" onClick={onGuide}>
							{practice.name}
						</InlineLink>
						{" · "}
						{practice.whyItMatters}
					</PracticeLead>
				)
			}
			ownEvidence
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

function OwnFollowUp({
	workspaceSlug,
	reader,
	...props
}: Pick<ProblemFollowUpProps, "earlier" | "problem" | "link"> & {
	workspaceSlug: string;
	reader: string;
}) {
	const options = getOwnResultOptions({ path: { workspaceSlug, resultId: props.link.resultId } });
	// A cached result from another row cannot answer whether this reader can still open the link.
	const query = useQuery({
		...options,
		queryKeyHashFn: (key) => hashKey([key, reader, "follow-up"]),
		gcTime: 0,
		refetchOnMount: "always",
		retry: false,
	});
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	if (!query.isSuccess || !query.isFetchedAfterMount) {
		return null;
	}
	const later = query.data;
	return (
		<ProblemFollowUp
			{...props}
			later={later}
			open={
				<InlineLink
					tone="prose"
					render={
						<Link
							to="."
							resetScroll={false}
							search={(previous) => ({
								...previous,
								...observationLinkSearch(later),
								practiceTab: "results",
							})}
						/>
					}
				>
					Open later observation
				</InlineLink>
			}
		/>
	);
}
