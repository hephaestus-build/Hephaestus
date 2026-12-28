import { ChevronLeftIcon, ChevronRightIcon, CircleDashedIcon } from "lucide-react";
import { useState, type ReactNode } from "react";

import type {
	EvidencePlace,
	FollowedItemTrace,
	ReviewPractice,
	ReviewTraceResult,
} from "@/api/types.gen";
import { citationLocation } from "@/areas/reviews/admin/practice-reviews/ResultEvidence";
import { ResultMarkActions } from "@/areas/reviews/admin/practice-reviews/ResultLevel";
import {
	practiceLevel,
	problemLevel,
	resultLevel,
} from "@/areas/reviews/admin/practice-reviews/review-levels";
import { ReviewEvidenceSlot } from "@/areas/reviews/review-page/ReviewEvidenceSlot";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor, type StatusDef } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";
import type { OutcomeFilter } from "@/components/practice-vocabulary/review-outcome-counts";
import {
	REVIEW_PRACTICE_STATUS_DEFS,
	type ReviewPracticeStatus,
	reviewReasonSentence,
} from "@/components/practice-vocabulary/review-status-defs";
import { SEVERITY_DEFS } from "@/components/practice-vocabulary/severity-defs";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";
import { Toggle } from "@/components/ui/toggle";

import { OwnResultRead, useCaseResult } from "./-review-page-reads";

interface ReviewCaseEvidenceProps {
	workspaceSlug: string;
	practices: ReviewPractice[];
	results: ReviewTraceResult[];
	total: number | undefined;
	outcome: OutcomeFilter | undefined;
	selected: string | undefined;
	stopReason: string | null;
	renderWorkflow: (practiceSlug: string) => ReactNode;
	renderFeedback: (result: ReviewTraceResult) => ReactNode;
}

function placeKey(place: EvidencePlace) {
	return JSON.stringify([place.sourceKind, place.path, place.startLine, place.endLine, place.side]);
}

function placeLabel(place: EvidencePlace) {
	return (
		citationLocation(place) ?? (place.sourceKind === "docs.document.core" ? place.path : null) ?? ""
	);
}

function resultPriority(result: ReviewTraceResult) {
	return Number(result.outcome === "NOT_MET") * 2 + Number(result.places.length > 0);
}

export function ReviewCaseEvidence({
	workspaceSlug,
	practices,
	results,
	total,
	outcome,
	selected,
	stopReason,
	renderWorkflow,
	renderFeedback,
}: ReviewCaseEvidenceProps) {
	const displayed = results
		.filter((result) => outcome === undefined || result.outcome === outcome)
		.sort((a, b) => resultPriority(b) - resultPriority(a));
	const selectedPractice =
		displayed.find(({ id }) => id === selected)?.practiceSlug ?? displayed[0]?.practiceSlug;
	const [chosenPractice, choosePractice] = useState<string>();
	const practiceSlug = chosenPractice ?? selectedPractice ?? practices[0]?.practiceSlug;
	const [selection, select] = useState<{ resultId: string; place?: string }>();
	function chooseResult(result: ReviewTraceResult, place?: string) {
		choosePractice(result.practiceSlug);
		select({ resultId: result.id, place });
	}
	const practice = practices.find(({ practiceSlug: slug }) => slug === practiceSlug);
	const answers = displayed.filter(({ practiceSlug: slug }) => slug === practiceSlug);
	const current = answers.find(({ id }) => id === (selection?.resultId ?? selected)) ?? answers[0];
	const planned =
		outcome === undefined
			? practices
			: practices.filter((row) =>
					displayed.some((answer) => answer.practiceSlug === row.practiceSlug),
				);
	return (
		<div className="space-y-4">
			{total !== undefined && total > results.length && (
				<p className="text-muted-foreground">
					Showing {results.length} of {total} results.
				</p>
			)}
			<div className="grid min-w-0 gap-4 xl:grid-cols-[minmax(12rem,1fr)_minmax(0,1.5fr)_minmax(12rem,1fr)]">
				<section aria-labelledby="review-evidence-practices" className="min-w-0 space-y-3">
					<h2 id="review-evidence-practices" className="text-base font-semibold">
						Practices
					</h2>
					{planned.length === 0 && <p className="text-muted-foreground">No practices to show.</p>}
					<ul className="divide-y rounded-md border">
						{planned.map((row) => {
							const first = displayed.find(({ practiceSlug: slug }) => slug === row.practiceSlug);
							return (
								<PracticeChoice
									key={row.practiceSlug}
									name={row.practiceName}
									def={practiceState(row, first)}
									reason={first === undefined ? practiceReason(row, stopReason) : undefined}
									selected={practiceSlug === row.practiceSlug}
									onSelect={() => {
										choosePractice(row.practiceSlug);
										select(first === undefined ? undefined : { resultId: first.id });
									}}
								/>
							);
						})}
					</ul>
				</section>
				{current === undefined ? (
					<UnansweredPractice reason={practiceReason(practice, stopReason)} />
				) : (
					<ResultPanels
						key={current.id}
						workspaceSlug={workspaceSlug}
						practices={practices}
						current={current}
						answers={answers}
						results={displayed}
						chosenPlace={selection?.place}
						onChooseResult={chooseResult}
						renderWorkflow={renderWorkflow}
						renderFeedback={renderFeedback}
					/>
				)}
			</div>
		</div>
	);
}

function PracticeChoice({
	name,
	def,
	reason,
	selected,
	onSelect,
}: {
	name: string;
	def: StatusDef;
	reason?: string;
	selected: boolean;
	onSelect: () => void;
}) {
	return (
		<li className="p-1">
			<Toggle
				variant="quiet"
				pressed={selected}
				onPressedChange={onSelect}
				className="h-auto w-full justify-start text-left whitespace-normal"
			>
				<span className="flex w-full min-w-0 flex-col items-start gap-1">
					<span className="min-w-0">{name}</span>
					<StatusBadge def={def} />
				</span>
			</Toggle>
			{reason !== undefined && <p className="px-2 pb-1 text-muted-foreground">{reason}</p>}
		</li>
	);
}

export function OwnCaseEvidence({
	workspaceSlug,
	item,
	outcome,
	selected,
}: {
	workspaceSlug: string;
	item: FollowedItemTrace;
	outcome: OutcomeFilter | undefined;
	selected: string | undefined;
}) {
	const displayed = item.results
		.filter((entry) => outcome === undefined || entry.outcome === outcome)
		.sort((a, b) => Number(b.outcome === "NOT_MET") - Number(a.outcome === "NOT_MET"));
	const [chosenResult, chooseResult] = useState<string>();
	const preferred = displayed.find(({ id }) => id === selected) ?? displayed[0];
	const resultId = chosenResult ?? preferred?.id;
	const current = displayed.find(({ id }) => id === resultId);
	const pending =
		outcome === undefined
			? item.live.practices.filter(
					(practice) => !displayed.some((entry) => entry.practiceSlug === practice.slug),
				)
			: [];
	return (
		<div className="grid min-w-0 gap-4 xl:grid-cols-[minmax(12rem,1fr)_minmax(0,1.5fr)_minmax(12rem,1fr)]">
			<section aria-labelledby="own-case-practices" className="min-w-0 space-y-3">
				<h2 id="own-case-practices" className="text-base font-semibold">
					Practices
				</h2>
				<ul className="divide-y rounded-md border">
					{displayed.map((entry) => (
						<PracticeChoice
							key={entry.id}
							name={entry.practiceName}
							def={definitionFor(OUTCOME_DEFS, entry.outcome)}
							selected={entry.id === current?.id}
							onSelect={() => chooseResult(entry.id)}
						/>
					))}
					{pending.map((practice) => (
						<PracticeChoice
							key={practice.slug}
							name={practice.name}
							def={withoutResult(practice.status)}
							reason={reviewReasonSentence(practice.reason ?? null)}
							selected={practice.slug === resultId}
							onSelect={() => chooseResult(practice.slug)}
						/>
					))}
				</ul>
			</section>
			{current === undefined ? (
				<UnansweredPractice
					reason={reviewReasonSentence(
						pending.find(({ slug }) => slug === resultId)?.reason ?? null,
					)}
				/>
			) : (
				<OwnResultRead
					key={current.id}
					workspaceSlug={workspaceSlug}
					resultId={current.id}
					itemId={item.item.id}
				/>
			)}
		</div>
	);
}

function practiceState(practice: ReviewPractice, result: ReviewTraceResult | undefined) {
	if (result !== undefined) {
		return definitionFor(OUTCOME_DEFS, result.outcome);
	}
	return withoutResult(practice.status);
}

function withoutResult(code: ReviewPracticeStatus) {
	const status = definitionFor(REVIEW_PRACTICE_STATUS_DEFS, code);
	return {
		...status,
		icon: code === "DONE" ? CircleDashedIcon : status.icon,
		label: code === "DONE" ? "No result" : status.label,
		badgeVariant: "warning" as const,
	};
}

function practiceReason(practice: ReviewPractice | undefined, stopReason: string | null) {
	if (practice === undefined) {
		return;
	}
	return reviewReasonSentence(practice.reason ?? stopReason);
}

function UnansweredPractice({ reason }: { reason?: string }) {
	return (
		<section className="space-y-3">
			<h2 className="text-base font-semibold">Evidence</h2>
			<p className="text-muted-foreground">
				{reason ?? "This practice has no recorded result yet."}
			</p>
		</section>
	);
}

function practiceName(practices: ReviewPractice[], result: ReviewTraceResult) {
	return (
		practices.find(({ practiceSlug }) => practiceSlug === result.practiceSlug)?.practiceName ??
		result.practiceSlug
	);
}

interface ResultPanelsProps extends Pick<
	ReviewCaseEvidenceProps,
	"workspaceSlug" | "practices" | "results" | "renderFeedback" | "renderWorkflow"
> {
	current: ReviewTraceResult;
	answers: ReviewTraceResult[];
	chosenPlace: string | undefined;
	onChooseResult: (result: ReviewTraceResult, place?: string) => void;
}

function ResultPanels({
	workspaceSlug,
	practices,
	current,
	results,
	answers,
	chosenPlace,
	onChooseResult,
	renderWorkflow,
	renderFeedback,
}: ResultPanelsProps) {
	const { result, marks } = useCaseResult(workspaceSlug, current.id);
	const record = result.status === "ready" ? result.result : undefined;
	const citations =
		record === undefined
			? []
			: [
					...(record.evidence?.citations ?? []),
					...record.problems.flatMap((problem) => problem.citations),
				];
	const distinct = new Map<string, (typeof citations)[number]>();
	for (const citation of citations) {
		const key = placeKey(citation);
		if (!distinct.has(key) || citation.quote !== null) {
			distinct.set(key, citation);
		}
	}
	const places = results.flatMap((entry) => {
		const locations =
			entry.id === current.id
				? new Map([...entry.places, ...distinct.values()].map((place) => [placeKey(place), place]))
				: new Map(entry.places.map((place) => [placeKey(place), place]));
		return [...locations.values()].flatMap((location) =>
			placeLabel(location) === "" ? [] : [{ entry, location, key: placeKey(location) }],
		);
	});
	const place =
		places.find(({ entry, key }) => entry.id === current.id && key === chosenPlace) ??
		places.find(({ entry }) => entry.id === current.id);
	const linked =
		place === undefined
			? [current]
			: results.filter((entry) =>
					places.some((row) => row.entry.id === entry.id && row.key === place.key),
				);
	const byFile = new Map<string, (typeof places)[number]>();
	for (const row of places) {
		const { path } = row.location;
		if (path !== null && citationLocation(row.location) !== undefined && !byFile.has(path)) {
			byFile.set(path, row);
		}
	}
	const files = [...byFile.values()];
	const fileIndex = files.findIndex(({ location }) => location.path === place?.location.path);
	const passages = [...distinct.values()]
		.filter((citation) => {
			if (place === undefined) {
				return true;
			}
			return citationLocation(place.location) === undefined
				? placeKey(citation) === place.key
				: citation.path === place.location.path;
		})
		.sort(
			(first, second) =>
				Number(placeKey(second) === place?.key) - Number(placeKey(first) === place?.key),
		);
	function chooseFile(index: number) {
		const target = files[index];
		if (target !== undefined) {
			onChooseResult(target.entry, target.key);
		}
	}
	return (
		<>
			<section aria-labelledby="review-evidence-places" className="min-w-0 space-y-3">
				<h2 id="review-evidence-places" className="text-base font-semibold">
					Evidence
				</h2>
				{answers.length > 1 && (
					<div className="flex flex-wrap gap-2">
						{answers.map((answer) => (
							<Toggle
								key={answer.id}
								size="sm"
								variant="outline"
								pressed={current.id === answer.id}
								onPressedChange={() => onChooseResult(answer)}
							>
								{answer.summary ?? answer.item.label}
							</Toggle>
						))}
					</div>
				)}
				{files.length > 1 && fileIndex !== -1 && (
					<div className="flex items-center justify-between gap-2 rounded-md border p-1">
						<Button
							variant="ghost"
							size="icon-sm"
							aria-label="Previous file"
							disabled={fileIndex === 0}
							onClick={() => chooseFile(fileIndex - 1)}
						>
							<ChevronLeftIcon />
						</Button>
						<span>
							{fileIndex + 1} of {files.length} files with quotes
						</span>
						<Button
							variant="ghost"
							size="icon-sm"
							aria-label="Next file"
							disabled={fileIndex === files.length - 1}
							onClick={() => chooseFile(fileIndex + 1)}
						>
							<ChevronRightIcon />
						</Button>
					</div>
				)}
				{record !== undefined && (
					<ReviewEvidenceSlot
						work={current.item}
						anchors={current.anchors}
						citations={passages}
						summary={current.summary}
						reason={record.explanation}
						scopeNote={record.notRead}
						hidden={record.evidenceHidden}
					/>
				)}
				{result.status === "loading" && (
					<Skeleton className="h-28 w-full" aria-label="Loading evidence" aria-busy="true" />
				)}
				{result.status === "error" && (
					<QueryErrorAlert {...result} title="We could not load the evidence" />
				)}
				{places.length > 0 && (
					<div className="space-y-2">
						<h3 className="font-semibold">Places</h3>
						<ul className="divide-y rounded-md border">
							{places.map((row) => (
								<li key={row.entry.id + row.key} className="p-1">
									<Toggle
										variant="quiet"
										pressed={row.entry.id === place?.entry.id && row.key === place.key}
										onPressedChange={() => onChooseResult(row.entry, row.key)}
										className="h-auto w-full justify-start text-left whitespace-normal"
									>
										<span className="min-w-0 space-y-1">
											<span className="block wrap-anywhere">{placeLabel(row.location)}</span>
											<span className="block text-muted-foreground">
												{practiceName(practices, row.entry)}
											</span>
										</span>
									</Toggle>
								</li>
							))}
						</ul>
					</div>
				)}
			</section>
			<section aria-labelledby="review-evidence-results" className="min-w-0 space-y-3">
				<h2 id="review-evidence-results" className="text-base font-semibold">
					Results at this place
				</h2>
				<ul className="divide-y rounded-md border">
					{linked.map((entry) => (
						<li className="min-w-0 space-y-2 p-3" key={entry.id} id={`result-${entry.id}`}>
							<div className="flex flex-wrap items-center gap-1">
								<StatusBadge def={definitionFor(OUTCOME_DEFS, entry.outcome)} />
								{entry.severity !== null && (
									<StatusBadge def={definitionFor(SEVERITY_DEFS, entry.severity)} />
								)}
							</div>
							<p className="font-medium">
								<InlineLink
									render={<DetailStackLink entry={practiceLevel(entry.practiceSlug)} single />}
								>
									{practiceName(practices, entry)}
								</InlineLink>
							</p>
							<p>
								<InlineLink render={<DetailStackLink entry={resultLevel(entry.id)} single />}>
									{entry.summary ?? "Open result"}
								</InlineLink>
							</p>
							{entry.problems.some(({ summary }) => summary !== entry.summary) && (
								<ul className="list-disc space-y-1 pl-4">
									{entry.problems
										.filter(({ summary }) => summary !== entry.summary)
										.map(({ id, summary }) => (
											<li key={id}>
												<InlineLink render={<DetailStackLink entry={problemLevel(id)} single />}>
													{summary}
												</InlineLink>
											</li>
										))}
								</ul>
							)}
							{entry.id === current.id &&
								record?.problems.flatMap((problem) =>
									problem.nextStep === null
										? []
										: [
												<div key={problem.id} className="space-y-1">
													<p className="font-medium">What to change</p>
													<p>{problem.nextStep}</p>
												</div>,
											],
								)}
							<div className="flex flex-wrap gap-x-3 gap-y-1 empty:hidden">
								{renderWorkflow(entry.practiceSlug)}
								{renderFeedback(entry)}
							</div>
						</li>
					))}
				</ul>
				{record?.evidence?.openQuestions.map((question) => (
					<div key={question.openQuestion} className="space-y-1 rounded-md border p-3">
						<p className="font-medium">{question.openQuestion}</p>
						<p>{question.wouldSettleIt}</p>
					</div>
				))}
				{record !== undefined && (
					<div className="flex flex-wrap gap-2">
						<ResultMarkActions result={record} marks={marks} />
					</div>
				)}
			</section>
		</>
	);
}
