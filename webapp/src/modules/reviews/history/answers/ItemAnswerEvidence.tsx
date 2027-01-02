import { type ReactNode, use } from "react";

import type { RecordedCheck, WorkEvidence, WorkFinding } from "@/api/types.gen";
import { LazyWorkPlaceNote, PartOnly } from "@/domain/evidence/evidence-scope";
import { hasText } from "@/lib/text";

import { partOf } from "@/modules/reviews/checks/review-answers";
import { WorkEvidenceList } from "@/modules/reviews/checks/WorkEvidenceList";

export interface ItemAnswerEvidenceProps {
	check: RecordedCheck;
	/** The active Findings that explain the answer. */
	findings: readonly WorkFinding[];
}

/**
 * What one answer rests on, for the page of the work itself. An explanation and a Finding stand as a
 * note at their place in the work, and the answer links to it. What has no place on the page stands
 * here, with its words.
 */
export function ItemAnswerEvidence({ check, findings }: ItemAnswerEvidenceProps) {
	const partOnly = use(PartOnly);
	const part = partOf(check);
	const inFindings = new Set(findings.flatMap(({ evidence }) => evidence.map(placeKey)));
	const evidence = check.evidence.filter((entry) => !inFindings.has(placeKey(entry)));
	const places = evidence.filter(isInTheWork);
	return (
		<div className="grid min-w-0 gap-3">
			{!partOnly && part !== undefined && (
				<p className="text-xs wrap-anywhere text-muted-foreground">{part}</p>
			)}
			{/* An explanation that rests on several places belongs to none of them. */}
			<Cited
				label="What the answer rests on"
				evidence={evidence}
				place={places.length === 1 ? places[0] : undefined}
			>
				{hasText(check.explanation) && <Words>{check.explanation}</Words>}
			</Cited>
			{findings.map((finding) => (
				<Cited
					key={finding.id}
					label={`What shows it: ${finding.statement}`}
					evidence={finding.evidence}
					place={finding.evidence.find(isInTheWork)}
				>
					<p className="font-medium wrap-anywhere">{finding.statement}</p>
					{hasText(finding.explanation) && <Words>{finding.explanation}</Words>}
				</Cited>
			))}
		</div>
	);
}

function Words({ children }: { children: string }) {
	return <p className="wrap-anywhere whitespace-pre-wrap">{children}</p>;
}

function Cited({
	label,
	evidence,
	place,
	children,
}: {
	label: string;
	evidence: readonly WorkEvidence[];
	/** The one place that takes the words. Without it they stand before the list. */
	place?: WorkEvidence;
	children: ReactNode;
}) {
	const partOnly = use(PartOnly);
	const list = (entries: readonly WorkEvidence[]) =>
		entries.length > 0 && <WorkEvidenceList label={label} evidence={entries} />;
	if (place === undefined || children === false) {
		return partOnly ? null : (
			<>
				{children}
				{list(evidence)}
			</>
		);
	}
	return (
		<>
			<LazyWorkPlaceNote
				evidence={place}
				fallback={
					<>
						{children}
						{list([place])}
					</>
				}
			>
				{children}
			</LazyWorkPlaceNote>
			{!partOnly && list(evidence.filter((entry) => entry !== place))}
		</>
	);
}

function isInTheWork({ kind, ofReviewedWork, open }: WorkEvidence): boolean {
	return kind === "LOCATION" && ofReviewedWork && open;
}

function placeKey(evidence: WorkEvidence): string {
	return JSON.stringify(evidence);
}
