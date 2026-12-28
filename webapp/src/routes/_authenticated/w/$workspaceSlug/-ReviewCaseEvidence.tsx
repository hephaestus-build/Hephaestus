import { useState, type ReactNode } from "react";

import type { EvidencePlace, ReviewPractice, ReviewTraceResult } from "@/api/types.gen";
import {
	citationLocation,
	citationSide,
} from "@/areas/reviews/admin/practice-reviews/ResultEvidence";
import { resultLevel } from "@/areas/reviews/admin/practice-reviews/review-levels";
import type { OutcomeFilter } from "@/areas/reviews/review-page/ReviewPage";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { ReviewPracticeRow } from "@/components/practice-vocabulary/ReviewPracticeRow";
import { InlineLink } from "@/components/ui/inline-link";
import { ItemGroup } from "@/components/ui/item";
import { Toggle } from "@/components/ui/toggle";

interface ReviewCaseEvidenceProps {
	practices: ReviewPractice[];
	results: ReviewTraceResult[];
	total: number | undefined;
	outcome: OutcomeFilter | undefined;
	selected: string | undefined;
	renderEvidence: (result: ReviewTraceResult, place: EvidencePlace | undefined) => ReactNode;
	renderFeedback: (result: ReviewTraceResult) => ReactNode;
}

function placeKey(place: EvidencePlace) {
	return JSON.stringify([place.sourceKind, place.path, place.startLine, place.endLine, place.side]);
}

function placeLabel(place: EvidencePlace) {
	return [citationLocation(place), citationSide(place)].filter(Boolean).join(" · ");
}

export function ReviewCaseEvidence({
	practices,
	results,
	total,
	outcome,
	selected,
	renderEvidence,
	renderFeedback,
}: ReviewCaseEvidenceProps) {
	const displayed =
		outcome === undefined ? results : results.filter((result) => result.outcome === outcome);
	const [resultId, selectResult] = useState(selected);
	const [placeId, selectPlace] = useState<string>();
	const result = displayed.find(({ id }) => id === resultId) ?? displayed[0];
	const places = result?.places.filter((place) => placeLabel(place).length > 0) ?? [];
	const place = places.find((entry) => placeKey(entry) === placeId) ?? places[0];
	const linked = resultsAtPlace(results, result, place);
	const planned =
		outcome === undefined
			? practices
			: practices.filter((practice) =>
					displayed.some((entry) => entry.practiceSlug === practice.practiceSlug),
				);
	return (
		<div className="space-y-4">
			{total !== undefined && total > results.length && (
				<p className="text-sm text-muted-foreground">
					Showing {results.length} of {total} results.
				</p>
			)}
			<div className="grid min-w-0 gap-4 xl:grid-cols-[minmax(12rem,1fr)_minmax(0,1.4fr)_minmax(12rem,1fr)]">
				<section aria-labelledby="review-evidence-practices" className="min-w-0 space-y-3">
					<h2 id="review-evidence-practices" className="text-base font-semibold">
						Practices
					</h2>
					{planned.length === 0 && <p className="text-muted-foreground">No practices to show.</p>}
					<ItemGroup render={<ul />} variant="outline">
						{planned.map((practice) => {
							const own = displayed.filter(
								({ practiceSlug }) => practiceSlug === practice.practiceSlug,
							);
							const first = own[0];
							return (
								<ReviewPracticeRow
									key={practice.practiceSlug}
									name={
										first === undefined ? (
											practice.practiceName
										) : (
											<Toggle
												variant="quiet"
												size="sm"
												pressed={result?.practiceSlug === practice.practiceSlug}
												onPressedChange={() => {
													selectResult(first.id);
													selectPlace(undefined);
												}}
											>
												{practice.practiceName}
											</Toggle>
										)
									}
									version={practice.number}
									state={
										own.length === 1 && first !== undefined
											? { outcome: first.outcome }
											: { status: practice.status }
									}
								>
									{own.length > 1 && (
										<ul className="space-y-1 px-4 pb-3">
											{own.map((entry) => (
												<li key={entry.id}>
													<Toggle
														variant="quiet"
														size="sm"
														pressed={result?.id === entry.id}
														onPressedChange={() => {
															selectResult(entry.id);
															selectPlace(undefined);
														}}
													>
														{entry.summary ?? entry.item.label}
													</Toggle>
												</li>
											))}
										</ul>
									)}
								</ReviewPracticeRow>
							);
						})}
					</ItemGroup>
				</section>
				<section aria-labelledby="review-evidence-places" className="min-w-0 space-y-3">
					<h2 id="review-evidence-places" className="text-base font-semibold">
						Quoted evidence
					</h2>
					{places.length > 0 && (
						<ul className="flex flex-wrap gap-2">
							{places.map((entry) => (
								<li key={placeKey(entry)}>
									<Toggle
										variant="outline"
										size="sm"
										pressed={entry === place}
										onPressedChange={() => selectPlace(placeKey(entry))}
									>
										{placeLabel(entry)}
									</Toggle>
								</li>
							))}
						</ul>
					)}
					{result === undefined ? (
						<p className="text-muted-foreground">There is no result to read yet.</p>
					) : (
						<>
							<p className="text-muted-foreground">
								This review record shows the passages it quoted. It has no full captured file to
								open here.
							</p>
							{result.evidenceHidden ? (
								<p>The evidence is unavailable to you.</p>
							) : (
								renderEvidence(result, place)
							)}
						</>
					)}
				</section>
				<section aria-labelledby="review-evidence-results" className="min-w-0 space-y-3">
					<h2 id="review-evidence-results" className="text-base font-semibold">
						Results at this place
					</h2>
					{linked.length === 0 && <p className="text-muted-foreground">No results are linked.</p>}
					<ItemGroup render={<ul />} variant="outline">
						{linked.map((entry) => (
							<li className="min-w-0 space-y-2 px-4 py-3" key={entry.id} id={`result-${entry.id}`}>
								<p>
									{
										practices.find((practice) => practice.practiceSlug === entry.practiceSlug)
											?.practiceName
									}
								</p>
								<InlineLink render={<DetailStackLink entry={resultLevel(entry.id)} single />}>
									{entry.summary ?? "Open result"}
								</InlineLink>
								{entry.problems.length > 0 && (
									<ul className="list-disc space-y-1 pl-4">
										{entry.problems.map(({ id, summary }) => (
											<li key={id}>{summary}</li>
										))}
									</ul>
								)}
								{renderFeedback(entry)}
							</li>
						))}
					</ItemGroup>
				</section>
			</div>
		</div>
	);
}

function resultsAtPlace(
	results: ReviewTraceResult[],
	result: ReviewTraceResult | undefined,
	place: EvidencePlace | undefined,
) {
	if (place === undefined) {
		return result === undefined ? [] : [result];
	}
	return results.filter((entry) =>
		entry.places.some((candidate) => placeKey(candidate) === placeKey(place)),
	);
}
