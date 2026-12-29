import { PeopleIcon } from "@primer/octicons-react";
import { cn } from "cn";
import { GitLabUsersIcon } from "@/components/icons/gitlab-icons";
import type { IconComponent } from "@/components/icons/provider-icons";
import { definitionFor } from "@/components/patterns/status/status-def";
import { getProviderTerms, type ProviderType } from "@/lib/provider/provider-terms";
import { capitalise } from "@/lib/text";

import { formatNumber } from "@/lib/numbers";
import { CountChip, NoneMark } from "./ActionChip";
import {
	UNKNOWN_ACTIVITY_KIND_DEF,
	ACTIVITY_CATEGORY_DEFS,
	ACTIVITY_KIND_DEFS,
	type ActivityKind,
	countPhrase,
	activityCountLabel,
} from "./activity-kind-defs";
import type { PersonCounts } from "./activity-people-rows";
import { type ActivityTone, providerIcon } from "./activity-tones";

/** The table columns that count one category, each with the parts its cell shows. */
export type CountedCategory = "pull-requests" | "reviews" | "issues";

export interface ActivityCountCellProps {
	category: CountedCategory;
	counts: PersonCounts;
	providerType: ProviderType;
}

const PEOPLE_ICON = providerIcon(PeopleIcon, GitLabUsersIcon);

/**
 * One category's figures in a table row, in the provider's icons and colours: what the column sorts
 * by first, then what it holds — pull requests opened and merged, pull requests reviewed and whose
 * work, issues opened. Each part has a slot of its own width, right-aligned, so a column of rows
 * lines up part by part. A part with nothing in it leaves its slot empty, and a cell with nothing
 * at all is one dash. Below `sm` the parts stack, so a column is as wide as one part, and an empty
 * part leaves no slot.
 */
export function ActivityCountCell({ category, counts, providerType }: ActivityCountCellProps) {
	const parts = PARTS[category](counts, providerType);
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

/** A column's icon and name: the provider's icon for its category, in the header's own colour. */
export function ActivityCountHeader({
	category,
	providerType,
}: {
	category: CountedCategory;
	providerType: ProviderType;
}) {
	const Icon = HEADER_ICONS[category](providerType);
	const label = activityCountLabel(category, providerType);
	return (
		<span className="inline-flex items-center gap-1.5">
			<Icon size={16} className="shrink-0" />
			{category === "pull-requests" ? (
				// The visible short form starts the accessible name.
				<>
					<span className="sm:hidden">
						{getProviderTerms(providerType).pullRequestsShort}
						<span className="sr-only"> ({label})</span>
					</span>
					<span className="hidden sm:inline">{label}</span>
				</>
			) : (
				label
			)}
		</span>
	);
}

/** Each column’s icon names its first figure, a pull request opened, not a merge. */
const HEADER_ICONS: Record<CountedCategory, (provider: ProviderType) => IconComponent> = {
	"pull-requests": ACTIVITY_KIND_DEFS.PULL_REQUEST_OPENED.icon,
	reviews: ACTIVITY_CATEGORY_DEFS.reviews.icon,
	issues: ACTIVITY_KIND_DEFS.ISSUE_OPENED.icon,
};

interface Part {
	key: string;
	count: number;
	icon: IconComponent;
	tone: ActivityTone;
	phrase: string;
}

function kindPart(kind: ActivityKind, count: number, provider: ProviderType): Part {
	const def = definitionFor(ACTIVITY_KIND_DEFS, kind, UNKNOWN_ACTIVITY_KIND_DEF);
	return {
		key: kind,
		count,
		icon: def.icon(provider),
		tone: def.tone,
		phrase: capitalise(countPhrase(kind, count, provider)),
	};
}

const PARTS: Record<CountedCategory, (counts: PersonCounts, provider: ProviderType) => Part[]> = {
	"pull-requests": (counts, provider) => [
		kindPart("PULL_REQUEST_OPENED", counts.pullRequestsOpened, provider),
		kindPart("PULL_REQUEST_MERGED", counts.pullRequestsMerged, provider),
	],
	reviews: (counts, provider) => {
		const def = ACTIVITY_CATEGORY_DEFS.reviews;
		const { one, many } = def.headline.noun(provider);
		const reviewed = counts.pullRequestsReviewed;
		const helped = counts.peopleHelped;
		return [
			{
				key: "reviewed",
				count: reviewed,
				icon: def.icon(provider),
				tone: def.tone,
				phrase: capitalise(`${reviewed} ${reviewed === 1 ? one : many}`),
			},
			{
				key: "helped",
				count: helped,
				icon: PEOPLE_ICON(provider),
				tone: "muted",
				phrase: `Reviewed the work of ${helped} ${helped === 1 ? "person" : "people"}`,
			},
		];
	},
	issues: (counts, provider) => [kindPart("ISSUE_OPENED", counts.issuesOpened, provider)],
};
