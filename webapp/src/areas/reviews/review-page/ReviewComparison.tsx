import { cn } from "cn";
import { useState, type ReactNode } from "react";
import { reviewChange } from "@/components/practice-vocabulary/review-change";

import type { EvidenceCitation } from "@/api/types.gen";
import { citationLocation } from "@/areas/reviews/admin/practice-reviews/ResultEvidence";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { evidenceSourceDef } from "@/components/practice-vocabulary/evidence-source-defs";
import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";
import { Toggle } from "@/components/ui/toggle";

import { caseSubjectKey, evidencePlaceKey, type CaseResultSummary } from "./review-case-model";

export function ReviewComparison({
	own = false,
	before,
	after,
	renderQuotes,
}: {
	/** A member sees their own results and results about the work, without subject IDs. */
	own?: boolean;
	before: CaseResultSummary[];
	after: CaseResultSummary[];
	renderQuotes: (before: string | undefined, after: string | undefined) => ReactNode;
}) {
	const rows = compareResults(before, after, own);
	const [open, select] = useState<string | null>();
	const current = open === null ? undefined : (rows.find((row) => row.key === open) ?? rows[0]);
	return (
		<div className="space-y-4">
			{rows.length === 0 ? (
				<p>No results are available to compare.</p>
			) : (
				<Table bordered aria-label="Results by practice">
					<TableHeader>
						<TableRow variant="static">
							<TableHead scope="col">Practice</TableHead>
							<TableHead scope="col">Previous</TableHead>
							<TableHead scope="col">This review</TableHead>
						</TableRow>
					</TableHeader>
					<TableBody>
						{rows.map((row) => (
							<TableRow key={row.key} variant={current?.key === row.key ? "highlighted" : "static"}>
								<TableHead scope="row" variant="body">
									<Toggle
										variant="quiet"
										pressed={current?.key === row.key}
										className="h-auto text-start whitespace-normal"
										onPressedChange={(pressed) => select(pressed ? row.key : null)}
									>
										<span className="flex min-w-28 flex-col items-start wrap-anywhere">
											<span>{row.name}</span>
											{row.subject !== undefined && (
												<span className="font-normal text-muted-foreground">{row.subject}</span>
											)}
											<span className="text-xs font-normal text-muted-foreground">
												{row.change.label}
											</span>
										</span>
									</Toggle>
								</TableHead>
								<TableCell>{outcome(row.before, row.unpaired)}</TableCell>
								<TableCell>{outcome(row.after, row.unpaired)}</TableCell>
							</TableRow>
						))}
					</TableBody>
				</Table>
			)}
			{current !== undefined && (
				<section aria-label={`Quotes for ${current.name}`} className="space-y-2">
					<h2 className="flex flex-wrap items-baseline gap-x-2 text-sm font-medium">
						{current.name}
						{current.subject !== undefined && (
							<span className="font-normal text-muted-foreground">{current.subject}</span>
						)}
					</h2>
					{renderQuotes(current.before?.id, current.after?.id)}
				</section>
			)}
		</div>
	);
}

function outcome(result: CaseResultSummary | undefined, unpaired: boolean) {
	if (result === undefined) {
		return unpaired ? "—" : "No result";
	}
	return <StatusBadge def={definitionFor(OUTCOME_DEFS, result.outcome)} />;
}

function compareResults(before: CaseResultSummary[], after: CaseResultSummary[], own: boolean) {
	const old = grouped(before);
	const next = grouped(after);
	return [...new Set([...next.keys(), ...old.keys()])]
		.flatMap((key) => {
			const previous = old.get(key) ?? [];
			const current = next.get(key) ?? [];
			if (
				previous.length > 1 ||
				current.length > 1 ||
				(previous.length === 0 && ambiguous(before, current[0])) ||
				(current.length === 0 && ambiguous(after, previous[0])) ||
				(!own &&
					previous.length > 0 &&
					current.length > 0 &&
					current[0]?.context?.subject === undefined)
			) {
				return [
					...previous.map((entry) => comparisonRow(`before-${entry.id}`, entry, undefined, true)),
					...current.map((entry) => comparisonRow(`after-${entry.id}`, undefined, entry, true)),
				];
			}
			return [comparisonRow(key, previous[0], current[0])];
		})
		.sort((a, b) => a.change.order - b.change.order);
}

function ambiguous(results: CaseResultSummary[], other: CaseResultSummary | undefined) {
	return results.some(
		(result) =>
			result.practiceSlug === other?.practiceSlug &&
			(!result.context?.subject || !other.context?.subject),
	);
}

function grouped(results: CaseResultSummary[]) {
	const groups = new Map<string, CaseResultSummary[]>();
	for (const result of results) {
		const key = JSON.stringify([result.practiceSlug, caseSubjectKey(result.context?.subject)]);
		const group = groups.get(key) ?? [];
		group.push(result);
		groups.set(key, group);
	}
	return groups;
}

function comparisonRow(
	key: string,
	before: CaseResultSummary | undefined,
	after: CaseResultSummary | undefined,
	unpaired = false,
) {
	const displayed = after ?? before;
	return {
		key,
		name: displayed?.practiceName ?? "",
		subject: displayed?.context?.subject?.name,
		before,
		after,
		unpaired,
		change: unpaired
			? { order: 1, label: "Results can’t be paired" }
			: reviewChange(before ? [before] : [], after ? [after] : []),
	};
}

export function QuotedChanges({
	before,
	after,
}: {
	before: EvidenceCitation[];
	after: EvidenceCitation[];
}) {
	const old = quotedPlaces(before);
	const next = quotedPlaces(after);
	const keys = [...new Set([...next.keys(), ...old.keys()])];
	if (keys.length === 0) {
		return <p>No quoted passages are available for this practice.</p>;
	}
	return (
		<ul className="divide-y rounded-md border text-sm">
			{keys.map((key) => {
				const previous = old.get(key) ?? [];
				const current = next.get(key) ?? [];
				const place = current[0] ?? previous[0];
				if (!place) {
					return null;
				}
				const same =
					previous.length === current.length &&
					previous.every(({ quote }, i) => quote === current[i]?.quote);
				const code = evidenceSourceDef(place.sourceKind).locator === "code";
				return (
					<li className="space-y-2 p-3" key={key}>
						<div className="flex flex-wrap items-baseline justify-between gap-x-3 gap-y-1">
							<span className="font-medium wrap-anywhere">
								{citationLocation(place) ?? place.path ?? evidenceSourceDef(place.sourceKind).label}
							</span>
							<span className="text-xs text-muted-foreground">
								{same ? "Same quoted text" : quoteChange(previous, current)}
							</span>
						</div>
						<dl className="divide-y rounded-md border">
							{!same && previous.length > 0 && (
								<Passages code={code} label="Previous" citations={previous} />
							)}
							{current.length > 0 && (
								<Passages
									code={code}
									label={same ? "Both reviews" : "This review"}
									citations={current}
									current={!same}
								/>
							)}
						</dl>
					</li>
				);
			})}
		</ul>
	);
}

function Passages({
	code,
	label,
	citations,
	current = false,
}: {
	code: boolean;
	label: string;
	citations: EvidenceCitation[];
	current?: boolean;
}) {
	return (
		<div className={cn("grid gap-1 px-3 py-2 sm:grid-cols-[6rem_1fr]", current && "bg-marked/20")}>
			<dt className="text-muted-foreground">{label}</dt>
			<dd className="min-w-0 space-y-2 wrap-anywhere whitespace-pre-wrap">
				{citations.map(({ quote }, index) => (
					<blockquote key={index}>{code ? <code>{quote}</code> : quote}</blockquote>
				))}
			</dd>
		</div>
	);
}

function quotedPlaces(citations: EvidenceCitation[]) {
	const places = new Map<string, EvidenceCitation[]>();
	for (const citation of citations) {
		if (citation.quote === null) {
			continue;
		}
		const key = JSON.stringify([evidencePlaceKey(citation), citation.sourcePath]);
		const passages = places.get(key) ?? [];
		passages.push(citation);
		places.set(key, passages);
	}
	return places;
}

function quoteChange(previous: EvidenceCitation[], current: EvidenceCitation[]) {
	if (previous.length === 0) {
		return "Quoted in this review";
	}
	if (current.length === 0) {
		return "Quoted in the previous review";
	}
	return "Quoted text changed";
}
