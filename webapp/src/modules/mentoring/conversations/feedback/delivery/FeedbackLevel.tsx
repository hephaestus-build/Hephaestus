import type { FeedbackFinding, FeedbackResponse, ReviewFeedbackDetail } from "@/api/types.gen";
import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { LevelBodySkeleton } from "@/components/patterns/details/drawer/LevelBodySkeleton";
import { Section } from "@/components/patterns/page/Section";
import { SectionStack } from "@/components/patterns/page/SectionStack";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { DescriptionList, DescriptionListRow } from "@/components/ui/description-list";
import { DrawerBody } from "@/components/ui/drawer";
import { FEEDBACK_RESOLUTION_DEFS } from "@/domain/feedback/feedback-resolution-defs";
import {
	FEEDBACK_USEFULNESS_DEFS,
	UNKNOWN_USEFULNESS_DEF,
} from "@/domain/feedback/feedback-usefulness-defs";
import { ItemReference } from "@/domain/items/ItemReference";
import { ProviderLink } from "@/domain/items/ProviderLink";
import type { PanelState } from "@/lib/panel-state";
import { hasText } from "@/lib/text";
import { isEmptyFeedbackResponse } from "@/modules/mentoring/conversations/feedback-response";
import { levelFoldKey } from "@/modules/reviews/history/shared/level-folds";
import {
	type SheetEvent,
	SheetHistory,
	SheetSection,
	SheetStatusLine,
	SheetTechnical,
} from "@/modules/reviews/history/shared/RecordSheet";
import { reviewLevel } from "@/modules/reviews/history/shared/review-records";
import { ReviewLevelHeader } from "@/modules/reviews/history/shared/ReviewLevelHeader";
import { developerLabel, ReviewPerson } from "@/modules/reviews/history/shared/ReviewPerson";
import { ReviewStatusMark } from "@/modules/reviews/review/shared/ReviewStatusMark";

import { FEEDBACK_DELIVERY_DEFS, feedbackDelivery } from "./feedback-delivery-defs";
import { FeedbackBody } from "./FeedbackBody";

export interface FeedbackLevelProps {
	nested?: boolean;
	path: LevelPath;
	feedback: PanelState<{ feedback: ReviewFeedbackDetail }>;
}

/** Who the feedback is for. "What it says" has its text. */
function feedbackTitle({ person }: ReviewFeedbackDetail): string {
	return person === null ? "Feedback" : `For ${developerLabel(person)}`;
}

export function FeedbackLevel({ nested, path, feedback: state }: FeedbackLevelProps) {
	const feedback = state.status === "ready" ? state.feedback : undefined;
	const header = (
		<ReviewLevelHeader
			nested={nested}
			path={path}
			kind="feedback"
			loading={state.status === "loading"}
			chips={
				feedback && (
					<SheetStatusLine
						status={<ReviewStatusMark def={feedbackDelivery(feedback)} />}
						at={{ label: "delivered", date: feedback.deliveredAt }}
					/>
				)
			}
			title={feedback && feedbackTitle(feedback)}
			description={feedback?.item && <ItemReference to={feedback.item.reference} level="placed" />}
		/>
	);

	if (state.status !== "ready") {
		return (
			<>
				{header}
				<DrawerBody className="pt-2">
					{state.status === "error" ? (
						<QueryErrorAlert
							error={state.error}
							title="We could not load this feedback"
							pending={state.pending}
							onRetry={state.onRetry}
						/>
					) : (
						<LevelBodySkeleton />
					)}
				</DrawerBody>
			</>
		);
	}

	const { feedback: record } = state;
	return (
		<>
			{header}
			<DrawerBody className="flex flex-col gap-8 pt-2">
				<SectionStack>
					<SheetSection part="what" foldKey={levelFoldKey("feedback", "what")}>
						<FeedbackWhat feedback={record} />
					</SheetSection>
					<SheetSection part="state" foldKey={levelFoldKey("feedback", "state")}>
						<SheetHistory events={feedbackHistory(record)} />
					</SheetSection>
					{!record.withdrawn && (
						<SheetSection
							part="details"
							title="What it says"
							foldKey={levelFoldKey("feedback", "says")}
						>
							<FeedbackBody body={record.body} />
						</SheetSection>
					)}
					{record.response !== null && !isEmptyFeedbackResponse(record.response) && (
						<Section
							level={3}
							size="lg"
							title="Answer"
							foldKey={levelFoldKey("feedback", "answer")}
							className="min-w-0"
						>
							<FeedbackAnswer response={record.response} />
						</Section>
					)}
					<Section
						level={3}
						size="lg"
						title="Based on"
						foldKey={levelFoldKey("feedback", "based-on")}
						className="min-w-0"
					>
						<FeedbackBasis finding={record.finding} reviewId={record.reviewId} />
					</Section>
					<SheetTechnical
						facts={[
							{ label: "Feedback ID", value: <code>{record.id}</code>, copy: record.id },
							{ label: "Review ID", value: <code>{record.reviewId}</code>, copy: record.reviewId },
							{
								label: "Comment reference",
								value: <code>{record.externalRef}</code>,
								copy: record.externalRef,
							},
						]}
						foldKey={levelFoldKey("feedback", "technical")}
					/>
				</SectionStack>
			</DrawerBody>
		</>
	);
}

function FeedbackWhat({ feedback }: { feedback: ReviewFeedbackDetail }) {
	return (
		<DescriptionList variant="grid">
			<DescriptionListRow label="Developer">
				<ReviewPerson person={feedback.person} />
			</DescriptionListRow>
			{feedback.externalUrl !== null && (
				<DescriptionListRow label="Comment">
					<ProviderLink href={feedback.externalUrl}>Open the comment</ProviderLink>
				</DescriptionListRow>
			)}
		</DescriptionList>
	);
}

/** What the developer answered, with their note. */
function FeedbackAnswer({ response }: { response: FeedbackResponse }) {
	const { resolution, usefulness, comment } = response;
	return (
		<div className="flex flex-col gap-2 text-sm">
			<div className="flex flex-wrap items-center gap-2">
				{resolution !== undefined && (
					<StatusBadge def={definitionFor(FEEDBACK_RESOLUTION_DEFS, resolution)} />
				)}
				{usefulness !== undefined && (
					<StatusBadge
						def={definitionFor(FEEDBACK_USEFULNESS_DEFS, usefulness, UNKNOWN_USEFULNESS_DEF)}
					/>
				)}
			</div>
			{hasText(comment) && <q className="break-words whitespace-pre-wrap">{comment}</q>}
		</div>
	);
}

/** What the review found, the practices behind it, and the questions whose answers it explains. */
function FeedbackBasis({ finding, reviewId }: { finding: FeedbackFinding; reviewId: string }) {
	return (
		<div className="flex min-w-0 flex-col gap-3 text-sm">
			{finding.statement === null ? (
				<p className="text-muted-foreground">
					What the review found is hidden because you can’t open this work now.
				</p>
			) : (
				<p className="font-medium break-words whitespace-pre-wrap">{finding.statement}</p>
			)}
			{finding.practices.length > 0 && (
				<p className="break-words text-muted-foreground">
					{finding.practices.map((practice) => practice.name).join(", ")}
				</p>
			)}
			{finding.checks.length > 0 && (
				<DescriptionList aria-label="Questions" variant="compact" size="sm">
					{finding.checks.map((check) => (
						<DescriptionListRow key={check.id} label={check.question}>
							{check.answer ?? "No answer"}
						</DescriptionListRow>
					))}
				</DescriptionList>
			)}
			<p>
				<DetailStackLink
					entry={reviewLevel(reviewId)}
					single
					className="underline-offset-4 hover:underline"
				>
					Open the review
				</DetailStackLink>
			</p>
		</div>
	);
}

function feedbackHistory({ deliveredAt, withdrawn }: ReviewFeedbackDetail): SheetEvent[] {
	const { DELIVERED, WITHDRAWN } = FEEDBACK_DELIVERY_DEFS;
	const delivered = { key: "delivered", at: deliveredAt, title: DELIVERED.label };
	// The server does not say when Hephaestus took a comment back.
	return withdrawn
		? [delivered, { key: "withdrawn", at: undefined, title: WITHDRAWN.label }]
		: [delivered];
}
