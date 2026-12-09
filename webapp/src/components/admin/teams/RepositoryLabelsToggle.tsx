import type {
	LabelInfo,
	RepositoryInfo,
	TeamInfo,
} from "@tumaet/hephaestus-sdk/generated/types.gen";
import { LabelBadge } from "@/components/common/LabelBadge";
import { Toggle } from "@/components/ui/toggle";

export interface RepositoryLabelsToggleProps {
	team: TeamInfo;
	repository: RepositoryInfo;
	catalogLabels: LabelInfo[];
	isLabelPending?: (labelId: number) => boolean;
	onAddLabel?: (teamId: number, labelId: number) => Promise<void>;
	onRemoveLabel?: (teamId: number, labelId: number) => Promise<void>;
}

export function RepositoryLabelsToggle({
	team,
	repository,
	catalogLabels,
	isLabelPending,
	onAddLabel,
	onRemoveLabel,
}: RepositoryLabelsToggleProps) {
	const activeByName = new Map<string, LabelInfo>();
	for (const l of team.labels) {
		if (l.repository?.id !== repository.id) {
			continue;
		}
		const key = l.name.toLowerCase();
		if (key && !activeByName.has(key)) {
			activeByName.set(key, l);
		}
	}

	const shown = [...catalogLabels].sort((a, b) => a.name.localeCompare(b.name));

	return (
		<div className="space-y-1.5">
			<p className="text-sm font-medium">Labels</p>
			<p className="text-xs text-muted-foreground">
				Selected labels limit this team’s contribution metrics for this repository. Only issues,
				pull requests and merge requests with at least one of them count.
			</p>
			{shown.length > 0 ? (
				// Each toggle saves at once. Its popover is not a page-tools component yet, so the mark covers
				// the chips for the day it is (ADR 0170 decision 3).
				<div
					className="flex flex-wrap gap-1.5"
					data-agent-confirm={`Changes which labels count toward the contribution metrics of ${team.name} in ${repository.nameWithOwner}.`}
				>
					{shown.map((label) => {
						const active = activeByName.get(label.name.toLowerCase());
						const labelId = active?.id ?? label.id;
						const pending = isLabelPending?.(labelId);
						const onToggle = active ? onRemoveLabel : onAddLabel;
						return (
							<Toggle
								key={`${label.id}-${label.name}`}
								pressed={active !== undefined}
								disabled={pending}
								focusableWhenDisabled
								aria-busy={pending}
								onPressedChange={(_pressed, details) => {
									details.cancel();
									void onToggle?.(team.id, labelId);
								}}
								aria-label={`${active ? "Remove" : "Add"} ${label.name} label`}
								variant="chip"
								className="h-auto min-w-0"
							>
								<LabelBadge label={label.name} color={label.color} size="xs" />
							</Toggle>
						);
					})}
				</div>
			) : (
				<p className="text-xs text-muted-foreground">No labels available for this repository.</p>
			)}
		</div>
	);
}

export default RepositoryLabelsToggle;
