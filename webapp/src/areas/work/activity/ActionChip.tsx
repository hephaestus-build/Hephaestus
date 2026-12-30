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

/**
 * How a chip names what happened, by the room it has. `labelled` — a tile, a chart's legend — is
 * the icon, how often and what: "82 on code". `count` — a table cell, dense and headed by its
 * column — is the icon and how often. `work` is one piece of work's row, where a lifecycle event
 * reads by its label ("Merged") because it happens once, and a comment by its count because it
 * piles up. Each keeps the whole phrase in its tooltip and its accessible name.
 */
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
	const byLabel = display === "work" && def.chip === "label";
	const phrase = capitalise(
		byLabel ? actionPhrase(action) : countPhrase(action.kind, action.count, grammar),
	);
	return (
		<CountChip icon={def.icon} tone={def.tone} phrase={phrase}>
			<span
				aria-hidden
				className={cn(byLabel ? "text-muted-foreground" : "font-medium tabular-nums")}
			>
				{byLabel ? def.label : formatNumber(action.count)}
			</span>
			{byLabel && action.count > 1 && (
				<span aria-hidden className="font-medium tabular-nums">
					×{formatNumber(action.count)}
				</span>
			)}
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
	/** The whole phrase, its tooltip and its accessible name: "12 code changes reviewed". */
	phrase: string;
	/** What the chip shows after its icon, hidden from assistive technology, which reads `phrase`. */
	children: ReactNode;
}

/** An icon in its tone and what it counts, spoken as one phrase: every chip's shape. */
export function CountChip({ icon: Icon, tone, phrase, children }: CountChipProps) {
	return (
		<Tooltip>
			<TooltipTrigger
				render={<span role="img" aria-label={phrase} />}
				className="inline-flex items-center gap-1 align-middle text-sm whitespace-nowrap"
			>
				<Icon size={16} className={cn("shrink-0", ACTIVITY_TONES[tone])} />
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
				<span key={action.kind} className="inline-flex">
					<ActionChip action={action} display={display} provider={provider} />
					{index < shown.length - 1 && <span className="sr-only">, </span>}
				</span>
			))}
		</span>
	);
}
