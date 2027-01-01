import { MessageSquareTextIcon } from "lucide-react";
import { useRef } from "react";

import { InfoLines, InfoTip } from "@/components/patterns/content/InfoTip";
import { LineTabCount, LineTabsRail } from "@/components/patterns/details/LineTabsRail";
import { Section } from "@/components/patterns/page/Section";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { PracticeFeedbackCardSkeleton } from "@/domain/feedback/PracticeFeedbackCard";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";
import type { LoadState } from "@/lib/panel-state";

import {
	CARD_GUIDANCE,
	CARD_TRIGGER,
} from "@/areas/mentoring/conversations/feedback/practice-feedback-cards";
import { type FeedbackCardEntry, FeedbackCardList } from "@/domain/feedback/FeedbackCardList";

export const PROFILE_FEEDBACK_TABS = ["open", "resolved"] as const;
export type ProfileFeedbackTab = (typeof PROFILE_FEEDBACK_TABS)[number];

export interface FeedbackFromHephaestusProps {
	tab: ProfileFeedbackTab;
	onTabChange: (tab: ProfileFeedbackTab) => void;
	/** The cards of each tab, newest first. The route decides which tab holds a card. */
	cards: Record<ProfileFeedbackTab, readonly FeedbackCardEntry[]>;
	state: LoadState;
}

const TABS: Record<
	ProfileFeedbackTab,
	{ label: string; list: string; empty: { title: string; description: string } }
> = {
	open: {
		label: "Open",
		list: "Open feedback",
		empty: { title: "No open feedback", description: CARD_GUIDANCE },
	},
	resolved: {
		label: "Resolved",
		list: "Resolved feedback",
		empty: {
			title: "No resolved feedback yet",
			description:
				"A card moves here when your later work resolves it or when you answer it. A card also closes after a disagreement or a change to the practice.",
		},
	},
};

/** The Profile has two more sections below the cards, so the newest cards show first. */
const FIRST_CARDS = 2;

const ABOUT_CARDS = (
	<InfoTip label="About feedback cards" lead={CARD_TRIGGER}>
		<InfoLines
			lines={[
				{
					term: "A card resolves",
					text: "when reviews find no problems with the practice in several pieces of work in a row. The card shows how many more you need.",
				},
				{ term: "Feedback on one piece of work", text: "stays on that work." },
			]}
		/>
	</InfoTip>
);

/**
 * The first section of the Profile: what Hephaestus found across several pieces of the reader's
 * work, as cards that stay open until later work resolves them or the reader answers.
 */
export function FeedbackFromHephaestus({
	tab,
	onTabChange,
	cards,
	state,
}: FeedbackFromHephaestusProps) {
	const heading = useRef<HTMLHeadingElement>(null);
	const retryRef = useFocusOnLeave(heading);
	const loading = state.status === "loading";
	return (
		<Section size="lg" title="From Hephaestus" info={ABOUT_CARDS} headingRef={heading}>
			{state.status === "error" ? (
				<QueryErrorAlert
					{...state}
					title="We could not load your feedback"
					retryRef={retryRef}
					className="max-w-xl"
				/>
			) : (
				<Tabs
					value={tab}
					onValueChange={(next) => {
						const chosen = PROFILE_FEEDBACK_TABS.find((candidate) => candidate === next);
						if (chosen) {
							onTabChange(chosen);
						}
					}}
					className="gap-4"
				>
					<LineTabsRail>
						<TabsList variant="line" aria-label="Feedback">
							{PROFILE_FEEDBACK_TABS.map((value) => (
								<TabsTrigger key={value} value={value}>
									{TABS[value].label}
									<LineTabCount count={loading ? undefined : cards[value].length} />
								</TabsTrigger>
							))}
						</TabsList>
						<span className="pb-2 text-sm text-muted-foreground">Newest first</span>
					</LineTabsRail>
					{PROFILE_FEEDBACK_TABS.map((value) => (
						<TabsContent key={value} value={value}>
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
										foldAfter={FIRST_CARDS}
									/>
									{cards[value].length === 0 && (
										<EmptyState
											variant="plain"
											icon={<MessageSquareTextIcon />}
											{...TABS[value].empty}
										/>
									)}
								</>
							)}
						</TabsContent>
					))}
				</Tabs>
			)}
		</Section>
	);
}
