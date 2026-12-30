import { ChevronsUpDownIcon, UsersIcon } from "lucide-react";
import { Fragment, useContext } from "react";
import { providerGrammar } from "@/integrations/items/grammar";
import { ItemReference, ItemScope } from "@/integrations/items/ItemReference";
import { refKey } from "@/integrations/items/ladder";
import { SourceLabel } from "@/integrations/items/SourceLabel";
import { byProvider } from "@/integrations/registry";
import { isVisibleReference } from "@/lib/item-reference";
import { ActivityProvider } from "./activity-grammar";

import type { ActivityTeam } from "@/api/types.gen";
import {
	requireSelection,
	Select,
	SelectContent,
	SelectGroup,
	SelectLabel,
	SelectTrigger,
	SelectItem,
} from "@/components/ui/select";
import { SelectEmpty, SelectInput, SelectList } from "@/components/ui/select-search";
import { capitalise, hasText } from "@/lib/text";

import { type TeamOption, teamPaths } from "./team-paths";

export interface ActivityTeamPickerProps {
	/** The teams workspace activity shows; undefined until the first people arrive. */
	teams: readonly ActivityTeam[] | undefined;
	/** The key supplied by the activity response; undefined is everyone. */
	value: string | undefined;
	onChange: (team: string | undefined) => void;
}

const grammar = providerGrammar({ kinds: [] });
const EVERYONE: TeamOption = { key: "", label: "Everyone" };

/**
 * Whose activity the page counts: everyone, or one team and its sub-teams, found by typing. A team
 * reads by its path, so two "Backend" teams under different parents stay apart. A workspace with no
 * teams has nothing to pick.
 */
export function ActivityTeamPicker({ teams, value, onChange }: ActivityTeamPickerProps) {
	const scope = useContext(ActivityProvider);
	const byTool = new Map<string, TeamOption[]>();
	for (const option of teamPaths(teams ?? [])) {
		const reference = option.path?.[0];
		if (!isVisibleReference(reference)) {
			continue;
		}
		const { provider } = reference.origin;
		const rows = byTool.get(provider) ?? [];
		rows.push(option);
		byTool.set(provider, rows);
	}
	const groups = Array.from(byTool, ([provider, rows]) => ({
		provider,
		rows,
		tool: byProvider.get(provider),
	})).sort((a, b) => (a.tool?.order ?? Infinity) - (b.tool?.order ?? Infinity));
	const options = [EVERYONE, ...groups.flatMap((group) => group.rows)];
	const single = groups[0]?.tool ?? (scope === undefined ? undefined : byProvider.get(scope));
	const noun = single?.nouns?.get("scm.team") ?? { one: "team", many: "teams" };
	const mixed = groups.length > 1;
	const label = mixed ? "People" : capitalise(noun.one);
	const plural = mixed
		? groups.map(({ tool }) => tool?.nouns?.get("scm.team")?.many ?? "teams").join(" and ")
		: noun.many;
	const empty = mixed ? "No matches" : `No ${noun.one} matches`;
	const search = `Search ${plural}`;
	if (teams !== undefined && options.length === 1 && value === undefined) {
		return null;
	}
	const selected: TeamOption = options.find((option) => option.key === (value ?? "")) ?? {
		key: value ?? "",
		label: value ?? `Unavailable ${noun.one}`,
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
					aria-label={label}
					icon={
						<ChevronsUpDownIcon aria-hidden className="size-4 text-muted-foreground opacity-50" />
					}
					className="max-w-56 font-normal"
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
					aria-label={label}
				>
					<SelectInput placeholder={`${search}…`} aria-label={search} />
					<SelectEmpty>{teams === undefined ? `No ${plural} loaded` : empty}</SelectEmpty>
					<SelectList aria-label={capitalise(plural)}>
						{teamItem(EVERYONE)}
						{groups.map(({ provider, tool, rows }) =>
							mixed ? (
								<SelectGroup key={provider}>
									<SelectLabel>
										<SourceLabel source={grammar.source({ provider })} />{" "}
										{tool?.nouns?.get("scm.team")?.many}
									</SelectLabel>
									{rows.map(teamItem)}
								</SelectGroup>
							) : (
								rows.map(teamItem)
							),
						)}
					</SelectList>
				</SelectContent>
			</Select>
		</ItemScope>
	);
}

function teamItem(option: TeamOption) {
	return (
		<SelectItem key={option.key} value={option.key} label={option.label} aria-label={option.label}>
			<span className="min-w-0 wrap-anywhere whitespace-normal">
				<TeamLabel option={option} />
			</span>
		</SelectItem>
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
