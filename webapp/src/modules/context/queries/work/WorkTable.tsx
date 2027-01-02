import { ChevronRightIcon } from "lucide-react";
import { type ReactElement, type ReactNode, useId } from "react";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { Spark } from "@/components/patterns/metrics/Spark";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { Collapsible, CollapsibleTrigger, CollapsibleContent } from "@/components/ui/collapsible";
import { InlineLink } from "@/components/ui/inline-link";
import { SegmentedLink, SegmentedLinks } from "@/components/ui/segmented-links";
import {
	Table,
	TableHeader,
	TableHead,
	TableBody,
	TableRow,
	TableCell,
} from "@/components/ui/table";
import { useWorkGlyph } from "@/domain/integrations/artwork";
import { formatNumber } from "@/lib/numbers";
import type { WorkGroup } from "@/modules/context/queries/activity/activity-search";
import { NoWork, StillImporting } from "./NoWork";
import {
	type GroupCount,
	incompleteText,
	type WorkTableGroup,
	type WorkTableState,
} from "./work-table";
import { WorkList, type WorkListProps } from "./WorkList";

type Links = Pick<WorkListProps, "itemLink">;
export interface WorkTableProps extends Links {
	groupBy: WorkGroup;
	options: readonly { key: WorkGroup; label: string; link: ReactElement }[];
	state: WorkTableState;
	/** The names of the tools of the list whose first import still runs. The table says so, also when it is empty. */
	importing?: readonly string[];
	/** They narrow this table and nothing else of the page, and stay while it reads the next work. */
	filters?: ReactNode;
	/** An action on the work of all groups, such as its copy as text. It leaves with the last group. */
	action?: ReactNode;
}

function Count({ count }: { count: GroupCount }) {
	const Icon = useWorkGlyph(count.kind, count.tool);
	return (
		<InlineLink render={count.link} tone="count" title={count.label}>
			<span className="inline-flex items-center gap-1">
				<Icon size={14} aria-hidden />
				<span className="sr-only">{count.label} </span>
				{formatNumber(count.count)}
			</span>
		</InlineLink>
	);
}

function GroupBy({ groupBy, options }: Pick<WorkTableProps, "groupBy" | "options">) {
	const labelId = useId();
	if (options.length < 2) {
		return null;
	}
	return (
		<div className="flex flex-wrap items-center gap-2">
			<span id={labelId} className="text-sm text-muted-foreground">
				Group by
			</span>
			<SegmentedLinks aria-labelledby={labelId} currentId={groupBy}>
				{options.map(({ key, label, link }) => (
					<SegmentedLink key={key} itemId={key} render={link}>
						{label}
					</SegmentedLink>
				))}
			</SegmentedLinks>
		</div>
	);
}

interface Columns {
	counts: boolean;
	weeks: boolean;
	latest: boolean;
}

function GroupRow({
	group,
	columns,
	countLabel,
	namesTool,
	itemLink,
}: {
	group: WorkTableGroup;
	columns: Columns;
	countLabel: string;
	namesTool: boolean;
} & Links) {
	const { name, nameLink, items, latest, weeks, count } = group;
	const tool = namesTool ? group.tool : undefined;
	const fullName = tool === undefined ? name : `${name}, ${tool}`;
	return (
		<Collapsible render={<TableBody />}>
			<TableRow variant="static">
				<TableCell className="whitespace-normal">
					<div className="flex min-w-0 items-center gap-2">
						<CollapsibleTrigger
							render={<Button variant="ghost" size="icon-sm" />}
							aria-label={fullName}
							className="group/disclosure"
						>
							<ChevronRightIcon className="group-data-open/disclosure:rotate-90" />
						</CollapsibleTrigger>
						<span className="flex min-w-0 flex-wrap items-baseline gap-x-2">
							{nameLink ? <InlineLink render={nameLink}>{name}</InlineLink> : name}
							{tool !== undefined && <span className="text-xs text-muted-foreground">{tool}</span>}
						</span>
					</div>
				</TableCell>
				{columns.counts && (
					<TableCell label={countLabel} className="@max-2xl/table:empty:hidden">
						{count && <Count count={count} />}
					</TableCell>
				)}
				{columns.weeks && (
					<TableCell label="Activity" className="@max-2xl/table:empty:hidden">
						{weeks && weeks.length > 0 && (
							<Spark
								className="max-w-24"
								values={weeks}
								label={`Activity by week, oldest first, ${weeks.join(", ")}`}
							/>
						)}
					</TableCell>
				)}
				{columns.latest && (
					<TableCell
						label="Last activity"
						className="whitespace-normal @max-2xl/table:empty:hidden"
					>
						{latest && <RelativeTime className="text-xs text-muted-foreground" value={latest} />}
					</TableCell>
				)}
			</TableRow>
			<CollapsibleContent render={<TableRow variant="static" />}>
				<TableCell
					colSpan={1 + Number(columns.counts) + Number(columns.weeks) + Number(columns.latest)}
					className="space-y-2 bg-muted/50 whitespace-normal"
				>
					{items.length > 0 && (
						<WorkList
							itemLink={itemLink}
							state={{ status: "ready", page: { content: [...items] } }}
						/>
					)}
					<InlineLink render={group.showAllLink}>
						Show all<span className="sr-only"> {fullName}</span>
					</InlineLink>
				</TableCell>
			</CollapsibleContent>
		</Collapsible>
	);
}

/** The work of the page in groups, in the order of the server. Expand a group to read its latest work. */
export function WorkTable({ filters, action, ...table }: WorkTableProps) {
	const { groupBy, options, state } = table;
	return (
		<div data-agent-hidden className="min-w-0 space-y-3">
			<div className="flex flex-wrap items-center gap-2 empty:hidden">
				{filters}
				<GroupBy options={options} groupBy={groupBy} />
				{state.status === "ready" && state.groups.length > 0 && action !== undefined && (
					<div className="ml-auto">{action}</div>
				)}
			</div>
			{state.status === "ready" ? (
				<WorkGroups {...table} state={state} />
			) : (
				<WorkList state={state} />
			)}
		</div>
	);
}

function WorkGroups({
	groupBy,
	options,
	state,
	importing,
	itemLink,
}: Pick<WorkTableProps, "groupBy" | "options" | "importing" | "itemLink"> & {
	state: Extract<WorkTableState, { status: "ready" }>;
}) {
	const { groups, current = false, cut = false, incomplete = [], refreshFailure } = state;
	const columns = {
		counts: groups.some(({ count }) => count !== undefined),
		weeks: groups.some(({ weeks }) => (weeks?.length ?? 0) > 0),
		latest: groups.some(({ latest }) => latest !== undefined),
	};
	const namesTool = new Set(groups.map(({ tool }) => tool)).size > 1;
	const countLabel = current ? "Now" : "In the period";
	const label = options.find((option) => option.key === groupBy)?.label ?? "Work";
	return (
		<>
			{refreshFailure && <QueryErrorAlert title="We could not refresh work" {...refreshFailure} />}
			{groups.length > 0 && <StillImporting importing={importing} />}
			{groups.length > 0 ? (
				<Table
					bordered
					stacked
					aria-label="Work"
					rowHeight="two-lines"
					columns={[
						null,
						...(columns.counts ? ["16%"] : []),
						...(columns.weeks ? ["8rem"] : []),
						...(columns.latest ? ["16%"] : []),
					]}
				>
					<TableHeader>
						<TableRow variant="static">
							<TableHead>{label}</TableHead>
							{columns.counts && <TableHead>{countLabel}</TableHead>}
							{columns.weeks && <TableHead>Activity</TableHead>}
							{columns.latest && <TableHead>Last activity</TableHead>}
						</TableRow>
					</TableHeader>
					{groups.map((group) => (
						<GroupRow
							key={group.key}
							group={group}
							columns={columns}
							countLabel={countLabel}
							namesTool={namesTool}
							itemLink={itemLink}
						/>
					))}
				</Table>
			) : (
				<NoWork
					title={current ? "No work here" : "No activity in this period"}
					importing={importing}
				/>
			)}
			{cut && <p className="text-sm text-muted-foreground">Only the first groups are shown.</p>}
			{incomplete.length > 0 && (
				<p className="text-sm text-muted-foreground">{incompleteText(incomplete)}</p>
			)}
		</>
	);
}
