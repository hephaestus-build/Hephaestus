import { ChevronsUpDownIcon, UsersIcon } from "lucide-react";
import { Fragment } from "react";
import { ItemReference, ItemScope } from "@/integrations/items/ItemReference";
import { refKey } from "@/integrations/items/ladder";
import { isVisibleReference } from "@/lib/item-reference";

import type { ActivityTeam } from "@/api/types.gen";
import {
	requireSelection,
	Select,
	SelectContent,
	SelectTrigger,
	SelectItem,
} from "@/components/ui/select";
import { SelectEmpty, SelectInput, SelectList } from "@/components/ui/select-search";
import { hasText } from "@/lib/text";

import { type TeamOption, teamPaths } from "./team-paths";

export interface ActivityTeamPickerProps {
	/** The teams workspace activity shows; undefined until the first people arrive. */
	teams: readonly ActivityTeam[] | undefined;
	/** The team's slug; undefined is everyone. */
	value: string | undefined;
	onChange: (team: string | undefined) => void;
}

const EVERYONE: TeamOption = { key: "", label: "Everyone" };

/**
 * Whose activity the page counts: everyone, or one team and its sub-teams, found by typing. A team
 * reads by its path, so two "Backend" teams under different parents stay apart. A workspace with no
 * teams has nothing to pick.
 */
export function ActivityTeamPicker({ teams, value, onChange }: ActivityTeamPickerProps) {
	const options = [EVERYONE, ...teamPaths(teams ?? [])];
	if (teams !== undefined && options.length === 1 && value === undefined) {
		return null;
	}
	const selected: TeamOption = options.find((option) => option.key === (value ?? "")) ?? {
		key: value ?? "",
		label: value ?? "Unavailable team",
	};
	return (
		<ItemScope items={teams?.map(({ reference }) => reference) ?? []}>
			<Select
				items={options.map((option) => ({ value: option.key, label: option.label }))}
				value={selected.key}
				onValueChange={requireSelection((key) => onChange(hasText(key) ? key : undefined))}
			>
				<SelectTrigger
					size="sm"
					aria-label="Team"
					icon={
						<ChevronsUpDownIcon aria-hidden className="size-4 text-muted-foreground opacity-50" />
					}
					className="w-full justify-between font-normal sm:w-56"
				>
					{!selected.path && <UsersIcon aria-hidden className="text-muted-foreground" />}
					<span className="min-w-0 flex-1 truncate text-start">
						<TeamLabel option={selected} />
					</span>
				</SelectTrigger>
				<SelectContent
					align="start"
					alignItemWithTrigger={false}
					className="min-w-64"
					aria-label="Team"
				>
					<SelectInput placeholder="Search teams…" aria-label="Search teams" />
					<SelectEmpty>{teams === undefined ? "No teams loaded" : "No team matches"}</SelectEmpty>
					<SelectList aria-label="Teams">
						{options.map((option) => (
							<SelectItem
								key={option.key}
								value={option.key}
								label={option.label}
								aria-label={option.label}
							>
								<span className="min-w-0 wrap-anywhere whitespace-normal">
									<TeamLabel option={option} />
								</span>
							</SelectItem>
						))}
					</SelectList>
				</SelectContent>
			</Select>
		</ItemScope>
	);
}

function TeamLabel({ option }: { option: TeamOption }) {
	return (
		option.path?.map((reference, index) => (
			<Fragment key={isVisibleReference(reference) ? refKey(reference) : index}>
				{index > 0 && " / "}
				<ItemReference to={reference} level="named" interactive={false} />
			</Fragment>
		)) ?? option.label
	);
}
