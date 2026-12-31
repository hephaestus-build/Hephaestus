import { ChevronRightIcon } from "lucide-react";
import { type ReactElement, type ReactNode, useId } from "react";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { Spark } from "@/components/patterns/metrics/Spark";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { Collapsible, CollapsibleTrigger, CollapsibleContent } from "@/components/ui/collapsible";
import { InlineLink } from "@/components/ui/inline-link";
import { SegmentedLink, SegmentedLinks } from "@/components/ui/segmented-control";
import {
	Table,
	TableHeader,
	TableHead,
	TableBody,
	TableRow,
	TableCell,
} from "@/components/ui/table";
import { useWorkGlyph } from "@/integrations/registry";
import { formatNumber } from "@/lib/numbers";
import type { WorkGroup } from "./activity/activity-search";
import type { GroupCount, WorkTableGroup, WorkTableState } from "./work-table";
import { WorkList, type WorkListProps } from "./WorkList";

type Links = Pick<WorkListProps, "itemLink">;
export interface WorkTableProps extends Links {
	groupBy: WorkGroup;
	options: readonly { key: WorkGroup; label: string; link: ReactElement }[];
	state: WorkTableState;
	/** An action on the work of all groups, such as its copy as text. It leaves with the last group. */
	action?: ReactNode;
	/** The name of the one tool that the page shows. Without it the page shows the work of several. */
	toolName?: string;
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
	const { name, items, latest, weeks, count } = group;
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
							{name}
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
export function WorkTable({ groupBy, options, state, action, toolName, itemLink }: WorkTableProps) {
	if (state.status !== "ready") {
		return <WorkList state={state} />;
	}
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
		<div data-agent-hidden className="min-w-0 space-y-3">
			<div className="flex flex-wrap items-center justify-between gap-2 empty:hidden">
				<GroupBy options={options} groupBy={groupBy} />
				{groups.length > 0 && action}
			</div>
			{refreshFailure && <QueryErrorAlert title="We could not refresh work" {...refreshFailure} />}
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
				<EmptyState
					variant="plain"
					title={current ? "No work here" : "No activity in this period"}
				/>
			)}
			{cut && <p className="text-sm text-muted-foreground">Only the first groups are shown.</p>}
			{incomplete.length > 0 && (
				<p className="text-sm text-muted-foreground">
					{toolName === undefined
						? "Some work can be missing, because not every tool answered in full."
						: `Some work can be missing, because ${toolName} did not answer in full.`}
				</p>
			)}
		</div>
	);
}
