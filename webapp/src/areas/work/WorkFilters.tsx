import type { ReactNode } from "react";

import { FacetMultiSelect } from "@/components/patterns/results/FacetMultiSelect";
import {
	requireSelection,
	Select,
	SelectContent,
	SelectItem,
	SelectTrigger,
} from "@/components/ui/select";
import { useWorkGlyph } from "@/integrations/artwork";
import { nonEmpty } from "@/lib/search-params";

import type { WorkSearch } from "./activity/activity-search";
import { type WorkFilterChoices, workFilterChoices, type WorkTypeTool } from "./work-filters";
import { typeSearch } from "./work-pages";

export interface WorkFiltersProps {
	tools: readonly WorkTypeTool[];
	/** The filters that the address names. A choice that no tool offers stays, so the reader can remove it. */
	search: Pick<WorkSearch, "tool" | "type" | "status" | "role">;
	/** Whose role the page can ask for: the reader's own, or that of the chosen person. */
	hasPerson: boolean;
	onChange: (patch: Partial<WorkSearch>) => void;
	/** The filters of the one chosen tool. */
	children?: ReactNode;
	person?: ReactNode;
}

/** What narrows the work of the chosen tools: its type, its status, the filters of the tool, and a person with a role. */
export function WorkFilters({
	tools,
	search,
	hasPerson,
	onChange,
	children,
	person,
}: WorkFiltersProps) {
	const { type, status, role } = search;
	const { types, statuses, roles } = workFilterChoices(tools, search);
	return (
		<>
			{(types.length > 1 || type !== undefined) && (
				<TypeFilter types={types} selected={type} onChange={(next) => onChange(typeSearch(next))} />
			)}
			{(statuses.length > 0 || status !== undefined) && (
				<FacetMultiSelect
					title="Status"
					size="sm"
					options={statuses}
					selected={status ?? []}
					onChange={(next) => onChange({ status: nonEmpty(next) })}
					unknownLabel="Unknown status"
				/>
			)}
			{children}
			{person}
			{hasPerson && (roles.length > 0 || role !== undefined) && (
				<RoleFilter roles={roles} selected={role} onChange={(next) => onChange({ role: next })} />
			)}
		</>
	);
}

const ALL_TYPES = { value: "", label: "All types" };

function TypeFilter({
	types,
	selected,
	onChange,
}: {
	types: WorkFilterChoices["types"];
	selected: WorkSearch["type"];
	onChange: (type?: string) => void;
}) {
	const count = selected?.length ?? 0;
	const current = count === 1 ? types.find(({ value }) => value === selected?.[0]) : undefined;
	return (
		<Select
			items={[ALL_TYPES, ...types]}
			// An address can name several types, or one that no tool has. Neither is a choice.
			value={current?.value ?? (count === 0 ? ALL_TYPES.value : null)}
			onValueChange={requireSelection((value) =>
				onChange(value === ALL_TYPES.value ? undefined : value),
			)}
		>
			<SelectTrigger aria-label="Type" size="sm" className="max-w-60 font-normal">
				{current ? <TypeName type={current} /> : typeText(count)}
			</SelectTrigger>
			<SelectContent align="start" aria-label="Type">
				<SelectItem value={ALL_TYPES.value}>{ALL_TYPES.label}</SelectItem>
				{types.map((type) => (
					<SelectItem key={type.value} value={type.value}>
						<TypeName type={type} />
					</SelectItem>
				))}
			</SelectContent>
		</Select>
	);
}

function typeText(count: number) {
	if (count === 0) {
		return ALL_TYPES.label;
	}
	return count === 1 ? "Unknown type" : `${count} types`;
}

function TypeName({
	type: { kind, provider, label },
}: {
	type: WorkFilterChoices["types"][number];
}) {
	const Icon = useWorkGlyph(kind, provider);
	return (
		<span className="inline-flex min-w-0 items-center gap-1.5">
			<Icon aria-hidden className="size-3.5 shrink-0 text-muted-foreground" />
			<span className="min-w-0 truncate">{label}</span>
		</span>
	);
}

const ANY_ROLE = { value: "", label: "Any role" } as const;

function RoleFilter({
	roles,
	selected,
	onChange,
}: {
	roles: WorkFilterChoices["roles"];
	selected: WorkSearch["role"];
	onChange: (role: WorkSearch["role"]) => void;
}) {
	const options = [ANY_ROLE, ...roles];
	return (
		<Select
			items={options}
			value={selected ?? ANY_ROLE.value}
			onValueChange={requireSelection((value) => onChange(value === "" ? undefined : value))}
		>
			<SelectTrigger aria-label="Role" size="sm" className="font-normal">
				{options.find(({ value }) => value === (selected ?? ANY_ROLE.value))?.label ??
					"Role of another type"}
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
