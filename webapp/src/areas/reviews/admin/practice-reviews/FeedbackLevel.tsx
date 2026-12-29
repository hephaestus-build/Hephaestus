import { RotateCcwIcon, SearchCheckIcon } from "lucide-react";
import { Fragment, type ReactNode } from "react";
import { definitionFor } from "@/components/patterns/status/status-def";

import type {
	FeedbackBasis,
	FeedbackCopy,
	FeedbackDecision,
	FeedbackResponse,
	FeedbackSend,
	ReviewFeedbackDetail,
} from "@/api/types.gen";
import { FeedbackChecks } from "@/areas/reviews/practice-trace/FeedbackChecks";
import {
	DELIVERY_STATE_DEFS,
	deliveryOutcome,
	withdrawalMark,
} from "@/areas/reviews/vocabulary/delivery-state-defs";
import {
	FEEDBACK_DECISION_DEFS,
	feedbackDecisionReasonLabel,
} from "@/areas/reviews/vocabulary/feedback-decision-defs";
import { FEEDBACK_LOCATION_DEFS } from "@/areas/reviews/vocabulary/feedback-location-defs";
import {
	anotherAccountLine,
	FEEDBACK_SEND_STATE_DEFS,
	feedbackActions,
	feedbackNow,
	sendWords,
	writtenByAnotherAccount,
} from "@/areas/reviews/vocabulary/feedback-send-defs";
import { WITHHOLDING_REASON_DEFS } from "@/areas/reviews/vocabulary/withholding-defs";
import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { Section } from "@/components/patterns/page/Section";
import { SectionStack } from "@/components/patterns/page/SectionStack";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { UNVERIFIED_HISTORY_NOTE } from "@/components/practice-vocabulary/claim-currentness";
import { codeCitationLocator } from "@/components/practice-vocabulary/evidence-source-defs";
import {
	copyCountsSentence,
	FEEDBACK_COPY_KIND_DEFS,
	copyStateDef,
	isPartialPackage,
} from "@/components/practice-vocabulary/feedback-copy-defs";
import { FEEDBACK_RESOLUTION_DEFS } from "@/components/practice-vocabulary/feedback-resolution-defs";
import { isEmptyFeedbackResponse } from "@/components/practice-vocabulary/feedback-response";
import {
	FEEDBACK_USEFULNESS_DEFS,
	UNKNOWN_USEFULNESS_DEF,
} from "@/components/practice-vocabulary/feedback-usefulness-defs";
import { Button } from "@/components/ui/button";
import {
	CodeBlock,
	CodeBlockActions,
	CodeBlockContent,
	CodeBlockHeader,
	CodeBlockTitle,
} from "@/components/ui/code-block";
import { CopyButton } from "@/components/ui/copy-button";
import { DrawerBody, DrawerFooter } from "@/components/ui/drawer";
import { InlineLink } from "@/components/ui/inline-link";
import { DotSeparator } from "@/components/ui/separator";
import { accountName } from "@/lib/account-name";
import type { PanelState } from "@/lib/panel-state";
import { hasText } from "@/lib/text";

import { ReviewDayTime } from "@/areas/reviews/vocabulary/ReviewDayTime";
import { DescriptionList, DescriptionListRow } from "@/components/ui/description-list";
import { FeedbackBody } from "./FeedbackBody";
import { FeedbackLocationLabel } from "./FeedbackLocationLabel";
import { levelFoldKey } from "./level-folds";
import { LevelBodySkeleton } from "./LevelBodySkeleton";
import {
	ERASED_ACCOUNT,
	type SheetEvent,
	SheetHistory,
	SheetSection,
	SheetStatusLine,
	SheetTechnical,
	type TechnicalFact,
} from "./RecordSheet";
import { resultSummary } from "./result-words";
import { developerLabel } from "./review-format";
import { problemLevel, resultLevel } from "./review-levels";
import { ResultOutcome, ReviewStatusMark } from "./ReviewBadges";
import { ReviewItemLink } from "./ReviewItem";
import { ReviewLevelHeader } from "./ReviewLevelHeader";
import { ReviewPackage } from "./ReviewPackage";
import { ReviewPerson } from "./ReviewPerson";

type FeedbackRecord = ReviewFeedbackDetail;

export interface FeedbackLevelProps {
	nested?: boolean;
	path: LevelPath;
	feedback: PanelState<{ feedback: FeedbackRecord }>;
	/**
	 * Tries again to take comments off the work: those of withdrawn feedback whose removal the provider
	 * did not acknowledge, or those that rest on an observation marked as incorrect.
	 */
	onRetryRemoval: () => void;
	isRetryingRemoval: boolean;
	/**
	 * Asks the provider again whether a comment whose write was never confirmed appeared on the work.
	 * It posts nothing. Offered only while the post has finished with that write still unknown.
	 */
	onCheckDelivery: () => void;
	isCheckingDelivery: boolean;
}

function inOrder(copies: readonly FeedbackCopy[]): FeedbackCopy[] {
	return [...copies].sort((a, b) => a.position - b.position);
}

/**
 * Who the feedback is for and where it goes, in the words of its row on the Feedback list. Never
 * its text: "What it says" shows that once.
 */
function feedbackTitle(feedback: FeedbackRecord): string {
	const where = definitionFor(FEEDBACK_LOCATION_DEFS, feedback.location).label;
	return feedback.person === null
		? `Feedback · ${where}`
		: `For ${developerLabel(feedback.person)} · ${where}`;
}

export function FeedbackLevel({
	nested,
	path,
	feedback: state,
	onRetryRemoval,
	isRetryingRemoval,
	onCheckDelivery,
	isCheckingDelivery,
}: FeedbackLevelProps) {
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
			description={feedback?.item && <ReviewItemLink item={feedback.item} />}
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
	const actions = feedbackActions(record);
	// Both recoveries queue the feedback's one send, so while either is asked for, the other would
	// only be refused.
	const recovering = isCheckingDelivery || isRetryingRemoval;
	return (
		<>
			{header}
			<DrawerBody className="flex flex-col gap-8 pt-2">
				{record.unverifiedHistory && (
					<p className="text-sm text-muted-foreground">{UNVERIFIED_HISTORY_NOTE}</p>
				)}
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
						{record.basis.length > 0 ? (
							<FeedbackBasisList basis={record.basis} />
						) : (
							<p className="text-sm text-muted-foreground">{BASIS_NOT_LISTED}</p>
						)}
					</Section>
					{record.checks.length > 0 && (
						<Section
							level={3}
							size="lg"
							title="Checks"
							foldKey={levelFoldKey("feedback", "checks")}
							className="min-w-0"
						>
							<FeedbackChecks checks={record.checks} inChecksSection />
						</Section>
					)}
					<SheetTechnical
						facts={feedbackTechnical(record)}
						foldKey={levelFoldKey("feedback", "technical")}
					/>
				</SectionStack>
			</DrawerBody>
			{actions && (
				<DrawerFooter>
					{actions.checkDelivery && (
						<Button variant="outline" disabled={recovering} onClick={onCheckDelivery}>
							<SearchCheckIcon aria-hidden />
							Check delivery
						</Button>
					)}
					{actions.retryRemoval && (
						<Button variant="outline" disabled={recovering} onClick={onRetryRemoval}>
							<RotateCcwIcon aria-hidden />
							Retry removal
						</Button>
					)}
				</DrawerFooter>
			)}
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
				<FeedbackLocationLabel feedback={feedback} />
			</DescriptionListRow>
			{hasText(feedback.item?.title) && (
				<DescriptionListRow label="Work">
					<span className="break-words">{feedback.item.title}</span>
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

/** The server leaves out personal observations and does not say how many there are. */
const BASIS_NOT_LISTED = "No observations listed. Observations from personal reviews stay private.";

interface BasisResult {
	resultId: string;
	result: FeedbackBasis["result"];
	whole: boolean;
	problemIds: string[];
}

// Resting on a whole result and on problems of it are separate bases of one result, so the result
// is named once with each of them under it, in the order the feedback first names that result.
function basisByResult(basis: readonly FeedbackBasis[]): BasisResult[] {
	const results = new Map<string, BasisResult>();
	for (const entry of [...basis].sort((a, b) => a.ordinal - b.ordinal)) {
		const group = results.get(entry.resultId) ?? {
			resultId: entry.resultId,
			result: entry.result,
			whole: false,
			problemIds: [],
		};
		results.set(entry.resultId, group);
		if (entry.problemId === null) {
			group.whole = true;
		} else if (!group.problemIds.includes(entry.problemId)) {
			group.problemIds.push(entry.problemId);
		}
	}
	return [...results.values()];
}

/**
 * The results this feedback was written from, and whether it rests on the whole of each, on
 * problems of it, or on both. Each opens in this sheet's place; Back returns here.
 */
function FeedbackBasisList({ basis }: { basis: readonly FeedbackBasis[] }) {
	return (
		<ul aria-label="Based on" className="flex min-w-0 flex-col gap-3">
			{basisByResult(basis).map(({ resultId, result, whole, problemIds }) => {
				const summary = resultSummary(result);
				return (
					<li key={resultId} className="min-w-0 space-y-1">
						<ResultOutcome result={result} />
						<p className="text-sm font-medium break-words">
							<DetailStackLink
								entry={resultLevel(resultId)}
								single
								className="underline-offset-4 hover:underline"
							>
								{summary}
							</DetailStackLink>
						</p>
						<p className="text-xs text-muted-foreground">
							{result.practiceName}
							{whole && (
								<>
									<DotSeparator inline />
									The whole observation
								</>
							)}
							{problemIds.map((problemId, index) => {
								const label =
									index === 0
										? "One problem of this observation"
										: "Another problem of this observation";
								// Counts the problems this feedback rests on, not their place in the result.
								const reference =
									problemIds.length === 1
										? ""
										: ` (reference ${String(index + 1)} of ${String(problemIds.length)})`;
								return (
									<Fragment key={problemId}>
										<DotSeparator inline />
										<DetailStackLink
											entry={problemLevel(problemId)}
											single
											aria-label={`${label}: ${summary}${reference}`}
											className="underline-offset-4 hover:underline"
										>
											{label}
										</DetailStackLink>
									</Fragment>
								);
							})}
						</p>
					</li>
				);
			})}
		</ul>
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
		const stop = feedback.checks.find((check) => !check.allowed && check.reason === stopReason);
		events.push({
			key: "stopped",
			at: stop?.checkedAt,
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
		by: decision.actor === null ? ERASED_ACCOUNT : accountName(decision.actor),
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
	const where = anchor !== undefined && <code className="break-all">{anchor}</code>;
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
						{where}
						{hasText(copy.externalUrl) && (
							<InlineLink href={copy.externalUrl} external>
								Open the comment
							</InlineLink>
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
	for (const [index, entry] of [...feedback.basis]
		.sort((a, b) => a.ordinal - b.ordinal)
		.entries()) {
		const number = feedback.basis.length === 1 ? "" : ` ${String(index + 1)}`;
		facts.push({
			label: `Basis observation${number}`,
			value: <code>{entry.resultId}</code>,
			copy: entry.resultId,
		});
		if (entry.problemId !== null) {
			facts.push({
				label: `Basis problem${number}`,
				value: <code>{entry.problemId}</code>,
				copy: entry.problemId,
			});
		}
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
