import type { ReactNode } from "react";
import type { RunOutcome } from "@/api/types.gen";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";
import { Button } from "@/components/ui/button";
import { Collapsible, CollapsibleSummary, CollapsibleContent } from "@/components/ui/collapsible";
import { runReason, outcome } from "./run-history";

interface Props {
	visible: RunOutcome[];
	stopping: boolean;
	onOpen: (item: RunOutcome) => void;
	answer: (resultId: string) => ReactNode;
	repeat?: (item: RunOutcome) => ReactNode;
}
export function ReviewFindings({ visible, stopping, onOpen, answer, repeat }: Props) {
	if (visible.length === 0) {
		return <p>No checks are available.</p>;
	}
	const findings = visible.filter((item) => item.verdict === "NOT_MET");
	const met = visible.filter((item) => item.verdict === "MET");
	const skipped = visible.filter((item) => item.verdict === "DOES_NOT_APPLY");
	const gaps = visible.filter(
		(item) =>
			item.verdict === "COULD_NOT_DETERMINE" ||
			(item.verdict === undefined && item.state !== "open"),
	);
	const active = visible.filter((item) => item.state === "open");
	function check(item: RunOutcome, Heading: "h2" | "h3") {
		const verdict = outcome(item.verdict);
		return (
			<article className="space-y-2 border-t py-4" key={item.target}>
				<div className="flex flex-wrap items-center gap-2">
					<Heading className="font-medium">{item.practiceName}</Heading>
					{verdict && <StatusBadge def={definitionFor(OUTCOME_DEFS, verdict)} />}
				</div>
				{item.resultId !== undefined && answer(item.resultId)}
				{item.reason !== undefined && <p>{runReason(item.reason)}</p>}
				<div className="flex flex-wrap items-center gap-3">
					<Button
						size="inline"
						variant="ghost"
						aria-label={`How this was checked · ${item.practiceName ?? "Practice"}`}
						onClick={() => onOpen(item)}
					>
						How this was checked
					</Button>
					{repeat?.(item)}
				</div>
			</article>
		);
	}
	return (
		<>
			<p aria-live="polite">
				{findings.length} to improve · {met.length} met · {skipped.length}{" "}
				{skipped.length === 1 ? "doesn’t" : "don’t"} apply · {gaps.length} couldn’t be checked
			</p>
			{active.length > 0 && (
				<p role="status">
					{stopping
						? "Stopping review…"
						: `Checking ${active
								.map((item) => item.practiceName)
								.filter(Boolean)
								.join(", ")}…`}
				</p>
			)}
			{findings.map((item) => check(item, "h2"))}
			{gaps.length > 0 && (
				<section>
					<h2 className="font-semibold">Couldn’t be checked</h2>
					{gaps.map((item) => check(item, "h3"))}
				</section>
			)}
			{met.length > 0 && (
				<Collapsible>
					<CollapsibleSummary>Met · {met.length}</CollapsibleSummary>
					<CollapsibleContent>{met.map((item) => check(item, "h2"))}</CollapsibleContent>
				</Collapsible>
			)}
			{skipped.length > 0 && (
				<Collapsible>
					<CollapsibleSummary>Does not apply · {skipped.length}</CollapsibleSummary>
					<CollapsibleContent>{skipped.map((item) => check(item, "h2"))}</CollapsibleContent>
				</Collapsible>
			)}
		</>
	);
}
