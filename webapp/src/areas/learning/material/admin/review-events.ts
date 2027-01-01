import {
	ArchiveIcon,
	BookOpenCheckIcon,
	CircleDashedIcon,
	EyeIcon,
	FilePenLineIcon,
	GitCommitHorizontalIcon,
	GitMergeIcon,
	GitPullRequestArrowIcon,
	GitPullRequestClosedIcon,
	LinkIcon,
	ListChecksIcon,
	type LucideIcon,
	MessageSquareTextIcon,
	MessagesSquareIcon,
} from "lucide-react";

import type { ItemEventOption, PracticeItemTypeOption } from "@/api/types.gen";
import type { WorkOption } from "@/domain/items/work-options";

/**
 * Where an event sits in the life of one item.
 *
 * Bands rather than one ordered line, because an item's events are not a queue: those in the middle
 * repeat in no fixed order, and those at the end are alternatives to each other.
 */
export type EventPhase = "start" | "during" | "end";

export const PHASE_LABEL: Record<EventPhase, string> = {
	start: "Starts",
	during: "Along the way",
	end: "Ends",
};

/**
 * What this build knows about one event beyond what the wire carries. Deliberately no `label`:
 * `ItemEventOption.label` is authoritative, and a second copy would be a second truth.
 */
export interface EventDef {
	/** Distinct within an item kind, so the strip reads in greyscale (WCAG 2.2 SC 1.4.1). */
	icon: LucideIcon;
	phase: EventPhase;
	/**
	 * True where the event happens repeatedly on one item, which makes it a decision about volume
	 * the strip has to state up front.
	 */
	repeats: boolean;
}

/**
 * Event names are an open vocabulary — the client receives a bare `string` — so a domain may
 * declare an event this build has never met; `eventDef` answers one with its fallback.
 */
const EVENTS: Record<string, EventDef> = {
	opened: { icon: GitPullRequestArrowIcon, phase: "start", repeats: false },
	ready_for_review: { icon: EyeIcon, phase: "during", repeats: false },
	new_version: {
		icon: GitCommitHorizontalIcon,
		phase: "during",
		repeats: true,
	},
	checks_completed: { icon: ListChecksIcon, phase: "during", repeats: true },
	edited: { icon: FilePenLineIcon, phase: "during", repeats: true },
	linked_issue_updated: { icon: LinkIcon, phase: "during", repeats: true },
	merged: { icon: GitMergeIcon, phase: "end", repeats: false },
	closed: { icon: GitPullRequestClosedIcon, phase: "end", repeats: false },

	submitted: {
		icon: MessageSquareTextIcon,
		phase: "start",
		repeats: false,
	},

	settled: { icon: MessagesSquareIcon, phase: "end", repeats: false },

	published: { icon: BookOpenCheckIcon, phase: "start", repeats: false },

	archived: { icon: ArchiveIcon, phase: "end", repeats: false },
};

const UNKNOWN_EVENT: EventDef = { icon: CircleDashedIcon, phase: "during", repeats: false };

export function eventDef(name: string): EventDef {
	return EVENTS[name] ?? UNKNOWN_EVENT;
}

export function eventProvider(option: ItemEventOption, sources: readonly WorkOption[]) {
	if (option.raisedBy.length === 1) {
		return option.raisedBy[0];
	}
	const matches = sources.filter(
		(source) =>
			option.raisedBy.includes(source.provider) &&
			source.events.some((event) => event.practiceEvent === option.name),
	);
	return matches.length === 1 ? matches[0]?.provider : undefined;
}

export const WITHDRAWN_EVENT_LABEL = "An event this version no longer offers";

/** Keep unsupported selected events visible so the author can remove them before saving; never expose their wire ids as labels. */
export function withdrawnEvents(
	itemType: PracticeItemTypeOption,
	selected: readonly string[],
): ItemEventOption[] {
	const offered = new Set(itemType.events.map((option) => option.name));
	return selected
		.filter((name) => !offered.has(name))
		.map((name) => ({
			name,
			label: WITHDRAWN_EVENT_LABEL,
			recommended: false,
			connected: false,
			raisedBy: [],
		}));
}

export function eventLabel(name: string, events: readonly ItemEventOption[]): string {
	return events.find((option) => option.name === name)?.label ?? WITHDRAWN_EVENT_LABEL;
}

export interface EventBand {
	phase: EventPhase;
	events: ItemEventOption[];
}

const PHASE_ORDER: EventPhase[] = ["start", "during", "end"];

export function eventBands(events: readonly ItemEventOption[]): EventBand[] {
	return PHASE_ORDER.map((phase) => ({
		phase,
		events: events.filter((option) => eventDef(option.name).phase === phase),
	})).filter((band) => band.events.length > 0);
}
