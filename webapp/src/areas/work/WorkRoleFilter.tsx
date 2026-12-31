import {
	requireSelection,
	Select,
	SelectContent,
	SelectItem,
	SelectTrigger,
} from "@/components/ui/select";

import type { WorkSearch } from "./activity/activity-search";
import { workFilterChoices, type WorkTypeTool } from "./work-filters";

const ANY_ROLE = { value: "", label: "Any role" } as const;

export interface WorkRoleFilterProps {
	tools: readonly WorkTypeTool[];
	/** The role that the address names stays, also where no type has it, so the reader can remove it. */
	search: Pick<WorkSearch, "tool" | "type" | "role">;
	onChange: (role: WorkSearch["role"]) => void;
}

/** Which role the person has in the work of the table. Nothing appears for work that has no roles. */
export function WorkRoleFilter({ tools, search, onChange }: WorkRoleFilterProps) {
	const { roles } = workFilterChoices(tools, search);
	const { role } = search;
	if (roles.length === 0 && role === undefined) {
		return null;
	}
	const options = [ANY_ROLE, ...roles];
	const selected = role ?? ANY_ROLE.value;
	return (
		<Select
			items={options}
			value={selected}
			onValueChange={requireSelection((value) => onChange(value === "" ? undefined : value))}
		>
			<SelectTrigger aria-label="Role" size="sm" className="font-normal">
				{options.find(({ value }) => value === selected)?.label ?? "Role of another type"}
			</SelectTrigger>
			<SelectContent align="start" aria-label="Role">
				{options.map(({ value, label }) => (
					<SelectItem key={value} value={value}>
						{label}
					</SelectItem>
				))}
			</SelectContent>
		</Select>
	);
}
