import { skipToken, type UseQueryResult, useQuery } from "@tanstack/react-query";
import { getRouteApi, Link, Navigate, useLocation, useNavigate } from "@tanstack/react-router";
import { ArrowRight } from "lucide-react";

import { getOwnResultOptions } from "@/api/@tanstack/react-query.gen";
import type { GroupRef, HomeFeedback, ResultDetail, ResultList } from "@/api/types.gen";
import { composeGroupOverview, composeOverview } from "@/areas/mentor/feedback/compose-overview";
import type { PracticeTab } from "@/areas/mentor/feedback/feedback-search";
import { ObservationFeedback } from "@/areas/mentor/feedback/ObservationFeedback";
import { isResolvedOrClosedPreview } from "@/areas/mentor/feedback/practice-feedback-cards";
import { NoFeedbackShown } from "@/areas/mentor/feedback/PracticeDetailLevel";
import {
	PracticeGroupDetailDrawer,
	type PracticeLevelParts,
} from "@/areas/mentor/feedback/PracticeGroupDetailDrawer";
import { PracticePatternLine } from "@/areas/mentor/feedback/PracticePatternLine";
import { homeFeedbackOptions } from "@/areas/mentor/hooks/home-feedback-options";
import { HomeFeedbackList } from "@/routes/-HomeFeedbackList";

import {
	type PracticeGroupDetail,
	usePracticeGroupDetail,
} from "@/areas/mentor/hooks/use-practice-group-detail";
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
	PracticeReviewExamples,
	PracticeStandingList,
} from "@/areas/reviews/practice-profile/PracticeStandingList";

import type { ReactNode } from "react";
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
import { parseDetailStack } from "@/components/patterns/details/drawer/detail-stack";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { useDetailStack } from "@/components/patterns/details/drawer/use-detail-stack";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { firstReviewLinks } from "@/components/practice-vocabulary/first-review-links";
import {
	PRACTICE_PROFILE_LEVEL_KINDS,
	REVIEWS_LEVEL,
	openLevelId,
	practiceGroupLevel,
	practiceLevel,
	reviewLevel,
} from "@/components/practice-vocabulary/practice-profile-address";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";
import { useActiveWorkspaceSlug } from "@/hooks/use-active-workspace";
import { useNow } from "@/hooks/use-now";
import { useWorkspaceAccess } from "@/hooks/use-workspace-access";
import { useWorkspaceFeatures } from "@/hooks/use-workspace-features";
import { combinePanelStates, panelState, queryLoadState, readRetry } from "@/lib/panel-state";
import { hasText } from "@/lib/text";

import { PRACTICE_PROFILE_LEVEL_PARAMS, type PracticesSearch } from "./-practices-search";

const Route = getRouteApi("/_authenticated/w/$workspaceSlug/practices");
const NO_FEEDBACK: HomeFeedback[] = [];

/** The reader's own practices: feedback for them, their standing, and the reviews behind both. */
export function YourPractices() {
	// From the reader's own membership: an admin read here would ask an admin for a passkey step-up.

	const { workspaceSlug } = Route.useParams();
	const navigate = useNavigate();
	const href = useLocation({ select: (location) => location.href });
	const { isAdmin } = useWorkspaceAccess();
	const { chromeWorkspace } = useActiveWorkspaceSlug();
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
	]);

	const feedbackRead = useQuery({
		...homeFeedbackOptions(),
		enabled: featureState.practicesEnabled === true,
	});
	const workspaceFeedback = feedbackRead.isSuccess
		? feedbackRead.data.feedback.filter((row) => row.workspace.slug === workspaceSlug)
		: NO_FEEDBACK;
	const feedbackUnavailable =
		feedbackRead.data?.unavailable.some(({ slug }) => slug === workspaceSlug) === true;
	const practicesWithFeedback = new Set(
		workspaceFeedback
			.filter(({ feedback }) => feedback.open)
			.map(({ feedback }) => feedback.practiceSlug),
	);
	const patterns = new Map(
		workspaceFeedback.flatMap(({ feedback }) =>
			feedback.pattern === undefined ? [] : [[feedback.practiceSlug, feedback.pattern] as const],
		),
	);

	// Only a definite "off" redirects: the surface exists only where practices review the work, and
	// sending someone away before the answer arrives would bounce them out of a workspace that does.
	if (featureState.practicesEnabled === false) {
		return <Navigate to="/w/$workspaceSlug" params={{ workspaceSlug }} replace />;
	}

	const composed = composeOverview(overview);
	const firstRun =
		overview.reviewReadiness === null
			? undefined
			: {
					workspaceName: chromeWorkspace?.displayName ?? workspaceSlug,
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
	// The open review's row in the list under it, which knows its place among the work's reviews.
	const openListed =
		reviews.list.status === "ready"
			? reviews.list.reviews.find((entry) => entry.review.id === openReviewId)
			: undefined;

	const cards = workspaceFeedback.filter(
		({ feedback }) => feedback.practiceSlug === openPracticeSlug,
	);
	const timeframe = practiceTimeframe(now, search.observationSince, (observationSince) =>
		setView({ observationSince }),
	);
	const visibleCards = cards.filter(
		({ feedback }) =>
			feedback.open ||
			feedback.id === search.feedbackCard ||
			timeframe.since === undefined ||
			feedback.preparedAt >= timeframe.since,
	);
	const openObservation = (observation: string) =>
		setView({
			practiceTab: "results",
			observation,
			observationQuery: undefined,
			observationOutcome: undefined,
			observationSince: undefined,
			observationWork: undefined,
		});
	const feedbackProblem = feedbackRead.isError || feedbackUnavailable;
	const feedbackError = feedbackProblem && (
		<QueryErrorAlert
			title="We could not load your feedback"
			error={feedbackRead.error}
			{...readRetry(feedbackRead)}
		/>
	);
	const renderCards = (rows: HomeFeedback[]) => (
		<HomeFeedbackList
			rows={rows}
			showWorkspace={false}
			selected={search.feedbackCard}
			onSelect={(feedbackCard) => setView({ feedbackCard })}
			onOpenObservation={openObservation}
			onDiscuss={(row, label) => {
				void navigate({
					to: "/w/$workspaceSlug/conversation",
					params: { workspaceSlug },
					state: { feedbackDiscussion: { id: row.feedback.id, label, returnTo: href } },
				});
			}}
		/>
	);

	// The practice level's parts that the route draws: the standing and guidance, the Observations
	// tab from the review history, and the timeframe over both tabs.
	const practiceParts: PracticeLevelParts = {
		...practiceLevelParts(detail),
		feedbackCount: feedbackRead.isSuccess && !feedbackUnavailable ? visibleCards.length : undefined,
		feedbackContent: (
			<>
				{feedbackError}
				{feedbackRead.isPending && <Skeleton className="h-24 w-full" />}
				{feedbackRead.isSuccess && !feedbackUnavailable && (
					<PracticeFeedbackSections
						rows={visibleCards}
						selected={search.feedbackCard}
						onShowAllTime={visibleCards.length < cards.length ? timeframe.onShowAllTime : undefined}
						renderCards={renderCards}
					/>
				)}
			</>
		),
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
		timeframe,
	};

	return (
		<>
			<PageLayout>
				{page.status === "error" ? (
					<PageHeader title={PRACTICE_PROFILE_TITLE} description={PRACTICE_PROFILE_INTRO} />
				) : (
					<PracticeProfilePageHeader
						latestReview={composed.latestReview}
						attempt={overview.activeReview ?? overview.finishedWithoutObservations ?? undefined}
						counts={countPracticeStandings(practiceStandings)}
						practiceCount={practiceStandings.length}
						groupCount={groups.length}
						loading={page.status === "loading"}
						directLatest
						standingFilter={{
							selected: search.standing,
							onSelect: (standing) =>
								setView({
									standing:
										standing === search.standing || standing === "NO_OPPORTUNITY"
											? undefined
											: standing,
								}),
						}}
					/>
				)}
				{page.status === "loading" && <Skeleton className="h-24 w-full" />}
				{page.status === "error" && (
					<QueryErrorAlert
						title="We could not load your practices"
						error={page.error}
						pending={page.pending}
						onRetry={page.onRetry}
					/>
				)}
				{page.status === "ready" && (
					<>
						<div className="flex flex-wrap gap-4">
							<InlineLink tone="action" render={<DetailStackLink entry={REVIEWS_LEVEL} />}>
								Reviews of your work <RowLinkArrow />
							</InlineLink>
							<InlineLink
								tone="action"
								render={
									<Link to="/home/feedback" search={{ workspace: workspaceSlug, view: "all" }} />
								}
							>
								All feedback in this workspace <RowLinkArrow />
							</InlineLink>
						</div>
						{firstRun &&
							(reviewed ? (
								<AiChoiceStopsReviews {...firstRun} reviewed={reviewed} />
							) : (
								firstRunApplies(firstRun.readiness, reviewed, firstRun.activeReview) && (
									<ProfileFirstRun {...firstRun} reviewed={reviewed} />
								)
							))}
						<PracticeReviewExamples
							practices={practiceStandings}
							onOpen={(slug, resultId) =>
								pushPractice(slug, { practiceTab: "results", observation: resultId })
							}
						/>
						<Section
							title="Your practices"
							actions={
								search.standing && (
									<Button
										variant="ghost"
										size="sm"
										onClick={() => setView({ standing: undefined })}
									>
										Clear standing filter
									</Button>
								)
							}
						>
							{feedbackError}
							<PracticeStandingList
								groups={groups}
								practices={practiceStandings}
								practicesByGroup={practicesByGroup}
								standings={groupStandings}
								sentences={composed.groupSentences}
								filter={search.standing}
								onOpenGroup={openGroup}
								onOpenPractice={openPractice}
								feedbackLink={(slug) => {
									const pattern = patterns.get(slug);
									return (
										practicesWithFeedback.has(slug) && (
											<div className="flex flex-wrap items-center gap-x-3 gap-y-1">
												{pattern && <PracticePatternLine pattern={pattern} />}
												<InlineLink
													tone="action"
													size="sm"
													render={
														<Link
															to="/home/feedback"
															search={{ workspace: workspaceSlug, practice: slug }}
														/>
													}
												>
													Open feedback <ArrowRight className="size-3.5" aria-hidden />
												</InlineLink>
											</div>
										)
									);
								}}
							/>
						</Section>
					</>
				)}
			</PageLayout>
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
				practiceParts={practiceParts}
				patternFor={(slug) => patterns.get(slug)}
				groupOverview={(groupSlug) => composeGroupOverview(overview, groupSlug)}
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

function PracticeFeedbackSections({
	rows,
	selected,
	onShowAllTime,
	renderCards,
}: {
	rows: HomeFeedback[];
	selected?: string;
	onShowAllTime?: () => void;
	renderCards: (rows: HomeFeedback[]) => ReactNode;
}) {
	const current = rows.filter(({ feedback }) => feedback.open);
	const closed = rows.filter(({ feedback }) => isResolvedOrClosedPreview(feedback));
	const withdrawn = rows.filter(({ feedback }) => feedback.closedState === "WITHDRAWN");
	return (
		<div className="space-y-4">
			{selected !== undefined && !rows.some(({ feedback }) => feedback.id === selected) && (
				<p className="text-sm text-muted-foreground">This feedback is no longer listed.</p>
			)}
			{rows.length === 0 && <NoFeedbackShown onShowAllTime={onShowAllTime} />}
			{current.length > 0 && (
				<Section size="label" level={3} title="Current feedback">
					{renderCards(current)}
				</Section>
			)}
			{closed.length > 0 && (
				<Section size="label" level={3} title="Resolved and closed feedback">
					{renderCards(closed)}
				</Section>
			)}
			{withdrawn.length > 0 && (
				<Section size="label" level={3} title="Withdrawn feedback">
					{renderCards(withdrawn)}
				</Section>
			)}
			{rows.length > 0 && onShowAllTime !== undefined && (
				<Button variant="outline" size="sm" onClick={onShowAllTime}>
					Show all time
				</Button>
			)}
		</div>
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
