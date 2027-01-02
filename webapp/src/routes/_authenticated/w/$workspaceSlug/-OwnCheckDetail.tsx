import { hashKey } from "@tanstack/react-query";
import { Link, useNavigate } from "@tanstack/react-router";
import { use } from "react";
import { detailSearch } from "@/components/patterns/details/drawer/detail-stack";

import { getOwnCheckOptions } from "@/api/@tanstack/react-query.gen";
import type { CheckDetail, CheckList } from "@/api/types.gen";
import { useConversationAnswers } from "@/app/shell/use-conversation-in-navigation";
import { prefillConversationDraft } from "@/areas/mentoring/conversations/composer-drafts";
import { CheckFeedback } from "@/areas/mentoring/conversations/feedback/CheckFeedback";
import type { PracticeGroupDetail } from "@/areas/mentoring/conversations/feedback/use-practice-group-detail";
import { chooseSubject, subjectAt } from "@/areas/mentoring/conversations/question-subject";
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
import { InlineLink } from "@/components/ui/inline-link";
import type { Visible } from "@/domain/items/item-reference";
import { refText } from "@/domain/items/ladder";
import { PracticeLead } from "@/domain/learning/PracticeLead";
import { practiceLevel } from "@/domain/navigation/practice-profile-address";
import { isAvailableReference } from "@/domain/navigation/reference-visibility";
import { EvidenceReaderContext } from "@/lib/hooks/use-evidence";
import type { PanelState } from "@/lib/panel-state";
import { hasText } from "@/lib/text";
import { useEvidenceRead } from "@/runtime/tanstack-query/use-evidence-read";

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

interface OwnCheckProps {
	listed?: CheckList;
	practice?: PracticeGroupDetail["practice"] | PracticeGroupDetail["described"];
	onGuide?: () => void;
	workspaceSlug: string;
	checkId: string;
	practiceSlug: string;
}

export function OwnCheckDetail(props: OwnCheckProps) {
	const { workspaceSlug, checkId } = props;
	const read = useEvidenceRead(getOwnCheckOptions({ path: { workspaceSlug, checkId } }));
	return <OwnCheckAnswer {...props} read={read} />;
}

/** The Check of a read that the caller made, so that a page and its open row read it once. */
export function OwnCheckAnswer({
	workspaceSlug,
	checkId,
	practiceSlug,
	practice,
	onGuide,
	listed,
	read,
}: OwnCheckProps & { read: PanelState<{ data: CheckDetail }> }) {
	const navigate = useNavigate();
	const canAsk = useConversationAnswers();
	const audience = use(EvidenceReaderContext);
	if (read.status === "error") {
		return <QueryErrorAlert {...read} title="We could not load this check" />;
	}
	if (read.status === "loading") {
		return <CheckDetailSkeleton />;
	}
	const check = read.data;
	// The own endpoint owns authorization. The destination also checks identity, so a stale or
	// incorrectly routed response never places another practice's words under this practice.
	if (
		check.id !== checkId ||
		check.practiceSlug !== practiceSlug ||
		(listed && (check.reviewId !== listed.reviewId || check.item.id !== listed.item.id))
	) {
		return (
			<p className="text-sm">
				{listed
					? "This check does not match the entry in this review."
					: "This check does not belong to this practice. Open it from its review."}
			</p>
		);
	}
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
	// A cached check from another row cannot answer whether this reader can still open the link.
	const read = useEvidenceRead({
		...getOwnCheckOptions({ path: { workspaceSlug, checkId: props.link.checkId } }),
		queryKeyHashFn: (key) => hashKey([key, reader, "follow-up"]),
	});
	if (read.status !== "ready") {
		return null;
	}
	const later = read.data;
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
