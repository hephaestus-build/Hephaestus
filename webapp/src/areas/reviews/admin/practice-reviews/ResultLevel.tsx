import { BadgeCheckIcon, CircleSlashIcon, Undo2Icon } from "lucide-react";
import { use, type ReactNode } from "react";
import { EvidenceOrigin } from "@/areas/reviews/vocabulary/evidence-origin";
import { ReviewLink } from "@/components/patterns/details/ReviewLink";
import { definitionFor } from "@/components/patterns/status/status-def";

import { cn } from "cn";
import type {
	EvidenceCitation,
	OpenQuestion,
	ResultMark,
	ReviewBoundFeedback,
	ReviewResultDetail,
} from "@/api/types.gen";
import { ProblemList } from "@/areas/reviews/practice-problems/ProblemList";
import { deliveryOutcome, withdrawalMark } from "@/areas/reviews/vocabulary/delivery-state-defs";
import {
	REMOVE_MARK_ACTION,
	RESULT_MARK_ACTIONS,
	RESULT_MARK_DEFS,
	type ResultMarkKind,
} from "@/areas/reviews/vocabulary/result-mark-defs";
import {
	UNTRUSTED_MARKDOWN_PROSE,
	UntrustedMarkdown,
} from "@/components/patterns/content/UntrustedMarkdown";
import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { Section } from "@/components/patterns/page/Section";
import { SectionStack } from "@/components/patterns/page/SectionStack";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { currentnessCopy } from "@/components/practice-vocabulary/claim-currentness";
import { FEEDBACK_DESTINATION_DEFS } from "@/components/practice-vocabulary/feedback-destination-defs";
import { NotReadNote } from "@/components/practice-vocabulary/NotReadNote";
import { observationSummaryText } from "@/components/practice-vocabulary/observation-summary";
import { REVIEW_ORIGIN_DEFS } from "@/components/practice-vocabulary/review-origin-defs";
import { WrittenByHephaestusNote } from "@/components/practice-vocabulary/WrittenByHephaestusNote";
import { Badge } from "@/components/ui/badge";
import { DrawerBody, DrawerFooter } from "@/components/ui/drawer";
import { InlineLink } from "@/components/ui/inline-link";
import { formatDate } from "@/lib/dates";
import type { PanelState } from "@/lib/panel-state";
import { hasText } from "@/lib/text";

import { ResultEvidence } from "@/areas/reviews/vocabulary/ResultEvidence";
import { DescriptionList, DescriptionListRow } from "@/components/ui/description-list";
import { additionalEvidence, CitationEvidence } from "@/integrations/citations/CitationEvidence";
import { ItemReference } from "@/integrations/items/ItemReference";
import { type CorrectionReasonCopy, CorrectionReasonPopover } from "./CorrectionReason";
import { levelFoldKey } from "./level-folds";
import { LevelBodySkeleton } from "./LevelBodySkeleton";
import {
	ReviewActor,
	type SheetEvent,
	SheetHistory,
	SheetSection,
	SheetStatusLine,
	SheetTechnical,
} from "./RecordSheet";
import { RESULT_WORDS_UNAVAILABLE } from "./result-words";
import { feedbackLevel, practiceLevel, problemLevel } from "./review-levels";
import { ResultOutcome } from "./ReviewBadges";
import { ReviewLevelHeader } from "./ReviewLevelHeader";
import { WorkflowFacts } from "./WorkflowFacts";

const HIDDEN_EVIDENCE = "The evidence of this observation is hidden.";
const WITHHELD_EVIDENCE = "The evidence of this observation was withheld.";

const RESULT_END_SENTENCES: Record<NonNullable<ReviewResultDetail["endReason"]>, string> = {
	REPLACED: "A later review of the same work replaced it.",
	OUTRANKED: "A review ordered later already held the current observation, so this one is history.",
	WORK_CHANGED: "The work changed after this observation.",
	REPAIRED: "A later review found the work repaired.",
	REMOVED: "The work it is about was removed.",
};

export interface ResultLevelProps {
	workspaceSlug: string;
	nested?: boolean;
	path: LevelPath;
	result: PanelState<{ result: ReviewResultDetail }>;
	/**
	 * Marks the result with the admin's reason. Settles when the server has answered; the form keeps
	 * the reason until it succeeded.
	 */
	marks: {
		onMark: (kind: ResultMarkKind, reason: string) => Promise<unknown>;
		onRemoveMark: (markId: string, reason: string) => Promise<unknown>;
		pending: boolean;
	};
}

function activeMark(result: ReviewResultDetail, kind: ResultMarkKind): ResultMark | undefined {
	return result.marks.find((mark) => mark.kind === kind && mark.removedAt === null);
}

function resultFlag(result: ReviewResultDetail): ReactNode {
	const mark = activeMark(result, "INCORRECT") ?? activeMark(result, "ACCEPTED");
	const currentness = currentnessCopy(result);
	if (!mark && !currentness) {
		return undefined;
	}
	return (
		<>
			{mark && <StatusBadge def={definitionFor(RESULT_MARK_DEFS, mark.kind)} />}
			{currentness && <Badge variant={currentness.badgeVariant}>{currentness.badge}</Badge>}
		</>
	);
}

// A developer's answers to feedback, a disagreement included, stay theirs (ADR 0164).
export function ResultLevel({
	workspaceSlug,
	nested,
	path,
	result: state,
	marks,
}: ResultLevelProps) {
	const result = state.status === "ready" ? state.result : undefined;
	const header = (
		<ReviewLevelHeader
			nested={nested}
			path={path}
			kind="result"
			loading={state.status === "loading"}
			chips={
				result && (
					<SheetStatusLine
						status={<ResultOutcome result={result} problems={result.problems.length} />}
						flag={resultFlag(result)}
						at={{ label: "recorded", date: result.recordedAt }}
					/>
				)
			}
			title={
				result &&
				observationSummaryText({ summary: result.summary, withheld: result.evidenceHidden })
			}
			description={
				result && (
					<>
						<InlineLink
							tone="prose"
							render={<DetailStackLink entry={practiceLevel(result.practiceSlug)} single />}
						>
							{result.practiceName}
						</InlineLink>
						{!result.evidenceHidden && <ItemReference to={result.item.reference} level="placed" />}
					</>
				)
			}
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
							title="We could not load this observation"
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

	const { result: record } = state;
	const problems = record.evidenceHidden
		? record.problems.map((problem) => ({
				...problem,
				explanation: null,
				nextStep: null,
				citations: [],
			}))
		: record.problems;
	const openQuestions = record.evidenceHidden ? [] : (record.evidence?.openQuestions ?? []);
	const incorrect = activeMark(record, "INCORRECT");
	const accepted = activeMark(record, "ACCEPTED");
	const mark = incorrect ?? accepted;
	const explanation = record.evidenceHidden ? null : record.explanation;
	const { citations, explanationAt } = additionalEvidence(
		record.evidenceHidden ? [] : (record.evidence?.citations ?? []),
		problems,
	);
	const reason = hasText(explanation) && (
		<Section level={4} size="sm" title="Why this observation">
			<div className={cn(UNTRUSTED_MARKDOWN_PROSE, "text-sm")}>
				<UntrustedMarkdown headingLevel={5}>{explanation}</UntrustedMarkdown>
			</div>
		</Section>
	);

	return (
		<EvidenceOrigin value={record.item.reference}>
			{header}
			<DrawerBody className="pt-2">
				<SectionStack>
					<SheetSection part="details" foldKey={levelFoldKey("result", "details")}>
						<div className="space-y-6">
							{mark && (
								<p className="text-sm wrap-anywhere">
									<strong className="font-medium">
										<ReviewActor account={mark.createdBy} />
									</strong>{" "}
									“{mark.reason}”
								</p>
							)}
							{!record.evidenceHidden && <NotReadNote notRead={record.notRead} />}
							{explanationAt === undefined && reason}
							{problems.length > 0 && (
								<Section level={4} size="sm" title="Problems">
									<ProblemList
										numbered={problems.length > 1}
										originalSuggestion={incorrect !== undefined || record.currentness !== "CURRENT"}
										problems={problems}
										open={problemLevel}
										evidence={(problem, note) => (
											<ResultEvidence
												citations={problem.citations}
												hidden={record.evidenceHidden}
												headingLevel={5}
											>
												{explanationAt === "problem" && explanation !== problem.explanation ? (
													<div className="space-y-3">
														{reason}
														{note}
													</div>
												) : (
													note
												)}
											</ResultEvidence>
										)}
									/>
								</Section>
							)}
							{openQuestions.length > 0 && (
								<Section level={4} size="sm" title="Open questions">
									<ul aria-label="Open questions" className="space-y-4 text-sm">
										{openQuestions.map((question, index) => (
											<OpenQuestionItem
												key={`${question.openQuestion}:${index}`}
												question={question}
											/>
										))}
									</ul>
								</Section>
							)}
							{(hasText(explanation) || problems.length > 0 || openQuestions.length > 0) && (
								<WrittenByHephaestusNote className="text-sm" />
							)}
							{/* A not met result's passages are its problems'. Its own section stands only when it
						    cites something of its own, or when nothing else on the sheet would say that
						    nothing was quoted. Hidden evidence is neither: the server sends none of it. A
						    readable result without evidence had it withheld, such as by a person's erasure,
						    which is not a claim that nothing was quoted. A Does not apply proven by its
						    Applies when check quotes nothing: its explanation is its reason, so no section
						    says that nothing was quoted. */}
							<EvidenceSection result={record} citations={citations}>
								{explanationAt === "result" && reason}
							</EvidenceSection>
							{/* Only what the record holds: none listed is no claim that none was written. */}
							{record.feedback.length > 0 && (
								<Section level={4} size="sm" title="Feedback">
									<ResultFeedback feedback={record.feedback} />
								</Section>
							)}
						</div>
					</SheetSection>

					<SheetSection part="what" foldKey={levelFoldKey("result", "what")}>
						<DescriptionList variant="grid">
							<DescriptionListRow label="Review">
								<InlineLink
									render={
										<ReviewLink
											workspaceSlug={workspaceSlug}
											reviewId={record.reviewId}
											view="workspace"
										/>
									}
								>
									Open the review that recorded it
								</InlineLink>
							</DescriptionListRow>
							<DescriptionListRow label="Started by">
								<span className="space-y-0.5">
									<span className="block">
										{definitionFor(REVIEW_ORIGIN_DEFS, record.origin).label}
									</span>
									<span className="block text-muted-foreground">
										{definitionFor(REVIEW_ORIGIN_DEFS, record.origin).description}
									</span>
								</span>
							</DescriptionListRow>
						</DescriptionList>
						{record.facts !== null && !record.evidenceHidden && (
							<WorkflowFacts facts={record.facts} />
						)}
					</SheetSection>

					<SheetSection part="state" foldKey={levelFoldKey("result", "state")}>
						<SheetHistory events={resultHistory(record)} now={resultNow(record)} />
					</SheetSection>

					<SheetTechnical
						defaultOpen={false}
						foldKey={levelFoldKey("result", "technical")}
						facts={[
							{ label: "Observation ID", value: <code>{record.id}</code>, copy: record.id },
							{ label: "Review ID", value: <code>{record.reviewId}</code>, copy: record.reviewId },
							{
								label: "Practice version",
								value:
									record.practiceVersionNumber === null
										? "—"
										: String(record.practiceVersionNumber),
							},
							...(!record.evidenceHidden && record.itemVersion !== null
								? [{ label: "Version", value: <code>{record.itemVersion}</code> }]
								: []),
							{ label: "Currentness", value: <code>{record.currentness}</code> },
						]}
					/>
				</SectionStack>
			</DrawerBody>
			{/* Keyed, so marking or unmarking keeps its trigger, and with it the focus the popover gives back. */}
			<DrawerFooter>
				<fieldset className="min-w-0">
					<legend className="mb-2 text-sm text-muted-foreground">
						Observation from {formatDate(record.recordedAt)}
						{problems.length > 1 && <> · All {problems.length} problems</>}
					</legend>
					<div className="flex flex-wrap gap-2">
						{incorrect === undefined && (
							<MarkPopover key="ACCEPTED" kind="ACCEPTED" active={accepted} marks={marks} />
						)}
						<MarkPopover key="INCORRECT" kind="INCORRECT" active={incorrect} marks={marks} />
					</div>
				</fieldset>
			</DrawerFooter>
		</EvidenceOrigin>
	);
}

function EvidenceSection({
	result,
	citations,
	children,
}: {
	result: ReviewResultDetail;
	citations: EvidenceCitation[];
	children: ReactNode;
}): ReactNode {
	if (result.evidenceHidden) {
		return (
			<Section level={4} size="sm" title="Evidence">
				<p className="text-sm text-muted-foreground">
					{result.summary === null ? RESULT_WORDS_UNAVAILABLE : HIDDEN_EVIDENCE}
				</p>
			</Section>
		);
	}
	if (result.evidence === null) {
		if (result.problems.length > 0) {
			return null;
		}
		return (
			<Section level={4} size="sm" title="Evidence">
				<p className="text-sm text-muted-foreground">{WITHHELD_EVIDENCE}</p>
			</Section>
		);
	}
	const { inapplicability } = result.evidence;
	if (citations.length === 0 && (result.problems.length > 0 || inapplicability)) {
		return null;
	}
	return (
		<Section level={4} size="sm" title="Evidence">
			<ResultEvidence citations={citations} headingLevel={5}>
				{children}
			</ResultEvidence>
		</Section>
	);
}

/**
 * The feedback written from this result: where each went and how far it got. Each opens its own
 * sheet in this one's place, where its full delivery story and any reason it stopped are; Back
 * returns here.
 */
function ResultFeedback({ feedback }: { feedback: readonly ReviewBoundFeedback[] }) {
	return (
		<ul aria-label="Feedback written from this observation" className="flex min-w-0 flex-col gap-2">
			{feedback.map((entry) => {
				const destination = definitionFor(FEEDBACK_DESTINATION_DEFS, entry.destination).label;
				// The bound record carries no stop reason, so a refined state reads as its base state.
				const facts = { ...entry, stopReason: null };
				const delivery = deliveryOutcome(facts);
				const withdrawal = withdrawalMark(facts);
				return (
					<li key={entry.id} className="flex min-w-0 flex-wrap items-center gap-2 text-sm">
						<DetailStackLink
							entry={feedbackLevel(entry.id)}
							single
							aria-label={
								withdrawal === undefined
									? `${destination}, ${delivery.label}`
									: `${destination}, ${delivery.label}, ${withdrawal.label.toLowerCase()}`
							}
							className="font-medium underline-offset-4 hover:underline"
						>
							{destination}
						</DetailStackLink>
						{withdrawal !== undefined && <StatusBadge def={withdrawal} />}
						{withdrawal !== undefined && entry.state === "DELIVERED" ? (
							<span className="text-xs text-muted-foreground">
								Previously {delivery.label.toLowerCase()}
								{entry.deliveredAt && ` on ${formatDate(entry.deliveredAt)}`}
							</span>
						) : (
							<StatusBadge def={delivery} />
						)}
					</li>
				);
			})}
		</ul>
	);
}

export function resultHistory(result: ReviewResultDetail): SheetEvent[] {
	const events: SheetEvent[] = [{ key: "recorded", at: result.recordedAt, title: "Recorded" }];
	for (const mark of result.marks) {
		events.push({
			key: mark.id,
			at: mark.createdAt,
			title: definitionFor(RESULT_MARK_DEFS, mark.kind).label,
			by: mark.createdBy,
			detail: `Reason: “${mark.reason}”`,
		});
		if (mark.removedAt !== null) {
			events.push({
				key: `${mark.id}-removed`,
				at: mark.removedAt,
				title: "Mark removed",
				by: mark.removedBy,
				detail: hasText(mark.removalReason) ? `Reason: “${mark.removalReason}”` : undefined,
			});
		}
	}
	if (result.endedAt !== null && result.endReason !== null) {
		events.push({
			key: "ended",
			at: result.endedAt,
			title: "No longer current",
			detail: RESULT_END_SENTENCES[result.endReason],
		});
	}
	return events;
}

function resultNow(result: ReviewResultDetail): ReactNode {
	if (activeMark(result, "INCORRECT") !== undefined) {
		return RESULT_MARK_DEFS.INCORRECT.description;
	}
	return currentnessCopy(result)?.description;
}

// Open questions identify uncertainty; they cannot become feedback claims.
function OpenQuestionItem({ question }: { question: OpenQuestion }) {
	const reference = use(EvidenceOrigin);
	return (
		<li className="space-y-1 break-words">
			<p className="font-medium">{question.openQuestion}</p>
			<p className="text-muted-foreground">Would settle it: {question.wouldSettleIt}</p>
			{question.citation && (
				<CitationEvidence citations={[question.citation]} reference={reference} />
			)}
		</li>
	);
}

const MARK_COPY: Record<ResultMarkKind, CorrectionReasonCopy> = {
	INCORRECT: {
		trigger: RESULT_MARK_ACTIONS.INCORRECT,
		title: "Mark this observation incorrect",
		description:
			"The review record stays as it was. Its pending feedback stops, and the developer sees your reason next to the observation.",
		placeholder: "What the observation got wrong…",
	},
	ACCEPTED: {
		trigger: RESULT_MARK_ACTIONS.ACCEPTED,
		title: "Mark this observation accepted",
		description: "It records that the observation is right. No feedback changes.",
		placeholder: "Why the observation is right…",
	},
};

const REMOVE_COPY: Record<ResultMarkKind, CorrectionReasonCopy> = {
	INCORRECT: {
		trigger: REMOVE_MARK_ACTION,
		title: "Remove the incorrect mark",
		description:
			"The observation counts again. A comment that left the work because of the mark does not come back by itself.",
		placeholder: "Why the observation was right after all…",
	},
	ACCEPTED: {
		trigger: REMOVE_MARK_ACTION,
		title: "Remove the accepted mark",
		description: "The observation goes back to the open lists. No feedback changes.",
		placeholder: "Why the observation is no longer accepted…",
	},
};

function MarkPopover({
	kind,
	active,
	marks: { pending, onMark, onRemoveMark },
}: {
	kind: ResultMarkKind;
	active: ResultMark | undefined;
	marks: ResultLevelProps["marks"];
}) {
	if (active !== undefined) {
		return (
			<CorrectionReasonPopover
				copy={REMOVE_COPY[kind]}
				icon={Undo2Icon}
				destructive={false}
				name={`result-${kind.toLowerCase()}-removal-reason`}
				disabled={pending}
				onSubmit={async (reason) => onRemoveMark(active.id, reason)}
			/>
		);
	}
	return (
		<CorrectionReasonPopover
			copy={MARK_COPY[kind]}
			icon={kind === "INCORRECT" ? CircleSlashIcon : BadgeCheckIcon}
			destructive={kind === "INCORRECT"}
			name={`result-${kind.toLowerCase()}-reason`}
			disabled={pending}
			onSubmit={async (reason) => onMark(kind, reason)}
		/>
	);
}
