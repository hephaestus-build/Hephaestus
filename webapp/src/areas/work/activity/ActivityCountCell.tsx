import { cn } from "cn";
import { UsersIcon, type LucideIcon } from "lucide-react";
import { definitionFor } from "@/components/patterns/status/status-def";
import { count } from "@/integrations/items/phrasing";
import { capitalise } from "@/lib/text";

import { formatNumber } from "@/lib/numbers";
import { CountChip, NoneMark } from "./ActionChip";
import {
	UNKNOWN_ACTIVITY_KIND_DEF,
	ACTIVITY_CATEGORY_DEFS,
	ACTIVITY_KIND_DEFS,
	type ActivityKind,
	countPhrase,
} from "./activity-kind-defs";
import type { PersonCounts } from "./activity-people-rows";
import type { ActivityTone } from "./activity-tones";

/** The table columns that count one category, each with the parts its cell shows. */
export type CountedCategory = "pull-requests" | "reviews" | "issues";

export interface ActivityCountCellProps {
	category: CountedCategory;
	counts: PersonCounts;
}

/**
 * One category's figures in a table row, in sort order: what the column sorts
 * by first, then what it holds — code changes opened and merged, code changes reviewed and whose
 * work, issues opened. Each part has a slot of its own width, right-aligned, so a column of rows
 * lines up part by part. A part with nothing in it leaves its slot empty, and a cell with nothing
 * at all is one dash. Below `sm` the parts stack, so a column is as wide as one part, and an empty
 * part leaves no slot.
 */
export function ActivityCountCell({ category, counts }: ActivityCountCellProps) {
	const parts = PARTS[category](counts);
	if (parts.every((part) => part.count === 0)) {
		return <NoneMark />;
	}
	const shown = parts.filter((part) => part.count > 0);
	return (
		// Above the row's stretched link, so a pointer reaches each part's tooltip.
		<span className="relative z-10 inline-flex flex-col items-end gap-0.5 align-middle sm:flex-row sm:items-center sm:justify-end sm:gap-2">
			{parts.map((part) => (
				<span
					key={part.key}
					className={cn(
						"inline-flex min-w-9 justify-end",
						part.count === 0 && "hidden sm:inline-flex",
					)}
				>
					{part.count > 0 && (
						<CountChip icon={part.icon} tone={part.tone} phrase={part.phrase}>
							<span aria-hidden className="font-medium tabular-nums">
								{formatNumber(part.count)}
							</span>
						</CountChip>
					)}
					{part.count > 0 && part !== shown.at(-1) && <span className="sr-only">, </span>}
				</span>
			))}
		</span>
	);
}

export function ActivityCountHeader({ category }: { category: CountedCategory }) {
	const Icon = HEADER_ICONS[category];
	return (
		// The sort button must reveal a four-digit figure past the pinned name on a phone.
		<span className="inline-flex min-w-12 items-center justify-end gap-1.5 whitespace-normal sm:min-w-0 sm:whitespace-nowrap">
			<Icon aria-hidden size={16} className="hidden shrink-0 sm:block" />
			{ACTIVITY_CATEGORY_DEFS[category].label}
		</span>
	);
}

/** The code changes column sorts by the number opened. */
const HEADER_ICONS: Record<CountedCategory, LucideIcon> = {
	"pull-requests": ACTIVITY_KIND_DEFS.PULL_REQUEST_OPENED.icon,
	reviews: ACTIVITY_CATEGORY_DEFS.reviews.icon,
	issues: ACTIVITY_KIND_DEFS.ISSUE_OPENED.icon,
};

interface Part {
	key: string;
	count: number;
	icon: LucideIcon;
	tone: ActivityTone;
	phrase: string;
}

function kindPart(kind: ActivityKind, total: number): Part {
	const def = definitionFor(ACTIVITY_KIND_DEFS, kind, UNKNOWN_ACTIVITY_KIND_DEF);
	return {
		key: kind,
		count: total,
		icon: def.icon,
		tone: def.tone,
		phrase: capitalise(countPhrase(kind, total)),
	};
}

const PARTS: Record<CountedCategory, (counts: PersonCounts) => Part[]> = {
	"pull-requests": (counts) => [
		kindPart("PULL_REQUEST_OPENED", counts.pullRequestsOpened),
		kindPart("PULL_REQUEST_MERGED", counts.pullRequestsMerged),
	],
	reviews: (counts) => {
		const def = ACTIVITY_CATEGORY_DEFS.reviews;

		const reviewed = counts.pullRequestsReviewed;
		const helped = counts.peopleHelped;
		return [
			{
				key: "reviewed",
				count: reviewed,
				icon: def.icon,
				tone: def.tone,
				phrase: capitalise(count(reviewed, def.headline.noun)),
			},
			{
				key: "helped",
				count: helped,
				icon: UsersIcon,
				tone: "muted",
				phrase: `Reviewed the work of ${count(helped, { one: "person", many: "people" })}`,
			},
		];
	},
	issues: (counts) => [kindPart("ISSUE_OPENED", counts.issuesOpened)],
};
