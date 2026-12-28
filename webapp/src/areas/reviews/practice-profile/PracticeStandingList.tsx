import type { ReactNode } from "react";

import type { GroupRef, PracticeStanding } from "@/api/types.gen";
import { getGroupVisual } from "@/components/practice-vocabulary/group-visuals";
import { GroupName } from "@/components/practice-vocabulary/GroupName";
import { InlineLink } from "@/components/ui/inline-link";

import { PracticeStandingChips } from "./PracticeStandingChips";

interface PracticeStandingListProps {
	groups: readonly GroupRef[];
	practices: readonly PracticeStanding[];
	practicesByGroup: Record<string, PracticeStanding[] | undefined>;
	onOpenGroup: (group: GroupRef) => void;
	onOpenPractice: (slug: string) => void;
	feedbackLink: (slug: string) => ReactNode;
}

export function PracticeStandingList({
	groups,
	practices,
	practicesByGroup,
	onOpenGroup,
	onOpenPractice,
	feedbackLink,
}: PracticeStandingListProps) {
	const groupIds = new Set(groups.map(({ slug }) => slug));
	const unassigned = practices.filter(
		({ groupSlug }) => groupSlug === null || !groupIds.has(groupSlug),
	);
	const rows = (items: readonly PracticeStanding[]) => (
		<ul className="divide-y rounded-lg border">
			{items.map(({ slug, name, ...standing }) => (
				<li
					key={slug}
					className="flex flex-wrap items-baseline justify-between gap-x-6 gap-y-2 px-3 py-2.5 text-sm"
				>
					<div className="min-w-0 space-y-0.5">
						<InlineLink onClick={() => onOpenPractice(slug)}>{name}</InlineLink>
						{feedbackLink(slug)}
					</div>
					<div className="ms-auto">
						<PracticeStandingChips compact practice={{ slug, name, ...standing }} />
					</div>
				</li>
			))}
		</ul>
	);
	return (
		<div className="space-y-4">
			{groups.map((group) => {
				const members = practicesByGroup[group.slug];
				if (members === undefined || members.length === 0) {
					return null;
				}
				const visual = getGroupVisual(group.icon, group.color);
				return (
					<div key={group.slug} className="space-y-2">
						<h3 className="text-sm">
							<GroupName
								name={group.name}
								icon={visual.Icon}
								pill={visual.pill}
								onOpen={() => onOpenGroup(group)}
							/>
						</h3>
						{rows(members)}
					</div>
				);
			})}
			{unassigned.length > 0 && (
				<div className="space-y-2">
					{groups.length > 0 && (
						<h3 className="text-sm font-medium text-muted-foreground">Unassigned</h3>
					)}
					{rows(unassigned)}
				</div>
			)}
		</div>
	);
}
