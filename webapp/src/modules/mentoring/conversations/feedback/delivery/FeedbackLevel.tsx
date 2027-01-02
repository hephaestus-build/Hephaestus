import type { ReactNode } from "react";
import { definitionFor } from "@/components/patterns/status/status-def";
import { address } from "@/lib/external-address";

import type {
	FeedbackCopy,
	FeedbackDecision,
	FeedbackFinding,
	FeedbackResponse,
	FeedbackSend,
	ReviewFeedbackDetail,
} from "@/api/types.gen";
import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { Section } from "@/components/patterns/page/Section";
import { SectionStack } from "@/components/patterns/page/SectionStack";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import {
	CodeBlock,
	CodeBlockActions,
	CodeBlockContent,
	CodeBlockHeader,
	CodeBlockTitle,
} from "@/components/ui/code-block";
import { CopyButton } from "@/components/ui/copy-button";
import { DrawerBody } from "@/components/ui/drawer";
import { codeCitationLocator } from "@/domain/evidence/evidence-source-defs";
import {
	copyCountsSentence,
	FEEDBACK_COPY_KIND_DEFS,
	copyStateDef,
	isPartialPackage,
} from "@/domain/feedback/feedback-copy-defs";
import { FEEDBACK_RESOLUTION_DEFS } from "@/domain/feedback/feedback-resolution-defs";
import {
	FEEDBACK_USEFULNESS_DEFS,
	UNKNOWN_USEFULNESS_DEF,
} from "@/domain/feedback/feedback-usefulness-defs";
import { ProviderLink } from "@/domain/items/ProviderLink";
import type { PanelState } from "@/lib/panel-state";
import { hasText } from "@/lib/text";
import {
	DELIVERY_STATE_DEFS,
	deliveryOutcome,
	withdrawalMark,
} from "@/modules/mentoring/conversations/delivery-state-defs";
import {
	FEEDBACK_DECISION_DEFS,
	feedbackDecisionReasonLabel,
} from "@/modules/mentoring/conversations/feedback-decision-defs";
import { feedbackDestinationDef } from "@/modules/mentoring/conversations/feedback-destination";
import { isEmptyFeedbackResponse } from "@/modules/mentoring/conversations/feedback-response";
import {
	anotherAccountLine,
	FEEDBACK_SEND_STATE_DEFS,
	feedbackNow,
	sendWords,
	writtenByAnotherAccount,
} from "@/modules/mentoring/conversations/feedback/delivery/feedback-send-defs";
import { WITHHOLDING_REASON_DEFS } from "@/modules/mentoring/conversations/feedback/delivery/withholding-defs";

import { LevelBodySkeleton } from "@/components/patterns/details/drawer/LevelBodySkeleton";
import { DescriptionList, DescriptionListRow } from "@/components/ui/description-list";
import { ItemReference } from "@/domain/items/ItemReference";
import { ReviewDayTime } from "@/domain/reviews/ReviewDayTime";
import { levelFoldKey } from "@/modules/reviews/history/shared/level-folds";
import {
	type SheetEvent,
	SheetHistory,
	SheetSection,
	SheetStatusLine,
	SheetTechnical,
	type TechnicalFact,
} from "@/modules/reviews/history/shared/RecordSheet";
import { reviewLevel } from "@/modules/reviews/history/shared/review-records";
import { ReviewActor } from "@/modules/reviews/history/shared/ReviewActor";
import { ReviewLevelHeader } from "@/modules/reviews/history/shared/ReviewLevelHeader";
import { developerLabel, ReviewPerson } from "@/modules/reviews/history/shared/ReviewPerson";
import { ReviewStatusMark } from "@/modules/reviews/review/shared/ReviewStatusMark";
import { FeedbackBody } from "./FeedbackBody";
import { FeedbackDestinationLabel } from "./FeedbackDestinationLabel";
import { ReviewPackage } from "./ReviewPackage";

type FeedbackRecord = ReviewFeedbackDetail;

export interface FeedbackLevelProps {
	nested?: boolean;
	path: LevelPath;
	feedback: PanelState<{ feedback: FeedbackRecord }>;
}

function inOrder(copies: readonly FeedbackCopy[]): FeedbackCopy[] {
	return [...copies].sort((a, b) => a.position - b.position);
}

/**
 * Who the feedback is for and where it goes, in the words of its row on the Feedback list. Never
 * its text: "What it says" shows that once.
 */
function feedbackTitle(feedback: FeedbackRecord): string {
	const where = feedbackDestinationDef(feedback).label;
	return feedback.person === null
		? `Feedback · ${where}`
		: `For ${developerLabel(feedback.person)} · ${where}`;
}

export function FeedbackLevel({ nested, path, feedback: state }: FeedbackLevelProps) {
	const feedback = state.status === "ready" ? state.feedback : undefined;
	const withdrawal = feedback && withdrawalMark(feedback);
	let flag: ReactNode;
	if (withdrawal !== undefined) {
		flag = <StatusBadge def={withdrawal} />;
	}
	const header = (
		<ReviewLevelHeader
			nested={nested}
			path={path}
			kind="feedback"
			loading={state.status === "loading"}
			chips={
				feedback && (
					<SheetStatusLine
						status={<ReviewStatusMark def={deliveryOutcome(feedback)} />}
						flag={flag}
						figure={
							isPartialPackage(feedback.copyCounts)
								? copyCountsSentence(feedback.copyCounts)
								: undefined
						}
						at={
							feedback.deliveredAt === null
								? { label: "composed", date: feedback.createdAt }
								: {
										label: feedback.state === "DELIVERED" ? "delivered" : "first appeared",
										date: feedback.deliveredAt,
									}
						}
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
						<SheetHistory events={feedbackHistory(record)} now={feedbackNow(record)} />
					</SheetSection>
					<SheetSection
						part="details"
						title="What it says"
						foldKey={levelFoldKey("feedback", "says")}
					>
						{record.copies.length > 0 ? (
							<ReviewPackage feedback={record} />
						) : (
							<FeedbackBody feedback={record} />
						)}
					</SheetSection>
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
						facts={feedbackTechnical(record)}
						foldKey={levelFoldKey("feedback", "technical")}
					/>
				</SectionStack>
			</DrawerBody>
		</>
	);
}

function FeedbackWhat({ feedback }: { feedback: FeedbackRecord }) {
	return (
		<DescriptionList variant="grid">
			<DescriptionListRow label="Developer">
				<ReviewPerson person={feedback.person} />
			</DescriptionListRow>
			<DescriptionListRow label="Destination">
				<FeedbackDestinationLabel feedback={feedback} />
			</DescriptionListRow>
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

function copyAnchor(copy: FeedbackCopy): string | undefined {
	if (!hasText(copy.path)) {
		return undefined;
	}
	if (copy.startLine === null) {
		return copy.path;
	}
	return codeCitationLocator({
		path: copy.path,
		startLine: copy.startLine,
		endLine: copy.endLine ?? undefined,
	});
}

function LastError({ error }: { error: string }) {
	return (
		<div className="mt-1 w-full">
			<CodeBlock size="sm" variant="destructive">
				<CodeBlockHeader>
					<CodeBlockTitle>Last error</CodeBlockTitle>
					<CodeBlockActions>
						<CopyButton value={error} aria-label="Copy last error" />
					</CodeBlockActions>
				</CodeBlockHeader>
				<CodeBlockContent wrap className="max-h-48">
					{error}
				</CodeBlockContent>
			</CodeBlock>
		</div>
	);
}

function feedbackHistory(feedback: FeedbackRecord): SheetEvent[] {
	const events: SheetEvent[] = [
		{ key: "composed", at: feedback.createdAt, title: "Composed" },
		...feedback.decisions.map(decisionEvent),
	];
	const { stopReason } = feedback;
	if (stopReason !== null && feedback.state !== "AWAITING_APPROVAL") {
		events.push({
			key: "stopped",
			at: undefined,
			title: definitionFor(DELIVERY_STATE_DEFS, feedback.state).label,
			detail: definitionFor(
				WITHHOLDING_REASON_DEFS,
				stopReason,
				"Unknown reason. Reload to check for an update.",
			),
		});
	}
	const onWork = feedback.destination === "ON_WORK";
	const receipts = onWork
		? inOrder(feedback.copies).flatMap((copy) => copyEvent(copy, stopReason) ?? [])
		: [];
	events.push(...receipts);
	if (feedback.deliveredAt !== null && receipts.length === 0) {
		events.push({ key: "delivered", at: feedback.deliveredAt, title: "Delivered" });
	}
	events.push(...feedback.sends.flatMap((send) => sendEvent(feedback, send) ?? []));
	return events;
}

function decisionEvent(decision: FeedbackDecision): SheetEvent {
	const { reasonCode, note } = decision;
	return {
		key: decision.id,
		at: decision.decidedAt,
		title: definitionFor(FEEDBACK_DECISION_DEFS, decision.action).label,
		by: <ReviewActor account={decision.actor} />,
		detail:
			reasonCode !== null || hasText(note) ? (
				<>
					{reasonCode !== null && (
						<span className="block">Reason: {feedbackDecisionReasonLabel(reasonCode)}</span>
					)}
					{hasText(note) && <span className="block whitespace-pre-wrap">Note: “{note}”</span>}
				</>
			) : undefined,
	};
}

function copyEvent(
	copy: FeedbackCopy,
	feedbackStopReason: FeedbackRecord["stopReason"],
): SheetEvent | undefined {
	const kind = definitionFor(FEEDBACK_COPY_KIND_DEFS, copy.kind).label;
	const anchor = copyAnchor(copy);
	const href = address(copy.externalUrl ?? undefined)?.href;
	const where = anchor === undefined ? undefined : <code className="break-all">{anchor}</code>;
	switch (copy.state) {
		case "PLANNED": {
			return undefined;
		}
		case "POSTED":
		case "RETRACTED": {
			return {
				key: copy.id,
				at: copy.postedAt ?? undefined,
				title: `${kind} posted`,
				detail: (
					<span className="flex flex-wrap items-center gap-x-2">
						{href === undefined ? (
							where
						) : (
							<ProviderLink href={href}>{where ?? "Comment"}</ProviderLink>
						)}
						{writtenByAnotherAccount(copy) ? (
							<span className="w-full">{anotherAccountLine(copy)}</span>
						) : (
							hasText(copy.lastError) && <LastError error={copy.lastError} />
						)}
					</span>
				),
			};
		}
		case "WRITE_STARTED":
		case "FAILED": {
			const def = copyStateDef(copy);
			return {
				key: copy.id,
				at: copy.writeStartedAt ?? undefined,
				title: `${kind} ${def.label.toLowerCase()}`,
				detail: (
					<>
						{where}
						<span className="block">{def.description}</span>
						{hasText(copy.lastError) && <LastError error={copy.lastError} />}
					</>
				),
			};
		}
		case "WITHHELD": {
			const reason = copy.stopReason;
			return {
				key: copy.id,
				at: undefined,
				title: `${kind} withheld`,
				detail: (
					<>
						{where}
						{reason !== null && reason !== feedbackStopReason && (
							<span className="block">
								{definitionFor(
									WITHHOLDING_REASON_DEFS,
									reason,
									"Unknown reason. Reload to check for an update.",
								)}
							</span>
						)}
					</>
				),
			};
		}
	}
}

function sendEvent(feedback: FeedbackRecord, send: FeedbackSend): SheetEvent | undefined {
	const words = sendWords(feedback, send);
	return (
		words && {
			key: `send-${send.action}`,
			at: send.updatedAt,
			title: words.title,
			detail: (
				<>
					<span className="block">
						{words.action} · {attemptsLabel(send.attemptCount)}
					</span>
					{words.note !== undefined && <span className="block">{words.note}</span>}
					{send.state === "UNCERTAIN" && (
						<span className="block">{FEEDBACK_SEND_STATE_DEFS.UNCERTAIN.description}</span>
					)}
					{words.nextAttempt && (
						<span className="block">
							Next attempt <ReviewDayTime at={send.nextAttemptAt} className="tabular-nums" />
						</span>
					)}
					{hasText(send.lastError) && <LastError error={send.lastError} />}
				</>
			),
		}
	);
}

function attemptsLabel(count: number): string {
	if (count === 0) {
		return "not tried yet";
	}
	return count === 1 ? "1 attempt" : `${count} attempts`;
}

function feedbackTechnical(feedback: FeedbackRecord): TechnicalFact[] {
	const facts: TechnicalFact[] = [
		{ label: "Feedback ID", value: <code>{feedback.id}</code>, copy: feedback.id },
		{ label: "Review ID", value: <code>{feedback.reviewId}</code>, copy: feedback.reviewId },
		{ label: "Delivery state", value: <code>{feedback.state}</code> },
	];
	if (feedback.stopReason !== null) {
		facts.push({ label: "Stop reason", value: <code>{feedback.stopReason}</code> });
	}
	if (hasText(feedback.replacesId)) {
		facts.push({
			label: "Replaces",
			value: <code>{feedback.replacesId}</code>,
			copy: feedback.replacesId,
		});
	}
	const copies = inOrder(feedback.copies);
	for (const copy of copies) {
		const ref = copy.externalRef;
		if (hasText(ref)) {
			const sameKind = copies.filter((other) => other.kind === copy.kind);
			const kind = definitionFor(FEEDBACK_COPY_KIND_DEFS, copy.kind).label;
			const label = sameKind.length === 1 ? kind : `${kind} ${sameKind.indexOf(copy) + 1}`;
			facts.push({ label: `${label} reference`, value: <code>{ref}</code>, copy: ref });
		}
	}
	return facts;
}
