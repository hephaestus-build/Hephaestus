// The palette this page and its levels share is `webapp/DESIGN.md` § Practice surfaces palette.

import type { ReactNode } from "react";

import type { GroupRef } from "@/api/types.gen";
import { InfoLines, InfoTip } from "@/components/patterns/content/InfoTip";
import { LineTabsRail, LineTabCount } from "@/components/patterns/details/LineTabsRail";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { isOpenFeedback } from "@/components/practice-vocabulary/feedback-state-defs";
import { GROUP_COLORS_NOTE } from "@/components/practice-vocabulary/group-visuals";
import {
	type CopyOnlyFeedbackCardEntry,
	type FeedbackRatingProps,
	isCopyOnly,
	PracticeFeedbackCard,
	type PracticeFeedbackCardEntry,
	PracticeFeedbackCardSkeleton,
	type WorkObservation,
} from "@/components/practice-vocabulary/PracticeFeedbackCard";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import type { LoadState } from "@/lib/panel-state";

import { MessageSquareTextIcon } from "lucide-react";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { FEEDBACK_TABS, type FeedbackTab, type PracticeTab } from "./feedback-search";
import { CARD_TRIGGER, CARD_GUIDANCE, newestFirst } from "./practice-feedback-cards";

export interface PracticeProfilePageProps {
	/**
	 * The page's title with where the reader stands and their latest review. The route draws it
	 * from the standings, which load and fail with the page.
	 */
	header: ReactNode;
	/**
	 * The page's title alone, with `back`, for a failed load: a count or a review would be a claim
	 * the failed load cannot make.
	 */
	failedHeader: ReactNode;
	practiceGroups?: ReactNode;
	/** The groups a card's group name can open. */
	groups: GroupRef[];
	/** The developer's practice feedback, open and resolved alike; the tabs split it by state. */
	feedbackCards: PracticeFeedbackCardEntry[];
	/**
	 * The cards whose words the page cannot show, while their copy on the work is live. They are no
	 * open feedback and resolved nothing, so only "All" lists them.
	 */
	copyOnlyCards?: CopyOnlyFeedbackCardEntry[];
	/**
	 * Wires one card's rating to wherever the ratings are kept; without it the cards cannot be
	 * rated.
	 */
	ratingProps?: (feedbackId: string) => FeedbackRatingProps;
	/**
	 * The copy of one piece of feedback on the work, drawn in its card. The route supplies it, since
	 * only the feedback's owner reads it; without it the cards show none. `copyOnly` is set for a card
	 * that shows only its copy, whose section then says nothing of the page keeping the feedback.
	 */
	renderCopy?: (feedbackId: string, copyOnly?: boolean) => ReactNode;
	/** The one answer of a card that shows only its copy; without it the card takes none. */
	removalProps?: (feedbackId: string) => Pick<FeedbackRatingProps, "pending" | "onRemoveComments">;
	onOpenGroup?: (group: GroupRef) => void;
	/**
	 * Opens a practice's detail level from a feedback card. A practice named in the text opens on the
	 * level's default tab, the feedback written about it; the card's "Learn more about this practice"
	 * asks for the Guide tab, where the practice is explained.
	 */
	onOpenPractice?: (practiceSlug: string, tab?: PracticeTab) => void;
	/** Opens the observation behind a piece of work on a card, on its practice's Observations tab. */
	onOpenObservation?: (practiceSlug: string, work: WorkObservation) => void;
	/** The tab over the feedback cards, from the route's `feedback` search param. */
	feedbackTab: FeedbackTab;
	onFeedbackTabChange?: (tab: FeedbackTab) => void;
	/**
	 * What the page says while the reader has no feedback at all: why no review can run, a first
	 * review under way, or what starts one. Absent where the server's word is not known, such as
	 * before the overview loads, or where it does not apply; the plain empty tab speaks then.
	 */
	firstRun?: ReactNode;
	/** Over the feedback that the reader already has: their AI choice keeps new reviews from their work. */
	aiChoiceNotice?: ReactNode;
	state: LoadState;
}

/**
 * When a card appears and goes, beside the cards. Each card counts its own way out with the server's
 * number, so no number here can disagree with it.
 */
const CARDS_INFO = (
	<InfoTip label="About feedback cards" lead={CARD_TRIGGER}>
		<InfoLines
			lines={[
				{
					term: "A card resolves",
					text: "when reviews find no repeat of the problem in several pieces of work in a row. The card shows how many more you need.",
				},
				{ term: "Feedback on one piece of work", text: "stays on that work." },
				{ term: "Group colors", text: GROUP_COLORS_NOTE },
			]}
		/>
	</InfoTip>
);

/** Two cards' worth of skeleton while the cards load: what fits above the fold under the header. */
const SKELETON_CARD_COUNT = 2;

const FEEDBACK_TAB_LABELS: Record<FeedbackTab, string> = {
	open: "Open",
	resolved: "Resolved and closed",
	all: "All",
};

const EMPTY_TAB: Record<FeedbackTab, { title: string; description: string }> = {
	open: { title: "No open feedback yet", description: CARD_GUIDANCE },
	resolved: {
		title: "No resolved or closed feedback yet",
		description:
			"This tab includes cards your work resolved, cards you marked yourself, and cards that closed after a disagreement or a change to the practice.",
	},
	all: { title: "No feedback yet", description: CARD_GUIDANCE },
};

type PageCard = PracticeFeedbackCardEntry | CopyOnlyFeedbackCardEntry;

/** When a card was written, or when it closed: the time the page orders it by. */
const NO_COPY_ONLY_CARDS: CopyOnlyFeedbackCardEntry[] = [];

const shownAt = (card: PageCard): Date => (isCopyOnly(card) ? card.preparedAt : card.timestamp);

/** The cards each tab lists, newest first. */
function feedbackCardsByTab(
	cards: PracticeFeedbackCardEntry[],
	copyOnly: CopyOnlyFeedbackCardEntry[],
): Record<FeedbackTab, PageCard[]> {
	return {
		open: newestFirst(cards.filter((card) => isOpenFeedback(card.state))),
		// A withdrawn card resolved nothing, so only "All" lists it.
		resolved: newestFirst(
			cards.filter((card) => !isOpenFeedback(card.state) && card.state !== "withdrawn"),
		),
		all: [...cards, ...copyOnly].sort((a, b) => shownAt(b).getTime() - shownAt(a).getTime()),
	};
}

export function PracticeProfilePage({
	header,
	failedHeader,
	practiceGroups,
	groups,
	feedbackCards,
	copyOnlyCards = NO_COPY_ONLY_CARDS,
	ratingProps,
	renderCopy,
	removalProps,
	onOpenGroup,
	onOpenPractice,
	onOpenObservation,
	feedbackTab,
	onFeedbackTabChange,
	firstRun,
	aiChoiceNotice,
	state,
}: PracticeProfilePageProps) {
	const openGroupBySlug = (groupSlug: string) => {
		const group = groups.find((candidate) => candidate.slug === groupSlug);
		if (group) {
			onOpenGroup?.(group);
		}
	};
	const cardsByTab = feedbackCardsByTab(feedbackCards, copyOnlyCards);
	const showFirstRun =
		firstRun !== undefined && feedbackCards.length === 0 && copyOnlyCards.length === 0;

	// The page's title and the alert: the header's "No practices set up yet" and a tab's "No feedback
	// yet" are claims about the workspace, and a failed load has none to make.
	if (state.status === "error") {
		return (
			<PageLayout>
				{failedHeader}
				<QueryErrorAlert
					error={state.error}
					title="We could not load your practices"
					pending={state.pending}
					onRetry={state.onRetry}
					className="max-w-xl"
				/>
			</PageLayout>
		);
	}
	const isLoading = state.status === "loading";

	return (
		<PageLayout>
			{header}
			{!isLoading && !showFirstRun && aiChoiceNotice}
			{practiceGroups}
			<Section size="lg" title="Recurring feedback" info={CARDS_INFO}>
				<Tabs
					value={feedbackTab}
					onValueChange={(next) => {
						const tab = FEEDBACK_TABS.find((candidate) => candidate === next);
						if (tab) {
							onFeedbackTabChange?.(tab);
						}
					}}
					className="gap-4"
				>
					<LineTabsRail>
						<TabsList variant="line" aria-label="Feedback">
							{FEEDBACK_TABS.map((tab) => (
								<TabsTrigger key={tab} value={tab}>
									{FEEDBACK_TAB_LABELS[tab]}
									<LineTabCount count={isLoading ? undefined : cardsByTab[tab].length} />
								</TabsTrigger>
							))}
						</TabsList>
						<span className="pb-2 text-sm text-muted-foreground">Newest first</span>
					</LineTabsRail>
					{FEEDBACK_TABS.map((tab) => (
						<TabsContent key={tab} value={tab}>
							{/* Room between the cards, so each card's own edge is what parts them. */}
							<div className="flex flex-col gap-6" aria-busy={isLoading}>
								{isLoading &&
									Array.from({ length: SKELETON_CARD_COUNT }, (_, index) => (
										<PracticeFeedbackCardSkeleton key={index} />
									))}
								{!isLoading &&
									cardsByTab[tab].length === 0 &&
									(showFirstRun ? (
										firstRun
									) : (
										<EmptyState
											variant="plain"
											icon={<MessageSquareTextIcon />}
											{...EMPTY_TAB[tab]}
										/>
									))}
								{!isLoading &&
									cardsByTab[tab].map((card) =>
										isCopyOnly(card) ? (
											<PracticeFeedbackCard
												key={card.feedbackId}
												card={card}
												{...removalProps?.(card.feedbackId)}
												copy={renderCopy?.(card.feedbackId, true)}
											/>
										) : (
											<PracticeFeedbackCard
												key={card.feedbackId}
												card={card}
												{...ratingProps?.(card.feedbackId)}
												copy={renderCopy?.(card.feedbackId)}
												onLearnMore={
													onOpenPractice && (() => onOpenPractice(card.practiceSlug, "guide"))
												}
												onOpenPractice={onOpenPractice}
												onOpenGroup={onOpenGroup && openGroupBySlug}
												onOpenObservation={
													onOpenObservation &&
													((work) => onOpenObservation(card.practiceSlug, work))
												}
											/>
										),
									)}
							</div>
						</TabsContent>
					))}
				</Tabs>
			</Section>
		</PageLayout>
	);
}
