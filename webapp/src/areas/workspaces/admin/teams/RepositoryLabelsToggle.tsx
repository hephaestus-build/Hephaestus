import type { LabelInfo, RepositoryInfo, TeamInfo } from "@/api/types.gen";
import { LabelBadge } from "@/areas/workspaces/admin/teams/LabelBadge";
import { Toggle } from "@/components/ui/toggle";
import { useRefScope } from "@/integrations/items/ItemReference";
import { describeText } from "@/integrations/items/ladder";
import { refText } from "@/integrations/items/sentence";
import { isAvailableReference } from "@/lib/item-reference";
import { byLabel, labelForRepository, labelKey, selectedLabels } from "./repository-labels";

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
	const scope = useRefScope();
	if (!isAvailableReference(team.reference) || !isAvailableReference(repository.reference)) {
		return <p className="text-sm text-muted-foreground">Labels unavailable.</p>;
	}
	const selected = selectedLabels(team, repository);
	const choices = new Map(
		catalogLabels
			.filter((label) => labelForRepository(label, repository))
			.map((label) => [labelKey(label), label]),
	);
	// Keep an active filter removable if the catalog no longer lists it.
	for (const [key, label] of selected) {
		if (!choices.has(key)) {
			choices.set(key, label);
		}
	}
	const shown = [...choices.values()].sort(byLabel);
	const place = repository.reference.noun.one;

	return (
		<div className="space-y-1.5">
			<p className="text-sm font-medium">Labels</p>
			<p className="text-xs text-muted-foreground">
				When you select labels for this {place}, only issues and code changes with at least one of
				those labels count toward the team’s activity.
			</p>
			{shown.length > 0 ? (
				// Each toggle saves at once. Its popover is not a page-tools component yet, so the mark covers
				// the chips for the day it is (ADR 0170 decision 3).
				<div
					className="flex flex-wrap gap-1.5"
					data-agent-confirm={`Changes which labels count toward the contribution metrics of ${describeText(team.reference, "placed", undefined, scope)} in ${describeText(repository.reference, "placed", undefined, scope)}.`}
				>
					{shown.map((label) => {
						const active = selected.get(labelKey(label));
						const labelId = active?.id ?? label.id;
						const pending = isLabelPending?.(labelId);
						const onToggle = active ? onRemoveLabel : onAddLabel;
						return (
							<Toggle
								key={label.id}
								pressed={active !== undefined}
								disabled={
									pending === true ||
									onToggle === undefined ||
									(!active && !isAvailableReference(label.reference))
								}
								focusableWhenDisabled
								aria-busy={pending}
								onPressedChange={(_pressed, details) => {
									details.cancel();
									void onToggle?.(team.id, labelId);
								}}
								aria-label={`${active ? "Remove" : "Add"} ${refText(label.reference, "named")} label`}
								variant="chip"
								className="h-auto min-w-0"
							>
								<LabelBadge label={label} size="xs" />
							</Toggle>
						);
					})}
				</div>
			) : (
				<p className="text-xs text-muted-foreground">No labels available for this {place}.</p>
			)}
		</div>
	);
}

export default RepositoryLabelsToggle;
