import { Eye, EyeOff, Settings } from "lucide-react";
import type { ComponentProps } from "react";

import { cn } from "cn";
import type { LabelInfo, RepositoryInfo, TeamInfo } from "@/api/types.gen";
import { LabelBadge } from "@/components/common/LabelBadge";
import { OutboundMark } from "@/components/common/outbound-link";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardHeader } from "@/components/ui/card";
import { Popover, PopoverContent, PopoverTitle, PopoverTrigger } from "@/components/ui/popover";
import { hasText } from "@/lib/text";

import { RepositoryLabelsToggle } from "./RepositoryLabelsToggle";

export interface RepositoryCardProps {
	repository: RepositoryInfo;
	team: TeamInfo;
	catalogLabels: LabelInfo[];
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

	let variant: ComponentProps<typeof Card>["variant"] = team.hidden ? "muted" : "default";
	if (repository.hiddenFromContributions) {
		variant = "dashed";
	}

	return (
		<Card variant={variant} className="flex flex-col">
			<CardHeader>
				<div className="flex items-start justify-between">
					<div className="min-w-0 flex-1">
						<div className="flex min-w-0 items-center gap-2">
							<a
								href={repository.htmlUrl}
								target="_blank"
								rel="noopener noreferrer"
								className={cn(
									"flex min-w-0 items-center text-sm font-medium hover:underline",
									team.hidden || repository.hiddenFromContributions ? "text-muted-foreground" : "",
								)}
								title={repository.nameWithOwner}
							>
								<span className="min-w-0 truncate">{repository.nameWithOwner}</span>
								<OutboundMark />
							</a>
						</div>
						{repository.hiddenFromContributions && (
							<div className="mt-1 flex flex-wrap items-center gap-1">
								<span className="rounded bg-muted px-1.5 py-0.5 text-2xs tracking-wide text-muted-foreground uppercase">
									Hidden in contributions
								</span>
							</div>
						)}
						{hasText(repository.description) && (
							<p className="mt-1 line-clamp-2 text-xs text-muted-foreground">
								{repository.description}
							</p>
						)}
					</div>
					<div className="ml-2 flex shrink-0 items-center gap-1">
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
								<PopoverTitle className="sr-only">
									Labels for {repository.nameWithOwner}
								</PopoverTitle>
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
					</div>
				</div>
			</CardHeader>
			{filteredRepoLabels.length > 0 && (
				<CardContent className="flex flex-wrap gap-1">
					{filteredRepoLabels.map((label) => (
						<LabelBadge
							key={`${label.name}-${label.repository?.id ?? ""}`}
							label={label.name}
							color={label.color}
						/>
					))}
				</CardContent>
			)}
		</Card>
	);
}

export default RepositoryCard;
