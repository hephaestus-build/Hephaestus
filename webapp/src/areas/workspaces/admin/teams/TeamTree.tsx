import type { LabelInfo, TeamInfo, RepositoryInfo } from "@/api/types.gen";
import { refText } from "@/integrations/items/sentence";
import { workSourceSettings } from "@/integrations/setup";
import { isAvailableReference } from "@/lib/item-reference";

import { RepositoryCard } from "./RepositoryCard";
import { TeamCard } from "./TeamCard";

const HEADING_LEVELS = [2, 3, 4, 5, 6] as const;

type HeadingLevel = (typeof HEADING_LEVELS)[number];

/** One rank below the parent's heading, clamped at the last rank HTML has. */
const nestedHeadingLevel = (level: HeadingLevel): HeadingLevel =>
	HEADING_LEVELS[HEADING_LEVELS.indexOf(level) + 1] ?? level;

export interface TeamChangesPending {
	teamVisibility: (teamId: number) => boolean;
	repositoryVisibility: (teamId: number, repositoryId: number) => boolean;
	label: (teamId: number, labelId: number) => boolean;
}

export interface TeamTreeProps {
	team: TeamInfo;
	childrenMap: Map<number, TeamInfo[]>;
	displaySet: Set<number>;
	headingLevel?: HeadingLevel;
	pending?: TeamChangesPending;
	onToggleVisibility: (teamId: number, hidden: boolean) => void | Promise<void>;
	onToggleRepositoryVisibility: (
		teamId: number,
		repositoryId: number,
		hidden: boolean,
	) => void | Promise<void>;
	onAddLabel?: (teamId: number, labelId: number) => Promise<void>;
	onRemoveLabel?: (teamId: number, labelId: number) => Promise<void>;
	getCatalogLabels: (repo: RepositoryInfo) => LabelInfo[];
}

export function TeamTree({
	team,
	childrenMap,
	displaySet,
	headingLevel = 2,
	pending,
	onToggleVisibility,
	onToggleRepositoryVisibility,
	onAddLabel,
	onRemoveLabel,
	getCatalogLabels,
}: TeamTreeProps) {
	const children = (childrenMap.get(team.id) ?? []).filter((c) => displaySet.has(c.id));
	return (
		<TeamCard
			team={team}

			headingLevel={headingLevel}
			visibilityPending={pending?.teamVisibility(team.id)}
			onToggleVisibility={(hidden) => {
				void onToggleVisibility(team.id, hidden);
			}}
		>
			{isAvailableReference(team.reference) &&
				(team.repositories.length > 0 ? (
					<div className="space-y-3">
						{[...team.repositories]
							.sort((a, b) =>
								refText(a.reference, "placed").localeCompare(refText(b.reference, "placed")),
							)
							.map((repo) => (
								<RepositoryCard
									key={repo.id}
									repository={repo}
									team={team}
									catalogLabels={getCatalogLabels(repo)}
									visibilityPending={pending?.repositoryVisibility(team.id, repo.id)}
									isLabelPending={pending && ((labelId) => pending.label(team.id, labelId))}
									onAddLabel={onAddLabel}
									onRemoveLabel={onRemoveLabel}
									onToggleVisibility={async (hidden: boolean) =>
										onToggleRepositoryVisibility(team.id, repo.id, hidden)
									}
								/>
							))}
					</div>
				) : (
					<div className="py-6 text-center text-sm text-muted-foreground">
						No{" "}
						{workSourceSettings(team.reference.origin.provider).scope?.many ??
							"repositories or projects"}{" "}
						assigned
					</div>
				))}

			{children.length > 0 && (
				<div className="mt-4 space-y-4">
					{children.map((child) => (
						<TeamTree
							key={child.id}
							team={child}
							childrenMap={childrenMap}
							displaySet={displaySet}
							pending={pending}
							headingLevel={nestedHeadingLevel(headingLevel)}
							onToggleVisibility={onToggleVisibility}
							onToggleRepositoryVisibility={onToggleRepositoryVisibility}
							onAddLabel={onAddLabel}
							onRemoveLabel={onRemoveLabel}
							getCatalogLabels={getCatalogLabels}
						/>
					))}
				</div>
			)}
		</TeamCard>
	);
}

export default TeamTree;
