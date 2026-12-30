import type { ReactNode } from "react";

import { cn } from "cn";
import type { ActivityAction } from "@/api/types.gen";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";
import type { Glyph } from "@/integrations/define-integration";
import { formatNumber } from "@/lib/numbers";
import { capitalise } from "@/lib/text";
import { useActivityGrammar } from "./activity-grammar";

import { activityKind, actionPhrase, countPhrase } from "./activity-kind-defs";
import { ACTIVITY_TONES, type ActivityTone } from "./activity-tones";

/** Table headers supply the unit for `count`. Work rows spell out the entire action. */
export type ActionChipDisplay = "count" | "labelled" | "work";

export interface ActionChipProps {
	action: ActivityAction;
	display: ActionChipDisplay;
	provider?: string;
}

/** The accessible name and tooltip spell out counts even in a compact cell. */
export function ActionChip({ action, display, provider }: ActionChipProps) {
	const grammar = useActivityGrammar(provider);
	const def = activityKind(action.kind, grammar);
	const phrase = capitalise(
		display === "work" ? actionPhrase(action) : countPhrase(action.kind, action.count, grammar),
	);
	const work = display === "work";
	return (
		<CountChip
			icon={def.icon}
			ink={display === "labelled" ? def.ink : undefined}
			tone={work ? "muted" : def.tone}
			phrase={phrase}
			wrap={work}
		>
			<span aria-hidden className={cn("tabular-nums", !work && "font-medium")}>
				{work ? phrase : formatNumber(action.count)}
			</span>
			{display === "labelled" && (
				<span aria-hidden className="text-muted-foreground">
					{def.countLabel}
				</span>
			)}
		</CountChip>
	);
}

export interface CountChipProps {
	icon: Glyph;
	tone: ActivityTone;
	ink?: string;
	/** Full phrases in work rows can wrap. Counts in table cells stay together. */
	wrap?: boolean;
	/** The whole phrase, its tooltip and its accessible name: "12 code changes reviewed". */
	phrase: string;
	/** What the chip shows after its icon, hidden from assistive technology, which reads `phrase`. */
	children: ReactNode;
}

/** An icon in its tone and what it counts, spoken as one phrase: every chip's shape. */
export function CountChip({
	icon: Icon,
	ink,
	tone,
	phrase,
	wrap = false,
	children,
}: CountChipProps) {
	return (
		<Tooltip>
			<TooltipTrigger
				render={<span role="img" aria-label={phrase} />}
				className={cn(
					"inline-flex items-center gap-1 align-middle",
					wrap ? "text-xs" : "text-sm whitespace-nowrap",
				)}
			>
				<Icon size={wrap ? 14 : 16} className={cn("shrink-0", ink ?? ACTIVITY_TONES[tone])} />
				{children}
			</TooltipTrigger>
			<TooltipContent>{phrase}</TooltipContent>
		</Tooltip>
	);
}

/**
 * A table cell with nothing in it: one muted dash, which a column of figures reads past, read as
 * "None" under its column's header.
 */
export function NoneMark() {
	return (
		<span className="text-muted-foreground">
			<span aria-hidden>—</span>
			<span className="sr-only">None</span>
		</span>
	);
}

export interface ActionChipsProps {
	/** In the registry's order; a zero count shows nothing. */
	actions: readonly ActivityAction[];
	display: ActionChipDisplay;
	provider?: string;
	className?: string;
}

/** A row of chips, read aloud as a list of phrases: "3 approvals, 1 review requesting changes". */
export function ActionChips({ actions, display, provider, className }: ActionChipsProps) {
	const shown = actions.filter((action) => action.count > 0);
	return (
		<span className={cn("flex flex-wrap items-center gap-x-3 gap-y-1", className)}>
			{shown.map((action, index) => (
				<span key={action.kind} className="inline-flex min-w-0">
					<ActionChip action={action} display={display} provider={provider} />
					{index < shown.length - 1 && <span className="sr-only">, </span>}
				</span>
			))}
		</span>
	);
}
