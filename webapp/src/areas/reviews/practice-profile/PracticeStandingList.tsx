import type { ReactNode } from "react";

import type { GroupRef, PracticeGroupStanding, PracticeStanding } from "@/api/types.gen";
import { isSettledStanding } from "@/areas/reviews/vocabulary/practice-group-standing-defs";
import { PracticeGroupStandingRing } from "@/areas/reviews/vocabulary/PracticeGroupStandingRing";
import { countPracticeStandings } from "@/areas/reviews/vocabulary/standing-counts";
import { StandingCountsList } from "@/areas/reviews/vocabulary/StandingCountsList";
import { Section } from "@/components/patterns/page/Section";
import { count, type FeedbackTextSegment } from "@/components/practice-vocabulary/feedback-text";
import { FeedbackText } from "@/components/practice-vocabulary/FeedbackText";
import { getGroupVisual } from "@/components/practice-vocabulary/group-visuals";
import { GroupName } from "@/components/practice-vocabulary/GroupName";
import { InlineLink } from "@/components/ui/inline-link";
import { hasText } from "@/lib/text";

import { GroupStandingChips } from "./PracticeGroupDetailLevel";
import { PracticeStandingChips } from "./PracticeStandingChips";

interface PracticeStandingListProps {
	groups: readonly GroupRef[];
	practices: readonly PracticeStanding[];
	practicesByGroup: Record<string, PracticeStanding[] | undefined>;
	standings: Record<string, PracticeGroupStanding | undefined>;
	sentences?: Record<string, FeedbackTextSegment[][] | undefined>;
	filter?: PracticeStanding["standing"];
	onOpenGroup: (group: GroupRef) => void;
	onOpenPractice: (slug: string) => void;
	feedbackLink: (slug: string) => ReactNode;
}

export function PracticeStandingList({
	groups,
	practices,
	practicesByGroup,
	standings,
	sentences,
	filter,
	onOpenGroup,
	onOpenPractice,
	feedbackLink,
}: PracticeStandingListProps) {
	const groupIds = new Set(groups.map(({ slug }) => slug));
	const matches = ({ standing }: PracticeStanding) =>
		filter === undefined ||
		(filter === "NOT_OBSERVED" ? !isSettledStanding(standing) : standing === filter);
	const visible = practices.filter(matches);
	const unassigned = visible.filter(
		({ groupSlug }) => groupSlug === null || !groupIds.has(groupSlug),
	);
	const rows = (items: readonly PracticeStanding[]) => (
		<ul className="divide-y rounded-lg border">
			{items.map((practice) => (
				<li
					key={practice.slug}
					className="flex flex-wrap items-baseline justify-between gap-x-6 gap-y-2 px-3 py-2.5 text-sm"
				>
					<div className="min-w-0 space-y-0.5">
						<InlineLink onClick={() => onOpenPractice(practice.slug)}>{practice.name}</InlineLink>
						{feedbackLink(practice.slug)}
					</div>
					<div className="ms-auto">
						<PracticeStandingChips compact practice={practice} />
					</div>
				</li>
			))}
		</ul>
	);
	return (
		<div className="space-y-4">
			{filter !== undefined && (
				<p role="status" className="text-sm text-muted-foreground">
					{count(visible.length, "matching practice", "matching practices", true)}
				</p>
			)}
			{groups.map((group) => {
				const members = practicesByGroup[group.slug];
				const shown = members?.filter(matches) ?? [];
				if (members === undefined || shown.length === 0) {
					return null;
				}
				const visual = getGroupVisual(group.icon, group.color);
				const counts = countPracticeStandings(members);
				const standing = standings[group.slug];
				const changes = sentences?.[group.slug] ?? [];
				return (
					<section key={group.slug} className="space-y-3 rounded-xl border p-3 sm:p-4">
						<div className="flex flex-wrap items-start justify-between gap-3">
							<div className="space-y-1">
								<h3 className="text-sm">
									<GroupName
										name={group.name}
										icon={visual.Icon}
										pill={visual.pill}
										onOpen={() => onOpenGroup(group)}
									/>
								</h3>
								{hasText(standing?.groupDescription) && (
									<p className="text-sm text-muted-foreground">{standing.groupDescription}</p>
								)}
								<GroupStandingChips standing={standing} practices={members} compact />
							</div>
							<div className="flex items-center gap-3">
								<PracticeGroupStandingRing counts={counts} size="sm" />
								<StandingCountsList
									counts={counts}
									size="sm"
									aria-label={`${group.name} practices by standing`}
								/>
							</div>
						</div>
						{changes.length > 0 && (
							<ul className="list-disc space-y-0.5 ps-4 text-sm text-muted-foreground">
								{changes.map((segments) => (
									<li key={JSON.stringify(segments)}>
										<FeedbackText segments={segments} onOpenPractice={onOpenPractice} />
									</li>
								))}
							</ul>
						)}
						{rows(shown)}
					</section>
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

export function PracticeReviewExamples({
	practices,
	onOpen,
}: {
	practices: readonly PracticeStanding[];
	onOpen: (practiceSlug: string, resultId: string) => void;
}) {
	const examples = [
		{ label: "What went well", field: "strengths" },
		{ label: "What to work on", field: "toWorkOn" },
	] as const;
	const shown = examples.flatMap(({ label, field }) => {
		const practice = practices.find((entry) => entry[field].length > 0);
		const result = practice?.[field][0];
		return practice && result ? [{ label, practice, result }] : [];
	});
	if (shown.length === 0) {
		return null;
	}
	return (
		<Section title="Examples from reviews">
			<div className="grid gap-3 sm:grid-cols-2">
				{shown.map(({ label, practice, result }) => (
					<section key={label} className="space-y-1 rounded-xl border p-3 text-sm">
						<h3 className="font-semibold">{label}</h3>
						<p className="text-muted-foreground">
							{practice.name} · {result.item.label}
						</p>
						<InlineLink onClick={() => onOpen(practice.slug, result.resultId)}>
							{result.title}
						</InlineLink>
					</section>
				))}
			</div>
		</Section>
	);
}
