import { cn } from "cn";
import { definitionFor } from "@/components/patterns/status/status-def";
import { OUTCOME_DEFS, type Outcome } from "@/components/practice-vocabulary/outcome-defs";
import { countOf } from "@/lib/text";
import { resultSummary } from "./check-words";

import {
	type LineageFeedback,
	type LineageCheck,
	type NumberedById,
	toneChip,
} from "./lineage-chain";

export function resultChipClass({
	outcome,
	ringed = false,
	size = "md",
	className,
}: {
	outcome: Outcome;
	ringed?: boolean;
	size?: "sm" | "md";
	className?: string;
}): string {
	return cn(
		"inline-flex shrink-0 items-center justify-center rounded-full border font-semibold tabular-nums",
		size === "md" ? "size-[1.125rem] text-2xs" : "size-4 text-2xs leading-none",
		toneChip(definitionFor(OUTCOME_DEFS, outcome).badgeVariant),
		outcome === "DOES_NOT_APPLY" && "bg-background",
		ringed && "ring-2 ring-foreground ring-offset-1 ring-offset-background",
		className,
	);
}

/**
 * One check as a small numbered chip in its verdict's tone. Does not apply is hollow, so it does
 * not read as could not determine, which shares its grey. The level's traced check is ringed. The
 * words are for a screen reader only, since the number alone says nothing there.
 */
export function LineageCheckChip({
	check,
	number,
	size = "md",
	ringed,
	withSummary = false,
	className,
	connector,
}: {
	check: LineageCheck;
	number: number;
	size?: "sm" | "md";
	ringed: boolean;
	/** Says the check's summary to a screen reader too, where nothing beside the chip does. */
	withSummary?: boolean;
	className?: string;
	connector?: string;
}) {
	const outcome = definitionFor(OUTCOME_DEFS, check.outcome);
	const words = [
		`Check ${number}, ${outcome.label.toLowerCase()}`,
		withSummary ? `: ${resultSummary(check)}` : "",
	].join("");
	return (
		<span
			data-check-chip={number}
			data-check-id={check.id}
			data-connector={connector}
			data-ringed={ringed}
			className={resultChipClass({
				outcome: check.outcome,
				ringed,
				size,
				className,
			})}
		>
			<span aria-hidden>{number}</span>
			<span className="sr-only">{words}</span>
		</span>
	);
}

export function LineageSourceChips({
	feedback,
	byId,
	elsewhere,
	connectors = false,
	fromClassName,
}: {
	feedback: LineageFeedback;
	byId: NumberedById;
	connectors?: boolean;
	elsewhere?: "an earlier review" | "a later review";
	fromClassName?: string;
}) {
	if (feedback.basis.length === 0) {
		// The server leaves out the links to a personal review's checks.
		return <span>Checks not listed</span>;
	}
	const known = feedback.basis
		.map((id) => byId.get(id))
		.filter((entry) => entry !== undefined)
		.sort((a, b) => a.number - b.number);
	const unknown = feedback.basis.length - known.length;
	const counted = known.length > 0 ? `+ ${unknown}` : countOf(unknown, "check", "checks");
	const rest = `${counted} ${elsewhere === undefined ? "not listed" : `of ${elsewhere}`}`;
	return (
		<span className="flex flex-wrap items-center gap-1.5">
			<span className={fromClassName}>From</span>
			{known.map(({ check, number }) => (
				<LineageCheckChip
					key={check.id}
					check={check}
					number={number}
					size="sm"
					ringed={false}
					connector={connectors ? `use:${feedback.id}` : undefined}
				/>
			))}
			{unknown > 0 && <span>{rest}</span>}
		</span>
	);
}
