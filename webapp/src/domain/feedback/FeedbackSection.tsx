import { MessageSquareTextIcon } from "lucide-react";
import { type ReactNode, useRef } from "react";

import { InfoLines, InfoTip } from "@/components/patterns/content/InfoTip";
import { LineTabCount, LineTabsRail } from "@/components/patterns/details/LineTabsRail";
import { Section } from "@/components/patterns/page/Section";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { PracticeFeedbackCardSkeleton } from "@/domain/feedback/PracticeFeedbackCard";
import { GROUP_COLORS_NOTE } from "@/domain/learning/group-visuals";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";
import type { PanelState } from "@/lib/panel-state";
import type { RefreshFailure } from "@/runtime/tanstack-query/infinite-list";

import { CARD_GUIDANCE, CARD_TRIGGER } from "@/domain/feedback/feedback-card-guidance";
import { FEEDBACK_TABS, type FeedbackTab } from "@/domain/feedback/feedback-card-model";
import { type FeedbackCardEntry, FeedbackCardList } from "@/domain/feedback/FeedbackCardList";

export interface FeedbackSectionProps {
	title: string;
	tab: FeedbackTab;
	onTabChange: (tab: FeedbackTab) => void;
	/**
	 * The cards of each tab, newest first. `resolved` holds each card that is not open, whether the work
	 * resolved it, the reader marked it, it closed, or it was withdrawn.
	 */
	cards: Record<FeedbackTab, readonly FeedbackCardEntry[]>;
	/** How many cards show first, on a page that has more sections below. Without it, every card shows. */
	foldAfter?: number;
	/** What the section says instead while the reader has no card at all, such as what starts a review. */
	firstRun?: ReactNode;
	/**
	 * `refreshFailure` says that the newest read failed and the cards are those of the read before.
	 * The route gives it only for a failure that says nothing about the reader's access
	 * (`lastReadState`). The cards then stay in place, with an answer that the reader is writing.
	 */
	state: PanelState<{ refreshFailure?: RefreshFailure }>;
}

const TABS: Record<
	FeedbackTab,
	{ label: string; list: string; empty: { title: string; description: string } }
> = {
	open: {
		label: "Open",
		list: "Open feedback",
		empty: { title: "No open feedback", description: CARD_GUIDANCE },
	},
	// Not "Resolved": only the work resolves a card, and this tab also holds the others that closed.
	resolved: {
		label: "Resolved and closed",
		list: "Resolved and closed feedback",
		empty: {
			title: "No resolved or closed feedback yet",
			description:
				"A card comes here when your work resolves it or you answer it. It also comes here when it closes, for example after you disagree.",
		},
	},
};

const ABOUT_CARDS = (
	<InfoTip label="About feedback cards" lead={CARD_TRIGGER}>
		<InfoLines
			lines={[
				{
					term: "A card resolves",
					text: "when reviews find no problems with the practice in several pieces of work in a row. The card shows how many more you need.",
				},
				{ term: "Group colors", text: GROUP_COLORS_NOTE },
			]}
		/>
	</InfoTip>
);

/**
 * What Hephaestus found across several pieces of the reader's work, as cards that stay open until
 * later work resolves them or the reader answers.
 */
export function FeedbackSection({
	title,
	tab,
	onTabChange,
	cards,
	foldAfter,
	firstRun,
	state,
}: FeedbackSectionProps) {
	const heading = useRef<HTMLHeadingElement>(null);
	const retryRef = useFocusOnLeave(heading);
	const loading = state.status === "loading";
	const noCards = FEEDBACK_TABS.every((value) => cards[value].length === 0);
	return (
		<Section size="lg" title={title} info={ABOUT_CARDS} headingRef={heading}>
			{state.status === "error" ? (
				<QueryErrorAlert
					{...state}
					title="We could not load your feedback"
					retrySubject="your feedback"
					retryRef={retryRef}
					className="max-w-xl"
				/>
			) : (
				<Tabs
					value={tab}
					onValueChange={(next) => {
						const chosen = FEEDBACK_TABS.find((candidate) => candidate === next);
						if (chosen) {
							onTabChange(chosen);
						}
					}}
					className="gap-4"
				>
					{state.status === "ready" && state.refreshFailure !== undefined && (
						<QueryErrorAlert
							title="Your feedback may be out of date"
							{...state.refreshFailure}
							className="max-w-xl"
						/>
					)}
					<LineTabsRail>
						<TabsList variant="line" aria-label="Feedback">
							{FEEDBACK_TABS.map((value) => (
								<TabsTrigger key={value} value={value}>
									{TABS[value].label}
									<LineTabCount count={loading ? undefined : cards[value].length} />
								</TabsTrigger>
							))}
						</TabsList>
						{cards[tab].length > 1 && (
							<span className="pb-2 text-sm text-muted-foreground">Newest first</span>
						)}
					</LineTabsRail>
					{FEEDBACK_TABS.map((value) => (
						// A panel stays mounted, so that an answer in writing and the cards that the reader
						// unfolded are still there after a look at the other tab.
						<TabsContent key={value} value={value} keepMounted>
							{loading ? (
								<LoadingRegion label="Loading your feedback">
									<div className="flex flex-col gap-6">
										<PracticeFeedbackCardSkeleton />
										<PracticeFeedbackCardSkeleton />
									</div>
								</LoadingRegion>
							) : (
								<>
									<FeedbackCardList
										label={TABS[value].list}
										cards={cards[value]}
										foldAfter={foldAfter}
										heading={heading}
									/>
									{cards[value].length === 0 &&
										(noCards && firstRun !== undefined ? (
											firstRun
										) : (
											<EmptyState
												variant="plain"
												icon={<MessageSquareTextIcon />}
												{...TABS[value].empty}
											/>
										))}
								</>
							)}
						</TabsContent>
					))}
				</Tabs>
			)}
		</Section>
	);
}
