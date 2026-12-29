import { ChevronLeftIcon, ChevronRightIcon, CircleDashedIcon } from "lucide-react";
import { useState, type ReactNode } from "react";
import { useSearchPatch } from "@/lib/search-params";

import type { FollowedItemTrace, ReviewPractice, ReviewDetail } from "@/api/types.gen";
import {
	citationLocation,
	type CitationPlace,
} from "@/areas/reviews/admin/practice-reviews/ResultEvidence";
import { ResultMarkActions } from "@/areas/reviews/admin/practice-reviews/ResultLevel";
import {
	practiceLevel,
	problemLevel,
	resultLevel,
} from "@/areas/reviews/admin/practice-reviews/review-levels";
import {
	groupCaseResults,
	asEvidencePlace,
	evidencePlaceKey,
	ownCaseResults,
	quoteFacts,
	type CaseResult,
	type CaseResultSummary,
	type ReviewCaseContext,
	type ReviewCasePlace,
} from "@/areas/reviews/review-page/review-case-model";
import { ReviewCaseFacts } from "@/areas/reviews/review-page/ReviewCaseFacts";
import { ReviewEvidenceSlot } from "@/areas/reviews/review-page/ReviewEvidenceSlot";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor, type StatusDef } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { evidenceSourceDef } from "@/components/practice-vocabulary/evidence-source-defs";
import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";
import {
	hasReviewOutcome,
	type OutcomeFilter,
} from "@/components/practice-vocabulary/review-outcome-counts";
import {
	REVIEW_PRACTICE_STATUS_DEFS,
	type ReviewPracticeStatus,
	reviewReasonSentence,
} from "@/components/practice-vocabulary/review-status-defs";
import { SEVERITY_DEFS } from "@/components/practice-vocabulary/severity-defs";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import {
	ItemGroup,
	Item,
	ItemTitle,
	ItemActions,
	ItemContent,
	ItemDescription,
} from "@/components/ui/item";
import { Skeleton } from "@/components/ui/skeleton";
import { Toggle } from "@/components/ui/toggle";

import { OwnResultRead, useCaseResult } from "./-review-page-reads";

interface ReviewCaseEvidenceProps {
	workspaceSlug: string;
	practices: ReviewPractice[];
	results: CaseResult[];
	total: number | undefined;
	outcome: OutcomeFilter | undefined;
	selected: string | undefined;
	selectedPlace: string | undefined;
	context: ReviewCaseContext | undefined;
	stopReason: string | null;
	renderWorkflow: (practiceSlug: string) => ReactNode;
	renderCall: (id: string) => ReactNode;
	renderFeedback: (result: CaseResult) => ReactNode;
}

export function placeLabel(place: CitationPlace) {
	return citationLocation(place) ?? place.path ?? evidenceSourceDef(place.sourceKind).label;
}

function resultPriority(result: CaseResult) {
	return Number(result.outcome === "NOT_MET") * 2 + Number(result.places.length > 0);
}

export function ReviewCaseEvidence({
	workspaceSlug,
	practices,
	results,
	total,
	outcome,
	selected,
	selectedPlace,
	context,
	stopReason,
	renderWorkflow,
	renderCall,
	renderFeedback,
}: ReviewCaseEvidenceProps) {
	const displayed = results
		.filter((result) => outcome === undefined || result.outcome === outcome)
		.sort((a, b) => resultPriority(b) - resultPriority(a));
	const selectedPractice =
		displayed.find(({ id }) => id === selected)?.practiceSlug ?? displayed[0]?.practiceSlug;
	const [chosenPractice, choosePractice] = useState<string>();
	const practiceSlug = chosenPractice ?? selectedPractice ?? practices[0]?.practiceSlug;
	const patch = useSearchPatch<{ result: string; quote?: string; step?: string }>();
	function chooseResult(result: CaseResult, place?: string) {
		choosePractice(undefined);
		const fact =
			place === undefined
				? result.context?.places?.[0]
				: result.context?.places?.find((row) => evidencePlaceKey(asEvidencePlace(row)) === place);
		const origin =
			place === undefined
				? result.places[0]
				: result.places.find((location) => evidencePlaceKey(location) === place);
		patch({ result: result.id, quote: fact?.id ?? place, step: origin?.callId ?? undefined });
	}
	const practice = practices.find(({ practiceSlug: slug }) => slug === practiceSlug);
	const answers = displayed.filter(({ practiceSlug: slug }) => slug === practiceSlug);
	const current = answers.find(({ id }) => id === selected) ?? answers[0];
	const planned =
		outcome === undefined
			? practices.filter(
					(row) =>
						total === results.length ||
						!hasReviewOutcome(row.results) ||
						displayed.some((entry) => entry.practiceSlug === row.practiceSlug),
				)
			: practices.filter((row) =>
					displayed.some((answer) => answer.practiceSlug === row.practiceSlug),
				);
	return (
		<div className="space-y-4">
			<div className="min-w-0 space-y-5">
				{current === undefined ? (
					<UnansweredPractice reason={practiceReason(practice, stopReason)} />
				) : (
					<ResultPanels
						key={current.id}
						workspaceSlug={workspaceSlug}
						current={current}
						answers={answers}
						results={displayed}
						chosenPlace={selectedPlace}
						context={context}
						renderCall={renderCall}
						onChooseResult={chooseResult}
						renderWorkflow={renderWorkflow}
						renderFeedback={renderFeedback}
					/>
				)}
				<section aria-labelledby="review-evidence-practices" className="min-w-0 space-y-3">
					<h2 id="review-evidence-practices" className="text-base font-semibold">
						Practices
					</h2>
					{planned.length === 0 && <p className="text-muted-foreground">No practices to show.</p>}
					<CaseResultGroups
						results={displayed}
						selected={current?.id}
						planned={planned.map((row) => ({
							slug: row.practiceSlug,
							name: row.practiceName,
							state: withoutResult(row.status),
							reason: practiceReason(row, stopReason),
						}))}
						selectedPractice={practiceSlug}
						onResult={chooseResult}
						onPractice={(slug) => {
							choosePractice(slug);
						}}
					/>
				</section>
			</div>
		</div>
	);
}

interface CaseResultGroupsProps<T extends CaseResultSummary> {
	results: T[];
	selected: string | undefined;
	planned: { slug: string; name: string; state: StatusDef; reason?: string }[];
	selectedPractice: string | undefined;
	onResult: (result: T) => void;
	onPractice: (slug: string) => void;
}

function CaseResultGroups<T extends CaseResultSummary>({
	results,
	selected,
	planned,
	selectedPractice,
	onResult,
	onPractice,
}: CaseResultGroupsProps<T>) {
	const [by, groupBy] = useState<"practice" | "person">("practice");
	const named = results.some(({ context }) => context?.subject !== undefined);
	const groups = groupCaseResults(results, by);
	const unanswered = planned.filter(
		({ slug }) => !results.some((result) => result.practiceSlug === slug),
	);
	return (
		<div className="space-y-3">
			{named && (
				<div role="group" aria-label="Group results" className="flex flex-wrap gap-2">
					<Toggle
						variant="outline"
						size="sm"
						pressed={by === "practice"}
						onPressedChange={() => groupBy("practice")}
					>
						By practice
					</Toggle>
					<Toggle
						variant="outline"
						size="sm"
						pressed={by === "person"}
						onPressedChange={() => groupBy("person")}
					>
						By person
					</Toggle>
				</div>
			)}
			<ul className="divide-y rounded-md border">
				{[...groups].map(([key, group]) => (
					<li className="min-w-0" key={key}>
						{(by === "person" || group.results.length > 1) && (
							<p className="px-2 pt-2 font-medium">{group.label}</p>
						)}
						<ul>
							{group.results.map((result) => (
								<PracticeChoice
									key={result.id}
									name={
										by === "person"
											? result.practiceName
											: (result.context?.subject?.name ?? group.label)
									}
									group={
										by === "practice" &&
										group.results.length === 1 &&
										result.context?.subject !== undefined
											? group.label
											: undefined
									}
									def={definitionFor(OUTCOME_DEFS, result.outcome)}
									selected={selected === result.id}
									onSelect={() => onResult(result)}
								/>
							))}
						</ul>
					</li>
				))}
				{unanswered.map(({ slug, name, state, reason }) => (
					<PracticeChoice
						key={slug}
						name={name}
						def={state}
						reason={selectedPractice === slug ? undefined : reason}
						selected={selectedPractice === slug}
						onSelect={() => onPractice(slug)}
					/>
				))}
			</ul>
		</div>
	);
}

function PracticeChoice({
	name,
	group,
	def,
	reason,
	selected,
	onSelect,
}: {
	name: string;
	group?: string;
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
					{group !== undefined && <span className="min-w-0">{group}</span>}
					<span className={group === undefined ? "min-w-0" : "min-w-0 text-muted-foreground"}>
						{name}
					</span>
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
	context,
}: {
	workspaceSlug: string;
	item: FollowedItemTrace;
	context: ReviewCaseContext | undefined;
	outcome: OutcomeFilter | undefined;
	selected: string | undefined;
}) {
	const displayed = ownCaseResults(item.results, context)
		.filter((entry) => outcome === undefined || entry.outcome === outcome)
		.sort((a, b) => Number(b.outcome === "NOT_MET") - Number(a.outcome === "NOT_MET"));
	const [chosenResult, chooseResult] = useState<string>();
	const patch = useSearchPatch<{ result: string }>();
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
		<div className="min-w-0 space-y-5">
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
					resultContext={current.context}
				/>
			)}
			<section aria-labelledby="own-case-practices" className="min-w-0 space-y-3">
				<h2 id="own-case-practices" className="text-base font-semibold">
					Practices
				</h2>
				<CaseResultGroups
					results={displayed}
					selected={current?.id}
					planned={pending.map((practice) => ({
						slug: practice.slug,
						name: practice.name,
						state: withoutResult(practice.status),
						reason: reviewReasonSentence(practice.reason ?? null),
					}))}
					selectedPractice={resultId}
					onResult={(entry) => {
						chooseResult(undefined);
						patch({ result: entry.id });
					}}
					onPractice={chooseResult}
				/>
			</section>
		</div>
	);
}

export function PracticesWithoutResults({
	review,
	results,
}: {
	review: ReviewDetail;
	results: CaseResultSummary[];
}) {
	const pending = review.practices.filter(
		(row) =>
			!hasReviewOutcome(row.results) &&
			!results.some((entry) => entry.practiceSlug === row.practiceSlug),
	);
	if (pending.length === 0) {
		return null;
	}
	return (
		<section className="space-y-3" aria-label="Practices without a result">
			<h2 className="text-base font-semibold">Practices without a result</h2>
			<ItemGroup render={<ul />} variant="outline">
				{pending.map((row) => {
					const reason = practiceReason(row, review.stopReason);
					return (
						<Item render={<li />} key={row.practiceSlug} variant="row">
							<ItemContent>
								<ItemTitle>{row.practiceName}</ItemTitle>
								{reason !== undefined && <ItemDescription>{reason}</ItemDescription>}
							</ItemContent>
							<ItemActions>
								<StatusBadge def={withoutResult(row.status)} />
							</ItemActions>
						</Item>
					);
				})}
			</ItemGroup>
		</section>
	);
}

function withoutResult(code: ReviewPracticeStatus) {
	const status = definitionFor(REVIEW_PRACTICE_STATUS_DEFS, code);
	if (code !== "DONE") {
		return status;
	}
	return {
		...status,
		icon: CircleDashedIcon,
		label: "No result",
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
				{reason ?? "No result was recorded for this practice."}
			</p>
		</section>
	);
}

interface ResultPanelsProps extends Pick<
	ReviewCaseEvidenceProps,
	"workspaceSlug" | "results" | "renderFeedback" | "renderWorkflow" | "renderCall" | "context"
> {
	current: CaseResult;
	answers: CaseResult[];
	chosenPlace: string | undefined;
	onChooseResult: (result: CaseResult, place?: string) => void;
}

function ResultPanels({
	workspaceSlug,
	current,
	results,
	answers,
	context,
	chosenPlace,
	onChooseResult,
	renderWorkflow,
	renderCall,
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
		const key = evidencePlaceKey(citation);
		if (!distinct.has(key) || citation.quote !== null) {
			distinct.set(key, citation);
		}
	}
	const places = results.flatMap((entry) => {
		const locations =
			entry.id === current.id
				? new Map(
						[...entry.places, ...distinct.values()].map((place) => [
							evidencePlaceKey(place),
							place,
						]),
					)
				: new Map(entry.places.map((place) => [evidencePlaceKey(place), place]));
		return [...locations.values()].flatMap((location) =>
			placeLabel(location) === "" ? [] : [{ entry, location, key: evidencePlaceKey(location) }],
		);
	});
	const place =
		places.find(
			({ entry, key, location }) =>
				entry.id === current.id &&
				chosenPlace !== undefined &&
				(key === chosenPlace || quoteFacts(entry.context?.places, location)?.id === chosenPlace),
		) ?? places.find(({ entry }) => entry.id === current.id);
	const origins = new Set(
		place === undefined
			? []
			: current.places.flatMap((location) =>
					evidencePlaceKey(location) === place.key && location.callId != null
						? [location.callId]
						: [],
				),
	);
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
				? evidencePlaceKey(citation) === place.key
				: citation.path === place.location.path;
		})
		.sort(
			(first, second) =>
				Number(evidencePlaceKey(second) === place?.key) -
				Number(evidencePlaceKey(first) === place?.key),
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
				{files.length > 1 && (
					<div className="flex items-center justify-between gap-2 rounded-md border p-1">
						<Button
							variant="ghost"
							size="icon-sm"
							aria-label="Previous file"
							disabled={fileIndex < 1}
							onClick={() => chooseFile(fileIndex - 1)}
						>
							<ChevronLeftIcon />
						</Button>
						<span>
							{fileIndex === -1
								? `${files.length} files with quotes`
								: `${fileIndex + 1} of ${files.length} files with quotes`}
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
						citations={passages}
						placeFacts={current.context?.places}
						met={current.outcome === "MET"}
						summary={current.summary}
						reason={record.explanation}
						hidden={record.evidenceHidden}
					/>
				)}
				{result.status === "loading" && (
					<Skeleton className="h-28 w-full" aria-label="Loading evidence" aria-busy="true" />
				)}
				{result.status === "error" && (
					<QueryErrorAlert {...result} title="We could not load the evidence" />
				)}
				{place !== undefined && (
					<PlaceFacts
						people={context?.people}
						origins={origins}
						place={quoteFacts(current.context?.places, place.location)}
						renderCall={renderCall}
					/>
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
											<span className="block text-muted-foreground">{row.entry.practiceName}</span>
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
				{record && !record.evidenceHidden && <ReviewCaseFacts facts={record.facts} />}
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
									{entry.practiceName}
								</InlineLink>
							</p>
							{entry.context?.subject !== undefined && (
								<p className="text-muted-foreground">{entry.context.subject.name}</p>
							)}
							<p>
								<InlineLink render={<DetailStackLink entry={resultLevel(entry.id)} single />}>
									{entry.summary ?? "Open result"}
								</InlineLink>
							</p>
							{entry.id === current.id &&
								record?.explanation != null &&
								record.explanation !== entry.summary && <p>{record.explanation}</p>}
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
								{place?.entry.id === entry.id &&
									origins.size === 0 &&
									renderWorkflow(entry.practiceSlug)}
								{renderFeedback(entry)}
							</div>
							{entry.id === current.id && record !== undefined && (
								<div className="flex flex-wrap gap-2">
									<ResultMarkActions result={record} marks={marks} />
								</div>
							)}
						</li>
					))}
				</ul>
				{record?.evidence?.openQuestions.map((question) => (
					<div key={question.openQuestion} className="space-y-1 rounded-md border p-3">
						<p className="font-medium">{question.openQuestion}</p>
						<p>{question.wouldSettleIt}</p>
					</div>
				))}
			</section>
		</>
	);
}

function PlaceFacts({
	origins,
	place,
	people,
	renderCall,
}: {
	origins: Set<string>;
	place: ReviewCasePlace | undefined;
	people: ReviewCaseContext["people"];
	renderCall: (id: string) => ReactNode;
}) {
	const writer = place?.by === undefined ? undefined : people?.[place.by];
	return (
		<div className="flex flex-wrap gap-x-3 gap-y-1 text-muted-foreground empty:hidden">
			{writer !== undefined && <span>Written by {writer}</span>}
			{place?.change !== undefined && <span className="capitalize">{place.change}</span>}
			{[...origins].map((id) => (
				<span key={id}>{renderCall(id)}</span>
			))}
		</div>
	);
}
