import { BadgeCheckIcon, CircleSlashIcon, Undo2Icon } from "lucide-react";
import { use, type ReactNode } from "react";
import { EvidenceOrigin } from "@/areas/reviews/vocabulary/evidence-origin";
import { ReviewLink } from "@/components/patterns/details/ReviewLink";
import { definitionFor } from "@/components/patterns/status/status-def";

import { cn } from "cn";
import type {
	EvidenceCitation,
	OpenQuestion,
	CheckMark,
	ReviewBoundFeedback,
	ReviewCheckDetail,
} from "@/api/types.gen";
import { ProblemList } from "@/areas/reviews/practice-problems/ProblemList";
import {
	REMOVE_MARK_ACTION,
	CHECK_MARK_ACTIONS,
	CHECK_MARK_DEFS,
	type CheckMarkKind,
} from "@/areas/reviews/vocabulary/check-mark-defs";
import { deliveryOutcome, withdrawalMark } from "@/areas/reviews/vocabulary/delivery-state-defs";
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
import { checkSummaryText } from "@/components/practice-vocabulary/check-summary";
import { currentnessCopy } from "@/components/practice-vocabulary/claim-currentness";
import { FEEDBACK_DESTINATION_DEFS } from "@/components/practice-vocabulary/feedback-destination-defs";
import { NotReadNote } from "@/components/practice-vocabulary/NotReadNote";
import { REVIEW_ORIGIN_DEFS } from "@/components/practice-vocabulary/review-origin-defs";
import { WrittenByHephaestusNote } from "@/components/practice-vocabulary/WrittenByHephaestusNote";
import { Badge } from "@/components/ui/badge";
import { DrawerBody, DrawerFooter } from "@/components/ui/drawer";
import { InlineLink } from "@/components/ui/inline-link";
import { formatDate } from "@/lib/dates";
import type { PanelState } from "@/lib/panel-state";
import { hasText } from "@/lib/text";

import { CheckEvidence } from "@/areas/reviews/vocabulary/CheckEvidence";
import { DescriptionList, DescriptionListRow } from "@/components/ui/description-list";
import { additionalEvidence, CitationEvidence } from "@/integrations/citations/CitationEvidence";
import { ItemReference } from "@/integrations/items/ItemReference";
import { CHECK_WORDS_UNAVAILABLE } from "./check-words";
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
import { feedbackLevel, practiceLevel, problemLevel } from "./review-levels";
import { CheckOutcome } from "./ReviewBadges";
import { ReviewLevelHeader } from "./ReviewLevelHeader";
import { WorkflowFacts } from "./WorkflowFacts";

const HIDDEN_EVIDENCE = "The evidence of this check is hidden.";
const WITHHELD_EVIDENCE = "The evidence of this check was withheld.";

export interface CheckLevelProps {
	workspaceSlug: string;
	nested?: boolean;
	path: LevelPath;
	check: PanelState<{ check: ReviewCheckDetail }>;
	/**
	 * Marks the check with the admin's reason. Settles when the server has answered; the form keeps
	 * the reason until it succeeded.
	 */
	marks: {
		onMark: (kind: CheckMarkKind, reason: string) => Promise<unknown>;
		onRemoveMark: (markId: string, reason: string) => Promise<unknown>;
		pending: boolean;
	};
}

function activeMark(check: ReviewCheckDetail, kind: CheckMarkKind): CheckMark | undefined {
	return check.marks.find((mark) => mark.kind === kind && mark.removedAt === null);
}

function resultFlag(check: ReviewCheckDetail): ReactNode {
	const mark = activeMark(check, "INCORRECT") ?? activeMark(check, "ACCEPTED");
	const currentness = currentnessCopy(check);
	if (!mark && !currentness) {
		return undefined;
	}
	return (
		<>
			{mark && <StatusBadge def={definitionFor(CHECK_MARK_DEFS, mark.kind)} />}
			{currentness && <Badge variant={currentness.badgeVariant}>{currentness.badge}</Badge>}
		</>
	);
}

// A developer's answers to feedback, a disagreement included, stay theirs (ADR 0164).
export function CheckLevel({ workspaceSlug, nested, path, check: state, marks }: CheckLevelProps) {
	const check = state.status === "ready" ? state.check : undefined;
	const header = (
		<ReviewLevelHeader
			nested={nested}
			path={path}
			kind="check"
			loading={state.status === "loading"}
			chips={
				check && (
					<SheetStatusLine
						status={<CheckOutcome check={check} problems={check.problems.length} />}
						flag={resultFlag(check)}
						at={{ label: "recorded", date: check.recordedAt }}
					/>
				)
			}
			title={check && checkSummaryText({ summary: check.summary, withheld: check.evidenceHidden })}
			description={
				check && (
					<>
						<InlineLink
							tone="prose"
							render={<DetailStackLink entry={practiceLevel(check.practiceSlug)} single />}
						>
							{check.practiceName}
						</InlineLink>
						{!check.evidenceHidden && <ItemReference to={check.item.reference} level="placed" />}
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
							title="We could not load this check"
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

	const { check: record } = state;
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
		<Section level={4} size="sm" title="Why this check">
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
					<SheetSection part="details" foldKey={levelFoldKey("check", "details")}>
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
											<CheckEvidence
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
											</CheckEvidence>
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
							{/* A not met check's passages are its problems'. Its own section stands only when it
						    cites something of its own, or when nothing else on the sheet would say that
						    nothing was quoted. Hidden evidence is neither: the server sends none of it. A
						    readable check without evidence had it withheld, such as by a person's erasure,
						    which is not a claim that nothing was quoted. A Does not apply proven by its
						    Applies when check quotes nothing: its explanation is its reason, so no section
						    says that nothing was quoted. */}
							<EvidenceSection check={record} citations={citations}>
								{explanationAt === "check" && reason}
							</EvidenceSection>
							{/* Only what the record holds: none listed is no claim that none was written. */}
							{record.feedback.length > 0 && (
								<Section level={4} size="sm" title="Feedback">
									<ResultFeedback feedback={record.feedback} />
								</Section>
							)}
						</div>
					</SheetSection>

					<SheetSection part="what" foldKey={levelFoldKey("check", "what")}>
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

					<SheetSection part="state" foldKey={levelFoldKey("check", "state")}>
						<SheetHistory events={resultHistory(record)} now={resultNow(record)} />
					</SheetSection>

					<SheetTechnical
						defaultOpen={false}
						foldKey={levelFoldKey("check", "technical")}
						facts={[
							{ label: "Check ID", value: <code>{record.id}</code>, copy: record.id },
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
						Check from {formatDate(record.recordedAt)}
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
	check,
	citations,
	children,
}: {
	check: ReviewCheckDetail;
	citations: EvidenceCitation[];
	children: ReactNode;
}): ReactNode {
	if (check.evidenceHidden) {
		return (
			<Section level={4} size="sm" title="Evidence">
				<p className="text-sm text-muted-foreground">
					{check.summary === null ? CHECK_WORDS_UNAVAILABLE : HIDDEN_EVIDENCE}
				</p>
			</Section>
		);
	}
	if (check.evidence === null) {
		if (check.problems.length > 0) {
			return null;
		}
		return (
			<Section level={4} size="sm" title="Evidence">
				<p className="text-sm text-muted-foreground">{WITHHELD_EVIDENCE}</p>
			</Section>
		);
	}
	const { inapplicability } = check.evidence;
	if (citations.length === 0 && (check.problems.length > 0 || inapplicability)) {
		return null;
	}
	return (
		<Section level={4} size="sm" title="Evidence">
			<CheckEvidence citations={citations} headingLevel={5}>
				{children}
			</CheckEvidence>
		</Section>
	);
}

/**
 * The feedback written from this check: where each went and how far it got. Each opens its own
 * sheet in this one's place, where its full delivery story and any reason it stopped are; Back
 * returns here.
 */
function ResultFeedback({ feedback }: { feedback: readonly ReviewBoundFeedback[] }) {
	return (
		<ul aria-label="Feedback written from this check" className="flex min-w-0 flex-col gap-2">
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

export function resultHistory(check: ReviewCheckDetail): SheetEvent[] {
	const events: SheetEvent[] = [{ key: "recorded", at: check.recordedAt, title: "Recorded" }];
	for (const mark of check.marks) {
		events.push({
			key: mark.id,
			at: mark.createdAt,
			title: definitionFor(CHECK_MARK_DEFS, mark.kind).label,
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
	return events;
}

function resultNow(check: ReviewCheckDetail): ReactNode {
	if (activeMark(check, "INCORRECT") !== undefined) {
		return CHECK_MARK_DEFS.INCORRECT.description;
	}
	return currentnessCopy(check)?.description;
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

const MARK_COPY: Record<CheckMarkKind, CorrectionReasonCopy> = {
	INCORRECT: {
		trigger: CHECK_MARK_ACTIONS.INCORRECT,
		title: "Mark this check incorrect",
		description:
			"The review record stays as it was. Its pending feedback stops, and the developer sees your reason next to the check.",
		placeholder: "What the check got wrong…",
	},
	ACCEPTED: {
		trigger: CHECK_MARK_ACTIONS.ACCEPTED,
		title: "Mark this check accepted",
		description: "It records that the check is right. No feedback changes.",
		placeholder: "Why the check is right…",
	},
};

const REMOVE_COPY: Record<CheckMarkKind, CorrectionReasonCopy> = {
	INCORRECT: {
		trigger: REMOVE_MARK_ACTION,
		title: "Remove the incorrect mark",
		description:
			"The check counts again. A comment that left the work because of the mark does not come back by itself.",
		placeholder: "Why the check was right after all…",
	},
	ACCEPTED: {
		trigger: REMOVE_MARK_ACTION,
		title: "Remove the accepted mark",
		description: "The check goes back to the open lists. No feedback changes.",
		placeholder: "Why the check is no longer accepted…",
	},
};

function MarkPopover({
	kind,
	active,
	marks: { pending, onMark, onRemoveMark },
}: {
	kind: CheckMarkKind;
	active: CheckMark | undefined;
	marks: CheckLevelProps["marks"];
}) {
	if (active !== undefined) {
		return (
			<CorrectionReasonPopover
				copy={REMOVE_COPY[kind]}
				icon={Undo2Icon}
				destructive={false}
				name={`check-${kind.toLowerCase()}-removal-reason`}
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
			name={`check-${kind.toLowerCase()}-reason`}
			disabled={pending}
			onSubmit={async (reason) => onMark(kind, reason)}
		/>
	);
}
