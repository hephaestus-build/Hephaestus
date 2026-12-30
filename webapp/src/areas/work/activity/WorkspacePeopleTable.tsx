import { Link } from "@tanstack/react-router";
import { type ReactElement, useState } from "react";
import { detailStackKey } from "@/components/patterns/details/drawer/detail-stack";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { InlineLink } from "@/components/ui/inline-link";
import { SearchInput } from "@/components/ui/input-group";
import { Pagination } from "@/components/ui/pagination";
import {
	Table,
	TableHead,
	TableHeader,
	TableRow,
	TableBody,
	TableCell,
} from "@/components/ui/table";
import { Toggle } from "@/components/ui/toggle";
import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";
import { ItemReference } from "@/integrations/items/ItemReference";
import { byProvider } from "@/integrations/registry";
import { isAvailableReference } from "@/lib/item-reference";
import { formatNumber } from "@/lib/numbers";
import { hasText, nameOrder } from "@/lib/text";
import { ActivityProvider } from "./activity-grammar";
import { categoryLevel, personLevel } from "./activity-search";
import { ActivityCountCell, ActivityCountHeader, type CountedCategory } from "./ActivityCountCell";
import { ActivityEmpty } from "./ActivityEmpty";
import { ActivitySparkline } from "./ActivitySparkline";
import { PeopleSkeletonRows } from "./PeopleSkeletonRows";
import { PersonLastWork } from "./PersonLastWork";
import type { WorkspacePeopleRow, WorkspacePeopleState } from "./workspace-people";

const categories = ["pull-requests", "reviews", "issues"] as const;
const pageSize = 25;

function workLink(row: WorkspacePeopleRow, category?: CountedCategory) {
	const person = personLevel(row.account.person.login);
	const source = row.sourceKey === undefined ? undefined : { source: row.sourceKey };
	if (category === undefined) {
		return <DetailStackLink entry={person} levelSearch={source} />;
	}
	const detail = [detailStackKey(person), detailStackKey(categoryLevel(category))];
	return (
		<Link
			to="."
			resetScroll={false}
			search={(previous: Record<string, unknown>) => ({ ...previous, ...source, detail })}
		/>
	);
}

function Person({ row, removedFocusId }: { row: WorkspacePeopleRow; removedFocusId: string }) {
	const linkRef = useFocusOnLeave(removedFocusId);
	const { person } = row.account;
	const reference = <ItemReference to={person.reference} level="named" interactive={false} />;
	return (
		<div className="min-w-0">
			{row.canOpen ? (
				<InlineLink
					ref={linkRef}
					className="block"
					lines={1}
					title={row.name}
					render={workLink(row)}
				>
					{reference}
				</InlineLink>
			) : (
				reference
			)}
			<div className="truncate text-xs text-muted-foreground">
				{isAvailableReference(person.reference) &&
					!hasText(person.reference.nativeLabel) &&
					person.login !== row.name && <span>@{person.login} </span>}
				{row.account.kind !== "PERSON" && (
					<span>{row.account.kind === "BOT" ? "Bot" : "Treated as automation"}</span>
				)}{" "}
				{row.first && (
					<span role="img" aria-label="First contribution in this range">
						New
					</span>
				)}
			</div>
		</div>
	);
}

function Counts({ row, category }: { row: WorkspacePeopleRow; category: CountedCategory }) {
	const { counts } = row.account;
	const value = {
		"pull-requests": counts.pullRequestsOpened || counts.pullRequestsMerged,
		reviews: counts.pullRequestsReviewed,
		issues: counts.issuesOpened,
	}[category];
	const figures = <ActivityCountCell category={category} counts={counts} />;
	return value > 0 && row.canOpen ? (
		<InlineLink tone="inherit" render={workLink(row, category)}>
			{figures}
		</InlineLink>
	) : (
		figures
	);
}

function PeopleGrid({
	rows,
	label,
	providers,
	showSource,
	removedFocusId,
	stale,
}: {
	rows: WorkspacePeopleRow[];
	label: "People" | "Automation";
	providers: string[];
	showSource: boolean;
	removedFocusId: string;
	stale: boolean;
}) {
	return (
		<Table
			bordered
			aria-label={label}
			aria-busy={stale || undefined}
			data-stale={stale}
			containerClassName="@container/people"
			className="[--cell-inset:--spacing(2)] @max-4xl/people:block"
		>
			<TableHeader className="@max-4xl/people:sr-only">
				<TableRow variant="static">
					<TableHead>Person</TableHead>
					{providers.map((provider) => {
						const tool = byProvider.get(provider);
						return (
							<TableHead key={provider} colSpan={3} className="px-0 py-1 text-center">
								{providers.length > 1 && tool && (
									<span className="flex items-center justify-center gap-1 text-xs">
										<tool.mark size={14} />
										{tool.name}
									</span>
								)}
								<ActivityProvider value={provider}>
									<div className="grid grid-cols-[2fr_2fr_1fr] items-center gap-2 px-2">
										{categories.map((category) => (
											<span key={category}>
												<ActivityCountHeader category={category} />
											</span>
										))}
									</div>
								</ActivityProvider>
							</TableHead>
						);
					})}
					<TableHead>Weekly activity</TableHead>
					{label === "People" && <TableHead>Last activity</TableHead>}
				</TableRow>
			</TableHeader>
			<TableBody className="@max-4xl/people:block">
				{rows.map((row) => {
					const { account, origin, span } = row;
					const tool = origin && byProvider.get(origin.provider);
					return (
						<ActivityProvider
							key={JSON.stringify([origin?.sourceKey, account.person.id])}
							value={origin?.provider}
						>
							<TableRow variant="static" className="@max-4xl/people:block">
								<TableCell className="max-w-56 py-1 @max-4xl/people:block @max-4xl/people:max-w-none">
									<Person row={row} removedFocusId={removedFocusId} />
									{origin && showSource && (
										<span className="flex items-center gap-1 text-xs text-muted-foreground">
											{tool && <tool.mark size={12} />}
											{origin.name}
										</span>
									)}
								</TableCell>
								{providers.map((provider) => (
									<TableCell
										key={provider}
										colSpan={3}
										className="py-1 @max-4xl/people:block @max-4xl/people:empty:hidden"
									>
										{(origin?.provider ?? "") === provider && (
											<div className="grid grid-cols-[2fr_2fr_1fr] items-center gap-2 text-center @max-4xl/people:flex @max-4xl/people:gap-4">
												{categories.map((category) => (
													<span key={category}>
														<Counts row={row} category={category} />
													</span>
												))}
											</div>
										)}
									</TableCell>
								))}
								<TableCell className="py-1 @max-4xl/people:block">
									<ActivitySparkline weeks={account.weeks} span={span} />
								</TableCell>
								{label === "People" && (
									<TableCell className="py-1 @max-4xl/people:block @max-4xl/people:overflow-hidden">
										{account.lastWork && <PersonLastWork lastWork={account.lastWork} />}
									</TableCell>
								)}
							</TableRow>
						</ActivityProvider>
					);
				})}
			</TableBody>
		</Table>
	);
}

export interface WorkspacePeopleListProps {
	state: WorkspacePeopleState;
	removedFocusId?: string;
	syncing?: boolean;
	byName?: boolean;
	onByNameChange?: (byName: boolean) => void;
	/** Show recent contributors without the toolbar, followed by this link to the People tab. */
	allPeopleLink?: ReactElement;
	limit?: number;
}

const fold = (value: string) =>
	value
		.normalize("NFD")
		.replaceAll(/\p{Mn}/gu, "")
		.toLowerCase();

/** People who contributed in the selected period, most recent first. Each tool keeps its own counts.
 * Open a name for the person's work or a count for the corresponding list. */
export function WorkspacePeopleList({
	state,
	allPeopleLink,
	limit = 8,
	removedFocusId = "main",
	syncing = false,
	byName: controlledByName,
	onByNameChange,
}: WorkspacePeopleListProps) {
	const [search, setSearch] = useState("");
	const [page, setPage] = useState(1);
	const [nameOrderSelected, setNameOrderSelected] = useState(false);
	const byName = controlledByName ?? nameOrderSelected;
	if (state.status === "loading") {
		return (
			<Table bordered aria-label="Loading people" aria-busy="true">
				<TableBody>
					<PeopleSkeletonRows />
				</TableBody>
			</Table>
		);
	}
	if (state.status === "error") {
		return <QueryErrorAlert title="We could not load people" {...state} />;
	}
	const overview = allPeopleLink !== undefined;
	const query = overview ? "" : fold(search.trim());
	const matches = (row: WorkspacePeopleRow) =>
		fold(row.name).includes(query) ||
		(isAvailableReference(row.account.person.reference) &&
			fold(row.account.person.login).includes(query));
	const rows = state.people.filter((row) =>
		overview ? row.account.lastWork !== undefined : matches(row),
	);
	if (!overview && byName) {
		rows.sort((a, b) => nameOrder.compare(a.name, b.name));
	}
	const bots = overview ? [] : state.automation.filter(matches);
	const providers = [
		...new Set([...state.people, ...state.automation].map((row) => row.origin?.provider ?? "")),
	].sort();
	const showSource =
		new Set([...state.people, ...state.automation].map((row) => row.origin?.sourceKey)).size > 1;
	const pages = Math.ceil(rows.length / pageSize);
	const activePage = Math.max(1, Math.min(page, pages));
	const offset = overview ? 0 : (activePage - 1) * pageSize;
	const visible = rows.slice(offset, offset + (overview ? limit : pageSize));
	const total = state.people.length;
	return (
		<div data-agent-hidden className="@container/list space-y-3">
			{state.refreshFailure && (
				<QueryErrorAlert title="We could not refresh people" {...state.refreshFailure} />
			)}
			{state.stale && (
				<p role="status" className="text-sm text-muted-foreground">
					Activity may be out of date.
				</p>
			)}
			{state.coverage.map(({ key, note }) => (
				<p key={key} className="text-sm text-muted-foreground">
					{note}
				</p>
			))}
			{!overview && (
				<div className="flex flex-wrap items-center gap-2">
					<span role="status" aria-label="Results" className="me-auto text-sm font-medium">
						{query && `${formatNumber(rows.length)} of `}
						{formatNumber(total)} {total === 1 ? "person" : "people"}
					</span>
					<Toggle
						variant="outline"
						size="sm"
						title="Order by name"
						pressed={byName}
						onPressedChange={(next) => {
							setNameOrderSelected(next);
							onByNameChange?.(next);
							setPage(1);
						}}
					>
						Name
					</Toggle>
					<SearchInput
						className="w-full @2xl/list:w-64"
						aria-label="Search people"
						placeholder="Search people"
						value={search}
						onChange={(event) => {
							setSearch(event.target.value);
							setPage(1);
						}}
					/>
				</div>
			)}
			{visible.length > 0 ? (
				<PeopleGrid
					rows={visible}
					label="People"
					providers={providers}
					showSource={showSource}
					removedFocusId={removedFocusId}
					stale={state.stale}
				/>
			) : (
				<ActivityEmpty
					syncing={syncing && !query}
					peopleTitle={query ? "No matching people" : "No activity from people in this period"}
				/>
			)}
			{allPeopleLink ? (
				<InlineLink render={allPeopleLink}>
					All {formatNumber(total)} {total === 1 ? "person" : "people"}
				</InlineLink>
			) : (
				pages > 1 && (
					<Pagination
						aria-label="People pages"
						page={activePage}
						pageCount={pages}
						onPageChange={setPage}
					/>
				)
			)}
			{bots.length > 0 && (
				<section aria-label="Automation" className="space-y-3 pt-4">
					<h2 className="font-medium">Automation</h2>
					<PeopleGrid
						rows={bots}
						label="Automation"
						providers={providers}
						showSource={showSource}
						removedFocusId={removedFocusId}
						stale={state.stale}
					/>
				</section>
			)}
		</div>
	);
}
