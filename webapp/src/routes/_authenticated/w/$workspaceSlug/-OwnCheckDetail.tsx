import { hashKey, useQuery } from "@tanstack/react-query";
import { Link, useNavigate } from "@tanstack/react-router";
import { use } from "react";
import { detailSearch } from "@/components/patterns/details/drawer/detail-stack";

import { getOwnCheckOptions } from "@/api/@tanstack/react-query.gen";
import type { CheckList } from "@/api/types.gen";
import { CheckFeedback } from "@/areas/mentoring/conversations/feedback/CheckFeedback";
import type { PracticeGroupDetail } from "@/areas/mentoring/hooks/use-practice-group-detail";
import { prefillConversationDraft } from "@/areas/mentoring/lib/composer-drafts";
import { chooseSubject, subjectAt } from "@/areas/mentoring/lib/question-subject";
import {
	ProblemFollowUp,
	type ProblemFollowUpProps,
} from "@/areas/reviews/checks/history/ProblemFollowUp";
import {
	CheckDetailSkeleton,
	ReviewCheckDetails,
} from "@/areas/reviews/checks/history/ReviewCheckRow";
import { checkLinkFilter } from "@/areas/reviews/checks/summary/check-filter";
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

/** A check link opens the check and filters the practice level to its work. */
export function checkLinkSearch(check: Pick<CheckList, "id" | "item">) {
	const filter = checkLinkFilter(check);
	return {
		check: filter.checkId,
		checkQuery: filter.query,
		checkWork: filter.workId,
		checkOutcome: undefined,
		checkSince: undefined,
	};
}

export function OwnCheckDetail({
	workspaceSlug,
	checkId,
	practiceSlug,
	practice,
	onGuide,
	listed,
}: {
	listed?: CheckList;
	practice?: PracticeGroupDetail["practice"] | PracticeGroupDetail["described"];
	onGuide?: () => void;
	workspaceSlug: string;
	checkId: string;
	practiceSlug: string;
}) {
	const navigate = useNavigate();
	const canAsk = useConversationAnswers();
	const audience = use(EvidenceReaderContext);
	// The asked check's own read fills this cache entry first; opening its row reuses it.
	const options = getOwnCheckOptions({ path: { workspaceSlug, checkId } });
	const query = useQuery({ ...options, refetchOnMount: listed ? "always" : false });
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	if (query.isError) {
		return (
			<QueryErrorAlert
				error={query.error}
				title="We could not load this check"
				{...readRetry(query)}
			/>
		);
	}
	if (query.isPending || (listed && !query.isFetchedAfterMount)) {
		return <CheckDetailSkeleton />;
	}
	// The own endpoint owns authorization. The destination also checks identity, so a stale or
	// incorrectly routed response never places another practice's words under this practice.
	if (
		query.data.id !== checkId ||
		query.data.practiceSlug !== practiceSlug ||
		(listed && (query.data.reviewId !== listed.reviewId || query.data.item.id !== listed.item.id))
	) {
		return (
			<p className="text-sm">
				{listed
					? "This check does not match the entry in this review."
					: "This check does not belong to this practice. Open it from its review."}
			</p>
		);
	}
	const check = query.data;
	const { item } = check;
	const { reference } = item;
	function askAboutCheck(open: Visible) {
		prefillConversationDraft(workspaceSlug, "What can I learn from this check?");
		chooseSubject(workspaceSlug, {
			about: subjectAt(item.id, { part: `check:${checkId}` }),
			label: `a check on ${refText(open, "named")}`,
		});
		void navigate({ to: "/w/$workspaceSlug/conversation", params: { workspaceSlug } });
	}
	return (
		<ReviewCheckDetails
			// A question about work that the person cannot open is refused.
			onAsk={canAsk && isAvailableReference(reference) ? () => askAboutCheck(reference) : undefined}
			followUp={
				audience?.workspaceSlug === workspaceSlug
					? (problem) =>
							check.followUps
								.filter(
									(link) =>
										link.priorProblemId === problem.id &&
										problem.checkId === checkId &&
										link.checkId !== checkId,
								)
								.map((link) => (
									<OwnFollowUp
										key={link.checkId}
										workspaceSlug={workspaceSlug}
										reader={audience.reader}
										fromReview={listed !== undefined}
										earlier={check}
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
			check={check}
			renderFeedback={(feedback) => (
				<CheckFeedback
					feedback={feedback}
					links={{
						// The practice level this check is open in: its Feedback tab holds the card.
						// The check stays the Checks tab's filter, as a review's link sets it, so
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
										...checkLinkSearch(check),
										practiceTab: "feedback",
										// The card this check's feedback became, which the tab shows and marks.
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
	const options = getOwnCheckOptions({ path: { workspaceSlug, checkId: props.link.checkId } });
	// A cached check from another row cannot answer whether this reader can still open the link.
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
									practiceTab: "checks",
									...checkLinkSearch(later),
								}}
							/>
						) : (
							<Link
								to="."
								resetScroll={false}
								search={(previous) => ({
									...previous,
									...checkLinkSearch(later),
									practiceTab: "checks",
								})}
							/>
						)
					}
				>
					Open later check
				</InlineLink>
			}
		/>
	);
}
