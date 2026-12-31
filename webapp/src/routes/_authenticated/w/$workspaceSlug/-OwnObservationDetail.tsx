import { hashKey, useQuery } from "@tanstack/react-query";
import { Link, useNavigate } from "@tanstack/react-router";
import { use } from "react";
import { detailSearch } from "@/components/patterns/details/drawer/detail-stack";

import { getOwnResultOptions } from "@/api/@tanstack/react-query.gen";
import type { ResultList } from "@/api/types.gen";
import { ObservationFeedback } from "@/areas/mentoring/feedback/ObservationFeedback";
import type { PracticeGroupDetail } from "@/areas/mentoring/hooks/use-practice-group-detail";
import { prefillConversationDraft } from "@/areas/mentoring/lib/composer-drafts";
import { chooseSubject, subjectAt } from "@/areas/mentoring/lib/question-subject";
import { observationLinkFilter } from "@/areas/reviews/practice-profile/observation-filter";
import {
	ProblemFollowUp,
	type ProblemFollowUpProps,
} from "@/areas/reviews/profile/ProblemFollowUp";
import {
	ObservationDetailSkeleton,
	ReviewResultDetails,
} from "@/areas/reviews/profile/ReviewResultRow";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { practiceLevel } from "@/components/practice-vocabulary/practice-profile-address";
import { PracticeLead } from "@/components/practice-vocabulary/PracticeLead";
import { InlineLink } from "@/components/ui/inline-link";
import { useConversationAnswers } from "@/hooks/use-conversation-in-navigation";
import { EvidenceReaderContext } from "@/hooks/use-evidence";
import { refText } from "@/integrations/items/ladder";
import { isAvailableReference, type Visible } from "@/lib/item-reference";
import { readRetry } from "@/lib/panel-state";
import { hasText } from "@/lib/text";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

/** An observation link opens the result and filters the practice level to its work. */
export function observationLinkSearch(result: Pick<ResultList, "id" | "item">) {
	const filter = observationLinkFilter(result);
	return {
		observation: filter.observationId,
		observationQuery: filter.query,
		observationWork: filter.workId,
		observationOutcome: undefined,
		observationSince: undefined,
	};
}

export function OwnObservationDetail({
	workspaceSlug,
	resultId,
	practiceSlug,
	practice,
	onGuide,
	listed,
}: {
	listed?: ResultList;
	practice?: PracticeGroupDetail["practice"] | PracticeGroupDetail["described"];
	onGuide?: () => void;
	workspaceSlug: string;
	resultId: string;
	practiceSlug: string;
}) {
	const navigate = useNavigate();
	const canAsk = useConversationAnswers();
	const audience = use(EvidenceReaderContext);
	// The asked observation's own read fills this cache entry first; opening its row reuses it.
	const options = getOwnResultOptions({ path: { workspaceSlug, resultId } });
	const result = useQuery({ ...options, refetchOnMount: listed ? "always" : false });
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
	if (result.isPending || (listed && !result.isFetchedAfterMount)) {
		return <ObservationDetailSkeleton />;
	}
	// The own endpoint owns authorization. The destination also checks identity, so a stale or
	// incorrectly routed response never places another practice's words under this practice.
	if (
		result.data.id !== resultId ||
		result.data.practiceSlug !== practiceSlug ||
		(listed && (result.data.reviewId !== listed.reviewId || result.data.item.id !== listed.item.id))
	) {
		return (
			<p className="text-sm">
				{listed
					? "This observation does not match the entry in this review."
					: "This observation does not belong to this practice. Open it from its review."}
			</p>
		);
	}
	const observation = result.data;
	const { item } = observation;
	const { reference } = item;
	function askAboutObservation(open: Visible) {
		prefillConversationDraft(workspaceSlug, "What can I learn from this observation?");
		chooseSubject(workspaceSlug, {
			about: subjectAt(item.id, { part: `result:${resultId}` }),
			label: `an observation on ${refText(open, "named")}`,
		});
		void navigate({ to: "/w/$workspaceSlug/conversation", params: { workspaceSlug } });
	}
	return (
		<ReviewResultDetails
			// A question about work that the person cannot open is refused.
			onAsk={
				canAsk && isAvailableReference(reference) ? () => askAboutObservation(reference) : undefined
			}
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
										fromReview={listed !== undefined}
										earlier={result.data}
										problem={problem}
										link={link}
									/>
								))
					: undefined
			}
			practiceGuide={
				onGuide &&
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
			ownEvidence={audience?.workspaceSlug === workspaceSlug}
			result={result.data}
			renderFeedback={(feedback) => (
				<ObservationFeedback
					feedback={feedback}
					links={{
						// The practice level this observation is open in: its Feedback tab holds the card.
						// The observation stays the Observations tab's filter, as a review's link sets it, so
						// the way back to the tab finds it open again.
						practicePage: (feedbackId) =>
							listed ? (
								<Link
									to="/w/$workspaceSlug/practices"
									params={{ workspaceSlug }}
									search={{
										view: "yours",
										...detailSearch(practiceLevel(practiceSlug)),
										practiceTab: "feedback",
										feedbackCard: feedbackId,
									}}
								/>
							) : (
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
	fromReview,
	...props
}: Pick<ProblemFollowUpProps, "earlier" | "problem" | "link"> & {
	workspaceSlug: string;
	reader: string;
	fromReview: boolean;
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
						fromReview ? (
							<Link
								to="/w/$workspaceSlug/practices"
								params={{ workspaceSlug }}
								search={{
									view: "yours",
									...detailSearch(practiceLevel(later.practiceSlug)),
									practiceTab: "results",
									...observationLinkSearch(later),
								}}
							/>
						) : (
							<Link
								to="."
								resetScroll={false}
								search={(previous) => ({
									...previous,
									...observationLinkSearch(later),
									practiceTab: "results",
								})}
							/>
						)
					}
				>
					Open later observation
				</InlineLink>
			}
		/>
	);
}
