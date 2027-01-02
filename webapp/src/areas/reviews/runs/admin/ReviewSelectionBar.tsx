import { RouteIcon, XIcon } from "lucide-react";

import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { Button, buttonVariants } from "@/components/ui/button";
import { ButtonGroup, ButtonGroupText } from "@/components/ui/button-group";
import { Skeleton } from "@/components/ui/skeleton";
import type { ProviderReference } from "@/domain/items/item-reference";
import { ItemReference } from "@/domain/items/ItemReference";
import type { PanelState } from "@/lib/panel-state";

import type { RecordRef } from "@/domain/reviews/review-runs";
import { traceLevel } from "./record-selection";
import type { ReviewSelectionKind } from "./review-selection";

/** The selection's name, read from its record: never its id, which no reader knows it by. */
export type ReviewSelectionName = PanelState<{
	name: string;
	reference?: ProviderReference;
	time?: string;
}>;

export interface ReviewSelectionBarProps {
	kind: ReviewSelectionKind;
	name: ReviewSelectionName;
	/** The tracked record, whose trace "Show trace" opens. */
	trace?: RecordRef;
	onClear: () => void;
}

const TRACE_BUTTON = buttonVariants({ variant: "outline", size: "sm" });

const UNNAMED: Record<ReviewSelectionKind, string> = {
	item: "a piece of work",
	review: "a review",
	check: "a check",
	feedback: "a piece of feedback",
	practice: "a practice",
};

/**
 * The one record tracked from a row, above every tab, so the reader always sees what the tables are
 * narrowed to and can stop tracking it in one step. "Show trace" opens the record's trace over the
 * tab.
 */
export function ReviewSelectionBar({ kind, name, trace, onClear }: ReviewSelectionBarProps) {
	const shown = name.status === "ready" ? name.name : UNNAMED[kind];
	let label;
	if (name.status === "loading") {
		label = (
			<>
				<Skeleton aria-hidden className="h-4 w-40 max-w-full" />
				<span className="sr-only">{UNNAMED[kind]}</span>
			</>
		);
	} else if (name.status === "ready" && name.reference) {
		label = (
			<span className="w-64 min-w-0 py-1 wrap-anywhere">
				{kind === "review" && "Review of "}
				<ItemReference to={name.reference} level={kind === "review" ? "short" : "placed"} quiet />
				{name.time !== undefined && <> · {name.time}</>}
			</span>
		);
	} else {
		label = (
			<span className="truncate font-medium" title={shown}>
				{shown}
			</span>
		);
	}
	return (
		<div
			role="group"
			aria-label="Selection"
			className="flex min-w-0 flex-wrap items-center gap-2 text-sm"
		>
			<ButtonGroup aria-label="Tracked record" className="min-w-0">
				<ButtonGroupText className="min-w-0 sm:max-w-md">
					<span className="shrink-0 text-muted-foreground">Tracking:</span>
					{label}
				</ButtonGroupText>
				<Button
					variant="outline"
					size="icon-sm"
					className="h-auto min-h-8 shrink-0!"
					aria-label={`Stop tracking (${shown})`}
					onClick={onClear}
				>
					<XIcon aria-hidden />
				</Button>
			</ButtonGroup>
			{trace !== undefined && (
				<DetailStackLink
					entry={traceLevel(trace)}
					single
					levelSearch={{ focus: undefined, queue: undefined }}
					className={TRACE_BUTTON}
				>
					<RouteIcon aria-hidden data-icon="inline-start" />
					Show trace
				</DetailStackLink>
			)}
		</div>
	);
}
