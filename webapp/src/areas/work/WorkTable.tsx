import { ChevronRightIcon } from "lucide-react";
import { useId, type ReactElement } from "react";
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
import { WorkReference } from "@/integrations/items/WorkRow";
import { PersonRow } from "@/integrations/levels/PersonRow";
import { useWorkGlyph } from "@/integrations/registry";
import { formatNumber } from "@/lib/numbers";
import type { GroupCount, WorkTableGroup, WorkTableState } from "./work-table";
import { WorkList, type WorkListProps } from "./WorkList";

type GroupKey = "person" | "type" | "place";
type Links = Pick<WorkListProps, "itemLink" | "personLink" | "placeLink">;
export interface WorkTableProps extends Links {
	groupBy: GroupKey;
	options: readonly { key: GroupKey; label: string; link: ReactElement }[];
	state: WorkTableState;
	filtered?: WorkListProps;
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

function GroupRow({
	group,
	hasCounts,
	weeks,
	working,
	last,
	links,
}: {
	group: WorkTableGroup;
	hasCounts: boolean;
	weeks: boolean;
	working: boolean;
	last: boolean;
	links: Links;
}) {
	const { person, rows } = group;
	const name =
		!person && group.detail !== undefined ? `${group.detail} / ${group.name}` : group.name;
	const items = rows.status === "ready" ? rows.page.content.slice(0, 3) : [];
	const first = items[0];
	const latest = group.latest ?? first?.lastEventAt;
	const counts = group.counts?.filter((count) => count.count > 0) ?? [];

	const ids = items.map((item) => item.id).filter(Boolean);
	const { itemLink } = links;
	const expandable = rows.status !== "ready" || items.length > 0 || group.showAllLink !== undefined;
	return (
		<Collapsible render={<TableBody />}>
			<TableRow variant={person?.isYou === true ? "highlighted" : "static"}>
				<TableCell className="whitespace-normal">
					<div className="flex min-w-0 items-center gap-2">
						{expandable ? (
							<CollapsibleTrigger
								render={<Button variant="ghost" size="icon-sm" />}
								aria-label={name}
								className="group/disclosure"
							>
								<ChevronRightIcon className="group-data-open/disclosure:rotate-90" />
							</CollapsibleTrigger>
						) : (
							<span className="w-8 shrink-0" />
						)}
						{person ? (
							<PersonRow
								person={{ ...person, name }}
								link={group.link}
								detail={group.detail}
								isYou={person.isYou}
							/>
						) : (
							<InlineLink render={group.link} lines={1}>
								{group.mark} {name}
							</InlineLink>
						)}
					</div>
				</TableCell>
				{working && (
					<TableCell label="Working on" className="min-w-0 @max-2xl/table:empty:hidden">
						{first && (
							<div className="grid min-w-0 grid-cols-[minmax(0,1fr)]">
								<div className="relative -m-1 truncate p-1">
									<WorkReference
										item={first}
										itemLink={itemLink ? (id) => itemLink(id, ids) : undefined}
									/>
								</div>
							</div>
						)}
					</TableCell>
				)}
				{hasCounts && (
					<TableCell label="In the period" className="@max-2xl/table:empty:hidden">
						{counts.length > 0 && (
							<div className="flex flex-wrap gap-2">
								{counts.map((count) => (
									<Count key={JSON.stringify([count.tool, count.kind])} count={count} />
								))}
							</div>
						)}
					</TableCell>
				)}
				{weeks && (
					<TableCell label="Activity" className="@max-2xl/table:empty:hidden">
						{group.weeks && group.weeks.length > 0 && (
							<Spark
								className="max-w-24"
								values={group.weeks}
								label={`Activity by week, oldest first, ${group.weeks.join(", ")}`}
							/>
						)}
					</TableCell>
				)}
				{last && (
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
					colSpan={1 + Number(hasCounts) + Number(weeks) + Number(working) + Number(last)}
					className="space-y-2 bg-muted/50 whitespace-normal"
				>
					<WorkList
						{...links}
						state={rows.status === "ready" ? { status: "ready", page: { content: items } } : rows}
					/>
					{group.showAllLink && (
						<InlineLink render={group.showAllLink}>
							Show all<span className="sr-only"> {name}</span>
						</InlineLink>
					)}
				</TableCell>
			</CollapsibleContent>
		</Collapsible>
	);
}

/** Expand a person, type or place to read its latest work. A filter for one type shows that tool’s own columns. */
export function WorkTable({ groupBy, options, state, filtered, ...links }: WorkTableProps) {
	if (filtered) {
		return <WorkList {...links} {...filtered} />;
	}
	if (state.status !== "ready") {
		return <WorkList state={state} />;
	}
	const groups = state.pinned ? [state.pinned, ...state.groups] : state.groups;
	const hasCounts = groups.some((group) => (group.counts ?? []).some((count) => count.count > 0));
	const weeks = groups.some((group) => (group.weeks?.length ?? 0) > 0);
	// Under a type the first row of a group is only one of its rows, not what a person works on.
	const working =
		groupBy !== "type" &&
		groups.some((group) => group.rows.status === "ready" && group.rows.page.content.length > 0);
	const last = groups.some(
		(group) =>
			group.latest !== undefined ||
			(group.rows.status === "ready" && group.rows.page.content[0]?.lastEventAt !== undefined),
	);
	const label = options.find((option) => option.key === groupBy)?.label ?? "Work";
	return (
		<div data-agent-hidden className="min-w-0 space-y-3">
			<GroupBy options={options} groupBy={groupBy} />
			{state.refreshFailure && (
				<QueryErrorAlert title="We could not refresh work" {...state.refreshFailure} />
			)}
			{groups.length > 0 ? (
				<Table
					bordered
					stacked
					aria-label="Work"
					aria-busy={state.stale}
					rowHeight="two-lines"
					columns={[
						"32%",
						...(working ? [null] : []),
						...(hasCounts ? ["16%"] : []),
						...(weeks ? ["8rem"] : []),
						...(last ? ["16%"] : []),
					]}
				>
					<TableHeader>
						<TableRow variant="static">
							<TableHead>{label}</TableHead>
							{working && <TableHead>Working on</TableHead>}
							{hasCounts && <TableHead>In the period</TableHead>}
							{weeks && <TableHead>Activity</TableHead>}
							{last && <TableHead>Last activity</TableHead>}
						</TableRow>
					</TableHeader>
					{groups.map((group) => (
						<GroupRow
							key={group.key}
							group={group}
							hasCounts={hasCounts}
							weeks={weeks}
							working={working}
							last={last}
							links={links}
						/>
					))}
				</Table>
			) : (
				<EmptyState variant="plain" title="No activity in this period" />
			)}
			{state.quiet !== undefined && state.quiet > 0 && (
				<p className="text-sm text-muted-foreground">
					No activity for 30 days · {formatNumber(state.quiet)}
				</p>
			)}
			{state.automation !== undefined && state.automation > 0 && (
				<p className="text-sm text-muted-foreground">
					Automation · {formatNumber(state.automation)}
				</p>
			)}
		</div>
	);
}
