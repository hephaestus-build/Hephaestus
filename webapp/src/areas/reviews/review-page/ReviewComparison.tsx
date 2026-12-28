import { useState, type ReactNode } from "react";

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
	before,
	after,
	renderQuotes,
}: {
	before: CaseResultSummary[];
	after: CaseResultSummary[];
	renderQuotes: (before: string | undefined, after: string | undefined) => ReactNode;
}) {
	const rows = compareResults(before, after);
	const [open, select] = useState<string>();
	const current = rows.find((row) => row.key === open) ?? rows[0];
	return (
		<div className="space-y-4">
			{rows.length === 0 ? (
				<p>No results are available to compare.</p>
			) : (
				<Table>
					<TableHeader>
						<TableRow>
							<TableHead scope="col">Practice</TableHead>
							<TableHead scope="col">Previous</TableHead>
							<TableHead scope="col">This review</TableHead>
							<TableHead scope="col">Change</TableHead>
						</TableRow>
					</TableHeader>
					<TableBody>
						{rows.map((row) => (
							<TableRow key={row.key}>
								<TableHead scope="row" className="whitespace-normal">
									<Toggle
										variant="quiet"
										pressed={current?.key === row.key}
										className="h-auto text-start whitespace-normal"
										onPressedChange={() => select(row.key)}
									>
										{row.name}
									</Toggle>
									{row.subject !== undefined && (
										<span className="block text-muted-foreground">{row.subject}</span>
									)}
								</TableHead>
								<TableCell>{outcome(row.before, row.unpaired)}</TableCell>
								<TableCell>{outcome(row.after, row.unpaired)}</TableCell>
								<TableCell>
									{row.unpaired ? "Results cannot be paired" : changeLabel(row.before, row.after)}
								</TableCell>
							</TableRow>
						))}
					</TableBody>
				</Table>
			)}
			{current !== undefined && (
				<section aria-label={`Quotes for ${current.name}`} className="space-y-2">
					<h3 className="font-semibold">Quoted places</h3>
					<p className="text-muted-foreground">{current.name}</p>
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

function changeLabel(before: CaseResultSummary | undefined, after: CaseResultSummary | undefined) {
	if (before === undefined) {
		return "New result";
	}
	if (after === undefined) {
		return "No result this time";
	}
	if (before.outcome === after.outcome) {
		return "Same outcome";
	}
	return after.outcome === "MET" ? "Now met" : "Outcome changed";
}

function compareResults(before: CaseResultSummary[], after: CaseResultSummary[]) {
	// Without a subject, two results for one practice cannot be paired reliably.

	const old = grouped(before);
	const next = grouped(after);
	return [...new Set([...next.keys(), ...old.keys()])].flatMap((key) => {
		const previous = old.get(key) ?? [];
		const current = next.get(key) ?? [];
		if (
			previous.length > 1 ||
			current.length > 1 ||
			(previous.length > 0 && current.length > 0 && current[0]?.context?.subject === undefined)
		) {
			return [
				...previous.map((entry) => comparisonRow(entry.id, entry, undefined, true)),
				...current.map((entry) => comparisonRow(entry.id, undefined, entry, true)),
			];
		}
		return [comparisonRow(key, previous[0], current[0])];
	});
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
	};
}

export function QuotedChanges({
	before,
	after,
}: {
	before: EvidenceCitation[];
	after: EvidenceCitation[];
}) {
	const old = new Map(
		before
			.filter(({ quote }) => quote !== null)
			.map((citation) => [evidencePlaceKey(citation), citation]),
	);
	const next = new Map(
		after
			.filter(({ quote }) => quote !== null)
			.map((citation) => [evidencePlaceKey(citation), citation]),
	);
	const keys = [...new Set([...next.keys(), ...old.keys()])];
	if (keys.length === 0) {
		return <p>No quoted passages are available for this practice.</p>;
	}
	return (
		<ul className="divide-y rounded-md border">
			{keys.map((key) => {
				const previous = old.get(key);
				const current = next.get(key);
				const place = current ?? previous;
				return place === undefined ? null : (
					<li className="space-y-2 p-3" key={key}>
						<p className="font-medium wrap-anywhere">
							{citationLocation(place) ?? place.path ?? evidenceSourceDef(place.sourceKind).label}
						</p>
						<p className="text-muted-foreground">{quoteChange(previous, current)}</p>
						{previous !== undefined &&
							current !== undefined &&
							previous.quote !== current.quote && (
								<dl className="grid gap-3 sm:grid-cols-2">
									<div className="min-w-0">
										<dt className="font-medium">Previous</dt>
										<dd className="wrap-anywhere whitespace-pre-wrap">{previous.quote}</dd>
									</div>
									<div className="min-w-0">
										<dt className="font-medium">This review</dt>
										<dd className="wrap-anywhere whitespace-pre-wrap">{current.quote}</dd>
									</div>
								</dl>
							)}
					</li>
				);
			})}
		</ul>
	);
}

function quoteChange(before: EvidenceCitation | undefined, after: EvidenceCitation | undefined) {
	if (before === undefined) {
		return "Quoted in this review";
	}
	if (after === undefined) {
		return "Quoted in the previous review";
	}
	return before.quote === after.quote ? "Same quoted text" : "Quoted text changed";
}
