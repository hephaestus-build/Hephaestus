import { Eye, EyeOff, Settings } from "lucide-react";

import type { LabelInfo, RepositoryInfo, TeamInfo } from "@/api/types.gen";
import { LabelBadge } from "@/areas/workspaces/admin/teams/LabelBadge";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import { Item, ItemContent, ItemDescription, ItemActions } from "@/components/ui/item";
import { Popover, PopoverContent, PopoverTitle, PopoverTrigger } from "@/components/ui/popover";
import { hasText } from "@/lib/text";

import { RepositoryLabelsToggle } from "./RepositoryLabelsToggle";

export interface RepositoryCardProps {
	repository: RepositoryInfo;
	team: TeamInfo;
	catalogLabels: LabelInfo[];
	outsideActivity?: boolean;
	visibilityPending?: boolean;
	isLabelPending?: (labelId: number) => boolean;
	onAddLabel?: (teamId: number, labelId: number) => Promise<void>;
	onRemoveLabel?: (teamId: number, labelId: number) => Promise<void>;
	onToggleVisibility?: (hidden: boolean) => void | Promise<void>;
}

export function RepositoryCard({
	repository,
	team,
	catalogLabels,
	outsideActivity,
	visibilityPending,
	isLabelPending,
	onAddLabel,
	onRemoveLabel,
	onToggleVisibility,
}: RepositoryCardProps) {
	// Keyed by lower-cased name so two labels differing only in case read as the one label they are.
	const repoLabelsByName = new Map<string, LabelInfo>();
	for (const label of team.labels) {
		if (label.repository?.id !== repository.id) {
			continue;
		}
		const key = label.name.toLowerCase();
		if (key && !repoLabelsByName.has(key)) {
			repoLabelsByName.set(key, label);
		}
	}

	const filteredRepoLabels = [...repoLabelsByName.values()].sort((a, b) =>
		a.name.localeCompare(b.name),
	);

	return (
		<Item render={<li />} variant="row" className="flex-wrap">
			<ItemContent>
				<div className="flex min-w-0 items-center gap-2">
					<InlineLink
						external
						href={repository.htmlUrl}
						size="sm"
						tone={team.hidden || repository.hiddenFromContributions ? "muted" : "default"}
						className="flex min-w-0 items-center"
						title={repository.nameWithOwner}
					>
						<span className="min-w-0 truncate">{repository.nameWithOwner}</span>
					</InlineLink>
				</div>
				{repository.hiddenFromContributions && (
					<div className="mt-1 flex flex-wrap items-center gap-1">
						<Badge variant="secondary">Hidden from team work</Badge>
					</div>
				)}
				{outsideActivity === true && <Badge variant="secondary">Outside workspace activity</Badge>}
				{hasText(repository.description) && (
					<ItemDescription>{repository.description}</ItemDescription>
				)}
				{filteredRepoLabels.length > 0 && (
					<div className="flex flex-wrap gap-1">
						{filteredRepoLabels.map((label) => (
							<LabelBadge key={label.id} label={label.name} color={label.color} />
						))}
					</div>
				)}
			</ItemContent>
			<ItemActions>
				{onToggleVisibility && (
					<Button
						variant="ghost"
						size="icon-sm"
						pending={visibilityPending}
						aria-busy={visibilityPending}
						data-agent-confirm={`Hides or shows ${repository.nameWithOwner} in the activity of its team.`}
						onClick={() => {
							void onToggleVisibility(!repository.hiddenFromContributions);
						}}
						title={
							repository.hiddenFromContributions
								? `Show ${repository.nameWithOwner} in contributions`
								: `Hide ${repository.nameWithOwner} from contributions`
						}
					>
						{repository.hiddenFromContributions ? (
							<EyeOff className="size-3.5" />
						) : (
							<Eye className="size-3.5" />
						)}
					</Button>
				)}
				{onAddLabel && onRemoveLabel && (
					<Popover>
						<PopoverTrigger
							render={
								<Button
									variant="ghost"
									size="icon-sm"
									aria-label={`Configure labels for ${repository.nameWithOwner}`}
								>
									<Settings className="size-3.5" />
								</Button>
							}
						/>
						<PopoverContent className="w-[32rem] max-w-[calc(100vw-2rem)] p-3 sm:p-4" align="end">
							<PopoverTitle className="sr-only">Labels for {repository.nameWithOwner}</PopoverTitle>
							<RepositoryLabelsToggle
								team={team}
								repository={repository}
								catalogLabels={catalogLabels}
								isLabelPending={isLabelPending}
								onAddLabel={onAddLabel}
								onRemoveLabel={onRemoveLabel}
							/>
						</PopoverContent>
					</Popover>
				)}
			</ItemActions>
		</Item>
	);
}

export default RepositoryCard;
