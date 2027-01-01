import { cn } from "cn";
import { ChevronDownIcon, CircleHelpIcon, HistoryIcon } from "lucide-react";
import { Fragment, type ReactNode } from "react";
import { ConversationIcon } from "@/components/icons/concept-icons";
import { Button } from "@/components/ui/button";
import { LoadingRegion } from "@/components/ui/loading-region";
import { CheckEvidence } from "@/integrations/citations/CheckEvidence";
import { additionalEvidence, CitationEvidence } from "@/integrations/citations/CitationEvidence";
import { ResultExcerpt } from "@/integrations/citations/ResultExcerpt";
import { ITEM_KIND } from "@/lib/item-kinds";
import { type ProviderReference, isAvailableReference } from "@/lib/item-reference";

import type {
	OpenQuestion,
	OwnFeedbackRef,
	CheckDetail,
	CheckExample,
	CheckList,
} from "@/api/types.gen";
import { ProblemList, type ProblemListProps } from "@/areas/reviews/practice-problems/ProblemList";
import { CHECK_MARK_DEFS } from "@/areas/reviews/vocabulary/check-mark-defs";
import {
	UNTRUSTED_MARKDOWN_PROSE,
	UntrustedMarkdown,
} from "@/components/patterns/content/UntrustedMarkdown";
import { sectionTitleVariants } from "@/components/patterns/page/section-title";
import { definitionFor, statusToneClass } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import {
	claimCurrentnessNote,
	currentnessCopy,
	type Freshness,
} from "@/components/practice-vocabulary/claim-currentness";
import { NotReadNote } from "@/components/practice-vocabulary/NotReadNote";
import { OUTCOME_DEFS, outcomeLabel } from "@/components/practice-vocabulary/outcome-defs";
import { exposedFeedback } from "@/components/practice-vocabulary/own-delivery-state-defs";
import { PracticePill } from "@/components/practice-vocabulary/PracticePill";
import { StatusTooltip } from "@/components/practice-vocabulary/StatusTooltip";
import { WrittenByHephaestusNote } from "@/components/practice-vocabulary/WrittenByHephaestusNote";
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from "@/components/ui/collapsible";
import { FOCUS_RING, FOCUS_RING_INSET } from "@/components/ui/focus";
import { Skeleton } from "@/components/ui/skeleton";
import { rendersContent } from "@/lib/react-node";
import { hasText } from "@/lib/text";

import { type EvidenceCheck, toEvidenceCheck } from "./evidence";
import { resultSummary } from "./reviews";

// The reviewer's words are the content under each label, so they take the foreground, as the
// feedback card's do; the prose default would grey them into their labels.
function ReviewerText({ children }: { children: string }) {
	return (
		<div className={cn(UNTRUSTED_MARKDOWN_PROSE, "text-sm text-pretty text-foreground")}>
			<UntrustedMarkdown>{children}</UntrustedMarkdown>
		</div>
	);
}

interface DetailSectionProps {
	label: string;
	className?: string;
	children: ReactNode;
}

/**
 * One part of an open check: its label, then what the review wrote. The label keeps the
 * section label's weight and muted color, and the content the foreground, so a reader scanning the
 * open row finds each part by its label.
 */
function DetailSection({ label, className, children }: DetailSectionProps) {
	return (
		<div className={cn("flex min-w-0 flex-col gap-1.5", className)}>
			<span className={cn(sectionTitleVariants({ size: "label" }))}>{label}</span>
			{children}
		</div>
	);
}

export interface ReviewCheckRowProps {
	/** Only the signed-in reader's own checks may offer native context. */
	ownEvidence?: boolean;
	/**
	 * A check as a list carries it — its verdict and its problems' summaries — or in full, with the
	 * proof behind it and the feedback it was the basis of.
	 */
	check: CheckList | CheckDetail;
	/** Open on arrival; a closed row waits for a press. The card placing the row decides which. */
	defaultOpen?: boolean;
	/** Off where every row is the level's own practice, so no row repeats its name. */
	showPracticeName?: boolean;
	/**
	 * The reviewed work, as a small line under the summary. A review's card gives it when the
	 * review carries this one check and the two are one block; otherwise the card's own head names
	 * the work above the rows and this is left out.
	 */
	work?: ReactNode;
	/** Full check content, read lazily by the route when this row opens. */
	details?: ReactNode;
	/**
	 * The feedback a full check was the basis of, in the row's own detail when `details` is absent;
	 * see `ReviewCheckDetails`.
	 */
	renderFeedback?: CheckFeedbackSlot;
}

const NO_OPEN_QUESTIONS: OpenQuestion[] = [];

function isCheckDetail(check: CheckList | CheckDetail): check is CheckDetail {
	return "explanation" in check;
}

function reasonsOf(check: CheckList | CheckDetail) {
	const detail = isCheckDetail(check) ? check : undefined;
	return {
		explanation: detail?.explanation,
		problems: check.problems,
		openQuestions: detail?.evidence?.openQuestions ?? NO_OPEN_QUESTIONS,
		example: detail?.example ?? null,
		checks: toEvidenceCheck(detail?.evidence ?? null),
		...additionalEvidence(detail?.evidence?.citations ?? [], detail?.problems ?? []),
		reference: check.item.reference,
	};
}

type ResultReasons = ReturnType<typeof reasonsOf>;

function hasReasons(reasons: ResultReasons): boolean {
	return (
		hasText(reasons.explanation) ||
		reasons.problems.length > 0 ||
		reasons.openQuestions.length > 0 ||
		reasons.example !== null ||
		reasons.checks.length > 0 ||
		reasons.citations.length > 0
	);
}

function ReasonSections({
	reasons,
	checkId,
	followUp,
	originalSuggestion,
}: {
	reasons: ResultReasons;
	checkId?: string;
	followUp?: ProblemListProps["followUp"];
	originalSuggestion: boolean;
}) {
	const explanation = hasText(reasons.explanation) && (
		<DetailSection label="Why it was noted">
			<ReviewerText>{reasons.explanation}</ReviewerText>
		</DetailSection>
	);
	return (
		<>
			{reasons.explanationAt === undefined && explanation}
			{reasons.problems.length > 0 && (
				<DetailSection label="Problems" className="gap-1.5">
					<ProblemList
						problems={reasons.problems}
						followUp={followUp}
						evidence={(problem, note) => (
							<CitationEvidence
								citations={problem.citations}
								reference={reasons.reference}
								checkId={checkId === problem.checkId ? checkId : undefined}
								problemId={problem.id}
							>
								{reasons.explanationAt === "problem" &&
								reasons.explanation !== problem.explanation ? (
									<div className="space-y-3">
										{explanation}
										{note}
									</div>
								) : (
									note
								)}
							</CitationEvidence>
						)}
						numbered
						originalSuggestion={originalSuggestion}
					/>
				</DetailSection>
			)}
			{reasons.openQuestions.length > 0 && (
				<DetailSection label="Open questions" className="gap-1.5">
					<OpenQuestionList
						reference={reasons.reference}
						questions={reasons.openQuestions}
						checkId={checkId}
					/>
				</DetailSection>
			)}
			{reasons.example !== null && (
				<DetailSection label="Example from this work" className="gap-1.5">
					<ExampleFromTheWork
						reference={reasons.reference}
						example={reasons.example}
						checkId={checkId}
					/>
				</DetailSection>
			)}
			{reasons.checks.length > 0 && (
				<DetailSection label="What was checked">
					<TermList pairs={reasons.checks} />
				</DetailSection>
			)}
			{reasons.citations.length > 0 && (
				<DetailSection label="Evidence" className="gap-1.5">
					<CitationEvidence
						citations={reasons.citations}
						originalIndices={reasons.originalIndices}
						reference={reasons.reference}
						checkId={checkId}
					>
						{reasons.explanationAt === "check" && explanation}
					</CitationEvidence>
				</DetailSection>
			)}
		</>
	);
}

/** Draws the feedback a check was the basis of: only what has a confirmed first exposure. */
type CheckFeedbackSlot = (feedback: OwnFeedbackRef[]) => ReactNode;

/** The feedback a check shows: none without a way to draw it. */
function deliveredFeedback(
	check: CheckList | CheckDetail,
	renderFeedback: CheckFeedbackSlot | undefined,
) {
	return isCheckDetail(check) && renderFeedback !== undefined
		? exposedFeedback(check.feedback)
		: [];
}

function hasHeader(check: CheckList | CheckDetail) {
	const work = check.item.reference;
	return (
		isAvailableReference(work) &&
		(work.kind === ITEM_KIND.pullRequest ||
			work.kind === ITEM_KIND.mergeRequest ||
			work.kind === ITEM_KIND.issue ||
			work.kind === ITEM_KIND.workItem)
	);
}

export function ReviewCheckRow({
	check,
	defaultOpen = true,
	showPracticeName = true,
	work,
	details,
	ownEvidence,
	renderFeedback,
}: ReviewCheckRowProps) {
	const outcome = definitionFor(OUTCOME_DEFS, check.outcome);
	const OutcomeIcon = outcome.icon;
	const note = claimCurrentnessNote(check);
	const markedIncorrect = check.markedIncorrectAt != null;
	const reasons = reasonsOf(check);
	const feedback = deliveredFeedback(check, renderFeedback);
	const hasWorkLine = rendersContent(work);
	const hasBody =
		(ownEvidence === true && hasHeader(check)) ||
		rendersContent(details) ||
		markedIncorrect ||
		note !== undefined ||
		hasReasons(reasons) ||
		feedback.length > 0;
	const summary = resultSummary(check);
	const label = outcomeLabel(check.outcome, reasons.problems.length);
	const showPill = showPracticeName && summary !== check.practiceName;

	const headLineClassName = cn(
		"flex w-full min-w-0 flex-wrap items-center gap-x-4 gap-y-1.5 px-4 pt-2.5",
		hasWorkLine ? "pb-1" : "pb-2.5",
	);
	const headLine = (
		<>
			<span className="flex min-w-0 basis-full flex-col items-start gap-1 text-sm sm:flex-1 sm:basis-0">
				<span className="font-medium text-foreground">{summary}</span>
				{check.summary == null && (
					<span className="text-xs text-muted-foreground">Check text unavailable</span>
				)}
				{showPill && <PracticePill name={check.practiceName} />}
			</span>
			<span className="ml-auto flex min-w-0 flex-wrap items-center justify-end gap-x-2.5 gap-y-1">
				{/* No origin badge ("Requested"): how a review began is the review's, which the reviews
				    list says, not something this check found. */}
				{markedIncorrect && <StatusBadge def={CHECK_MARK_DEFS.INCORRECT} />}
				{/* Inside the row's own button the chip is an image named by its words, as a tooltip
				    trigger needs a name; on a row that is no control it is the button a keyboard reaches
				    the sentence by. */}
				<StatusTooltip
					def={outcome}
					render={hasBody ? <span role="img" aria-label={label} /> : <button type="button" />}
					className={cn(
						"inline-flex items-center gap-1.5 text-sm font-medium whitespace-nowrap",
						statusToneClass(outcome.badgeVariant),
						!hasBody && FOCUS_RING,
					)}
				>
					<OutcomeIcon className="size-3.5 shrink-0" aria-hidden />
					{label}
				</StatusTooltip>
				{hasBody && (
					<ChevronDownIcon
						className="size-4 shrink-0 text-muted-foreground transition-transform group-data-[panel-open]/check:rotate-180"
						aria-hidden
					/>
				)}
			</span>
		</>
	);

	// A row with no expandable detail must not create an empty focusable control.
	if (!hasBody) {
		return (
			<>
				<div className={headLineClassName}>{headLine}</div>
				{hasWorkLine && <div className="px-4 pb-2.5">{work}</div>}
			</>
		);
	}

	return (
		<Collapsible className="group/check" defaultOpen={defaultOpen}>
			{/* The tint is the wrapper's, not the trigger's: with a work line under it the head is
				    two lines of one block, and tinting only the first would draw back the seam this
				    layout exists to remove. */}
			<div className="transition-colors hover:bg-muted/50">
				<CollapsibleTrigger
					className={cn(headLineClassName, "cursor-pointer text-left", FOCUS_RING_INSET)}
				>
					{headLine}
				</CollapsibleTrigger>
				{hasWorkLine && <div className="px-4 pb-2.5">{work}</div>}
			</div>
			<CollapsibleContent className="border-t bg-sidebar">
				<div className="flex min-w-0 flex-col gap-4 px-4 pt-3.5 pb-4">
					{details ?? (
						<ReviewCheckDetails
							check={check}
							ownEvidence={ownEvidence}
							renderFeedback={renderFeedback}
						/>
					)}
				</div>
			</CollapsibleContent>
		</Collapsible>
	);
}

/**
 * The open check while its details are on their way: a section label, two lines of words and
 * a box, in the shape the details take, so the reader sees something is coming. Busy for a screen
 * reader, which hears what loads.
 */
export function CheckDetailSkeleton() {
	return (
		<LoadingRegion label="Loading check…">
			<div className="flex min-w-0 flex-col gap-3">
				<div className="flex flex-col gap-1.5">
					<Skeleton className="h-4 w-28" />
					<Skeleton className="h-4 w-full max-w-xl" />
					<Skeleton className="h-4 w-3/5" />
				</div>
				<div className="flex flex-col gap-1.5">
					<Skeleton className="h-4 w-20" />
					<Skeleton className="h-20 w-full rounded-xl" />
				</div>
			</div>
		</LoadingRegion>
	);
}

/** The check body has one owner, whether its row carries full data or reads it on opening. */
export function ReviewCheckDetails({
	practiceGuide,
	followUp,
	onAsk,
	check,
	ownEvidence,
	renderFeedback,
}: {
	/** The matching practice's words and link to its guide, when the route has both. */
	practiceGuide?: ReactNode;
	/** Read by the route only on a member’s own admitted full check. */
	followUp?: ProblemListProps["followUp"];
	/** Opens the reader's private conversation with an unsent question. */
	onAsk?: () => void;
	ownEvidence?: boolean;
	check: CheckList | CheckDetail;
	/**
	 * The feedback this check was the basis of, as the caller draws it: where each piece went
	 * and the way to read it there. Without it the check lists no feedback.
	 */
	renderFeedback?: CheckFeedbackSlot;
}) {
	const markedIncorrect = check.markedIncorrectAt != null;
	const reason = isCheckDetail(check) ? check.markedIncorrectReason : null;
	const note = claimCurrentnessNote(check);
	const reasons = reasonsOf(check);
	const feedback = deliveredFeedback(check, renderFeedback);
	const checkId =
		ownEvidence === true && isAvailableReference(check.item.reference) ? check.id : undefined;
	const showHeader =
		ownEvidence === true &&
		hasHeader(check) &&
		!reasons.citations.some(({ piece }) => piece?.kind === "HEADER");
	const readable = checkId !== undefined && isCheckDetail(check) && hasText(check.summary);
	if (
		!showHeader &&
		!(readable && (onAsk || rendersContent(practiceGuide))) &&
		!markedIncorrect &&
		note === undefined &&
		!hasReasons(reasons) &&
		feedback.length === 0
	) {
		return (
			<p className="text-sm text-muted-foreground">
				No explanation, evidence or feedback is available for this check.
			</p>
		);
	}
	return (
		<>
			{markedIncorrect && (
				<div className="space-y-1 text-sm">
					<p>
						<span className="font-medium">A workspace admin marked this check as incorrect.</span>{" "}
						It no longer counts toward your standing or what Hephaestus knows about your work.
					</p>
					{reason != null && (
						<p className="wrap-anywhere whitespace-pre-wrap">Reason: “{reason}”</p>
					)}
				</div>
			)}
			<CurrentnessNotice freshness={check} />
			{readable && practiceGuide}
			{isCheckDetail(check) && <NotReadNote notRead={check.notRead} />}

			<ReasonSections
				reasons={reasons}
				followUp={readable && !markedIncorrect && hasText(check.itemVersion) ? followUp : undefined}
				checkId={checkId}
				originalSuggestion={markedIncorrect || check.currentness !== "CURRENT"}
			/>

			{showHeader && <CheckEvidence checkId={check.id} locator={{ piece: "HEADER" }} />}
			{hasReasons(reasons) && <WrittenByHephaestusNote className="text-sm" />}
			{readable && onAsk && (
				<Button
					className="self-start"
					size="sm"
					variant="outline"
					onClick={onAsk}
					data-agent-confirm="Opens your conversation with Hephaestus and marks its answers read."
				>
					<ConversationIcon aria-hidden />
					Ask Hephaestus
				</Button>
			)}
			{feedback.length > 0 && (
				<DetailSection label="Feedback from this check" className="gap-2">
					{/* Which feedback this check gave, where it went and its delivery state, each in a
					    box with the way to read it there. No response controls: the reader answers the
					    feedback where it is. */}
					{renderFeedback?.(feedback)}
					{checkId !== undefined &&
						feedback.some(({ destination }) => destination === "ON_WORK") && (
							<ResultExcerpt checkId={checkId} piece="COMMENT" />
						)}
				</DetailSection>
			)}
		</>
	);
}

/**
 * Terms and what the review wrote for each, as a two-column list: the term in its own column in the
 * section label's weight, the value aligned beside it, one rule between pairs. Below `sm` each term
 * sits over its value.
 */
function TermList({ pairs }: { pairs: EvidenceCheck[] }) {
	return (
		<dl className="grid min-w-0 grid-cols-1 overflow-hidden rounded-lg border bg-background text-sm sm:grid-cols-[minmax(7rem,max-content)_minmax(0,1fr)]">
			{pairs.map(({ term, detail }, index) => (
				<Fragment key={term}>
					<dt
						className={cn(
							"px-3 pt-2 font-semibold text-muted-foreground sm:pb-2",
							index > 0 && "border-t",
						)}
					>
						{term}
					</dt>
					<dd className={cn("min-w-0 px-3 pb-2 sm:pt-2", index > 0 && "sm:border-t")}>
						<ReviewerText>{detail}</ReviewerText>
					</dd>
				</Fragment>
			))}
		</dl>
	);
}

/**
 * Why a check may not describe the work as it stands, as the notice it is: a bordered line
 * led by an icon in the currentness tone, not one more grey line among the details.
 */
function CurrentnessNotice({ freshness }: { freshness: Freshness }) {
	const def = currentnessCopy(freshness);
	if (def === undefined) {
		return null;
	}
	const Icon = freshness.currentness === "STALE" ? HistoryIcon : CircleHelpIcon;
	return (
		<p
			role="note"
			className="flex min-w-0 items-start gap-2 rounded-lg border bg-background px-3 py-2 text-sm text-foreground"
		>
			<Icon
				aria-hidden
				className={cn("mt-0.5 size-4 shrink-0", statusToneClass(def.badgeVariant))}
			/>
			<span className="min-w-0">{def.note}</span>
		</p>
	);
}

const ITEM_CLASS = "flex min-w-0 flex-col gap-1.5 rounded-xl border bg-background p-3";

// Open questions describe uncertainty, so they cannot become feedback claims.
function OpenQuestionList({
	reference,
	questions,
	checkId,
}: {
	reference: ProviderReference;
	questions: OpenQuestion[];
	checkId?: string;
}) {
	return (
		<ul aria-label="Open questions" className="flex min-w-0 flex-col gap-2">
			{questions.map((question, index) => (
				<li key={index} className={ITEM_CLASS}>
					<ReviewerText>{question.openQuestion}</ReviewerText>
					<TermList pairs={[{ term: "Would settle it", detail: question.wouldSettleIt }]} />
					{question.citation !== null && (
						<CitationEvidence
							citations={[question.citation]}
							reference={reference}
							checkId={checkId}
							locator={{ piece: "QUESTION", index }}
						/>
					)}
				</li>
			))}
		</ul>
	);
}

// An example is evidence about the work, not praise of its author.
function ExampleFromTheWork({
	example,
	checkId,
	reference,
}: {
	reference: ProviderReference;
	example: CheckExample;
	checkId?: string;
}) {
	return (
		<div className="flex min-w-0 flex-col gap-1.5">
			<CitationEvidence
				citations={[example.citation]}
				reference={reference}
				checkId={checkId}
				locator={{ piece: "EXAMPLE" }}
			>
				<ReviewerText>{example.note}</ReviewerText>
			</CitationEvidence>
		</div>
	);
}
