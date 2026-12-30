import type { TeamInfo } from "@/api/types.gen";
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
}

export interface TeamTreeProps {
	team: TeamInfo;
	childrenMap: Map<number, TeamInfo[]>;
	displaySet: Set<number>;
	headingLevel?: HeadingLevel;
	pending?: TeamChangesPending;
	onToggleVisibility: (teamId: number, hidden: boolean) => void | Promise<void>;
}

export function TeamTree({
	team,
	childrenMap,
	displaySet,
	headingLevel = 2,
	pending,
	onToggleVisibility,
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
								<RepositoryCard key={repo.id} repository={repo} muted={team.hidden} />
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
						/>
					))}
				</div>
			)}
		</TeamCard>
	);
}

export default TeamTree;
