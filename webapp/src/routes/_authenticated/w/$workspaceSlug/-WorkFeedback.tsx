import { useQuery } from "@tanstack/react-query";
import { Link, useNavigate } from "@tanstack/react-router";

import { getMemberOnboardingOptions } from "@/api/@tanstack/react-query.gen";
import type { GroupRef, ItemRef } from "@/api/types.gen";
import { CopyOnTheWork } from "@/areas/mentor/feedback/CopyOnTheWork";
import { useOwnCopyOnTheWork } from "@/areas/mentor/hooks/use-own-copy-on-the-work";
import { usePracticePageFeedback } from "@/areas/mentor/hooks/use-practice-page-feedback";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { FeedbackPoint } from "@/components/practice-vocabulary/FeedbackPoint";
import {
	PracticeFeedbackCard,
	PracticeFeedbackCardSkeleton,
} from "@/components/practice-vocabulary/PracticeFeedbackCard";
import { Button } from "@/components/ui/button";
import { conversationNotice } from "@/lib/conversation-availability";

const GROUPS: GroupRef[] = [];

export function useWorkFeedback(workspaceSlug: string, itemId: string, enabled: boolean) {
	return usePracticePageFeedback({ workspaceSlug, itemId, enabled, groups: GROUPS });
}

export function WorkFeedback({
	workspaceSlug,
	item,
	selected,
	data,
}: {
	workspaceSlug: string;
	item: ItemRef;
	selected: string | undefined;
	data: ReturnType<typeof useWorkFeedback>;
}) {
	const navigate = useNavigate();
	const preferences = useQuery({
		...getMemberOnboardingOptions({ path: { workspaceSlug } }),
		enabled: data.cards.length > 0,
	});
	if (data.state.status === "loading") {
		return <PracticeFeedbackCardSkeleton />;
	}
	if (data.state.status === "error") {
		return <QueryErrorAlert {...data.state} title="We could not load your feedback" />;
	}
	const canDiscuss = preferences.isSuccess && conversationNotice(preferences.data) === undefined;
	const cards = [...data.cards].sort(
		(a, b) => Number(b.feedbackId === selected) - Number(a.feedbackId === selected),
	);
	return (
		<div className="space-y-4">
			{cards.map((card) => {
				const result = data.resultOf(card.feedbackId);
				return (
					<div id={card.feedbackId} key={card.feedbackId} className="scroll-mt-20">
						<PracticeFeedbackCard
							card={card}
							point={
								<FeedbackPoint
									point={{
										kind: "IMPROVE",
										seen: card.headline,
										why: card.body,
										next: card.nextStep.length === 0 ? null : card.nextStep,
										example: null,
										practiceNames: [],
										places: [],
									}}
									showHeadline
								/>
							}
							{...data.ratingProps(card.feedbackId)}
							copy={
								card.copySummary && (
									<WorkFeedbackCopy workspaceSlug={workspaceSlug} feedbackId={card.feedbackId} />
								)
							}
							onOpenObservation={({ observationId }) => {
								const evidence = data.resultOf(card.feedbackId, observationId);
								if (evidence) {
									void navigate({
										to: "/w/$workspaceSlug/reviews/$reviewId",
										params: { workspaceSlug, reviewId: evidence.reviewId },
										search: { result: evidence.resultId },
										hash: `result-${evidence.resultId}`,
									});
								}
							}}
							why={
								result && (
									<Button
										variant="ghost"
										size="sm"
										render={
											<Link
												to="/w/$workspaceSlug/reviews/$reviewId"
												params={{ workspaceSlug, reviewId: result.reviewId }}
												search={{ result: result.resultId }}
												hash={`result-${result.resultId}`}
											/>
										}
									>
										Why?
									</Button>
								)
							}
							discuss={
								canDiscuss && (
									<Button
										variant="ghost"
										size="sm"
										render={
											<Link
												to="/w/$workspaceSlug/conversation"
												params={{ workspaceSlug }}
												state={{
													feedbackDiscussion: {
														id: card.feedbackId,
														label: `${card.practiceName} · ${item.label}`,
														workItemId: item.id,
													},
												}}
											/>
										}
									>
										Discuss
									</Button>
								)
							}
						/>
					</div>
				);
			})}
			{data.copyOnlyCards.map((card) => (
				<PracticeFeedbackCard
					key={card.feedbackId}
					card={card}
					{...data.removalProps(card.feedbackId)}
					copy={<WorkFeedbackCopy workspaceSlug={workspaceSlug} feedbackId={card.feedbackId} />}
				/>
			))}
		</div>
	);
}

function WorkFeedbackCopy({
	workspaceSlug,
	feedbackId,
}: {
	workspaceSlug: string;
	feedbackId: string;
}) {
	const state = useOwnCopyOnTheWork(workspaceSlug, feedbackId);
	return state && <CopyOnTheWork state={state} />;
}
