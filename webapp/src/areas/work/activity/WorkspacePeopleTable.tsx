import { Link } from "@tanstack/react-router";
import { millisecondsInWeek } from "date-fns/constants";
import { type ReactElement, useState } from "react";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { detailStackKey } from "@/components/patterns/details/drawer/detail-stack";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { Spark } from "@/components/patterns/metrics/Spark";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { PersonAvatar } from "@/components/ui/avatar";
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
import { useNow } from "@/hooks/use-now";
import { ItemReference } from "@/integrations/items/ItemReference";
import { byProvider } from "@/integrations/registry";
import { isAvailableReference } from "@/lib/item-reference";
import { formatNumber } from "@/lib/numbers";
import { hasText, nameOrder } from "@/lib/text";
import { ActivityProvider } from "./activity-grammar";
import { categoryLevel, personLevel } from "./activity-search";
import { contributionWeekRows } from "./activity-tally";
import { ActivityCountCell, ActivityCountHeader, type CountedCategory } from "./ActivityCountCell";
import { ActivityEmpty } from "./ActivityEmpty";
import { PeopleSkeletonRows } from "./PeopleSkeletonRows";
import { PersonLastWork } from "./PersonLastWork";
import type { WorkspacePeopleRow, WorkspacePeopleState } from "./workspace-people";
import { countedCategories, type CountedPerson } from "./workspace-people-counts";

type ListRow = WorkspacePeopleRow | CountedPerson;
interface PeopleLinks {
	personLink?: (key: string) => ReactElement;
	listLink?: (query: string) => ReactElement;
}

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

function Person({
	row,
	removedFocusId,
	personLink,
}: { row: ListRow; removedFocusId: string } & Pick<PeopleLinks, "personLink">) {
	const linkRef = useFocusOnLeave(removedFocusId);
	if ("counts" in row) {
		const name = (
			<span className="truncate">
				{row.name}
				{row.isYou && " (you)"}
			</span>
		);
		return (
			<div className="flex min-w-0 items-center gap-2">
				<PersonAvatar person={row} size="sm" />
				<div className="min-w-0">
					{personLink ? (
						<InlineLink render={personLink(row.key)} ref={linkRef} lines={1}>
							{name}
						</InlineLink>
					) : (
						name
					)}
					<div className="truncate text-xs text-muted-foreground" title={row.accounts.join(" · ")}>
						{row.accounts.join(" · ")}
					</div>
				</div>
			</div>
		);
	}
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

function WeeklyActivity({ row }: { row: WorkspacePeopleRow }) {
	const now = useNow();
	const weeks = contributionWeekRows(row.account.weeks, row.span);
	const last = weeks.at(-1);
	const current = last !== undefined && last.start <= now && now < last.start + millisecondsInWeek;
	const values = weeks.map((week) => week.count);
	return (
		<Spark
			className="max-w-24"
			values={values}
			shape="bars"
			lastOpen={current}
			label={`Contributions by week, oldest first, ${values.join(", ")}`}
		/>
	);
}

function CountLink({
	row,
	provider,
	category,
	listLink,
}: { row: CountedPerson; provider: string; category: CountedCategory } & Pick<
	PeopleLinks,
	"listLink"
>) {
	const value = row.counts.get(provider)?.[category];
	if (!value) {
		return null;
	}
	const tool = byProvider.get(provider);
	const number = (
		<ActivityProvider value={provider}>
			<span className="inline-flex items-center gap-1 font-medium tabular-nums">
				<span className="@4xl/people:sr-only">
					{tool?.name} <ActivityCountHeader category={category} />
				</span>
				{formatNumber(value.count)}
			</span>
		</ActivityProvider>
	);
	return listLink ? (
		<InlineLink tone="inherit" render={listLink(value.query)}>
			{number}
		</InlineLink>
	) : (
		number
	);
}

function PeopleGrid({
	personLink,
	listLink,
	counted,
	rows,
	label,
	providers,
	showSource,
	removedFocusId,
	stale,
}: {
	rows: ListRow[];
	counted: boolean;
	label: "People" | "Active people" | "Automation";
	providers: string[];
	showSource: boolean;
	removedFocusId: string;
	stale: boolean;
} & PeopleLinks) {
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
										{countedCategories.map((category) => (
											<span key={category}>
												<ActivityCountHeader category={category} />
											</span>
										))}
									</div>
								</ActivityProvider>
							</TableHead>
						);
					})}
					{!counted && <TableHead>Weekly activity</TableHead>}
					{label !== "Automation" && <TableHead>Last activity</TableHead>}
				</TableRow>
			</TableHeader>
			<TableBody className="@max-4xl/people:block">
				{rows.map((row) => {
					const activity = "account" in row ? row : undefined;
					const origin = activity?.origin;
					const tool = origin && byProvider.get(origin.provider);
					return (
						<ActivityProvider
							key={
								"key" in row ? row.key : JSON.stringify([origin?.sourceKey, row.account.person.id])
							}
							value={origin?.provider}
						>
							<TableRow
								variant={"isYou" in row && row.isYou ? "highlighted" : "static"}
								className="@max-4xl/people:block"
							>
								<TableCell className="max-w-56 py-1 @max-4xl/people:block @max-4xl/people:max-w-none">
									<Person personLink={personLink} row={row} removedFocusId={removedFocusId} />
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
										{("counts" in row
											? row.counts.has(provider)
											: (origin?.provider ?? "") === provider) && (
											<div className="grid grid-cols-[2fr_2fr_1fr] items-center gap-2 text-center @max-4xl/people:flex @max-4xl/people:flex-wrap @max-4xl/people:gap-x-4">
												{countedCategories.map((category) => (
													<span key={category}>
														{"counts" in row ? (
															<CountLink
																row={row}
																provider={provider}
																category={category}
																listLink={listLink}
															/>
														) : (
															<Counts row={row} category={category} />
														)}
													</span>
												))}
											</div>
										)}
									</TableCell>
								))}
								{activity && (
									<TableCell className="py-1 @max-4xl/people:block">
										<WeeklyActivity row={activity} />
									</TableCell>
								)}
								{label !== "Automation" && (
									<TableCell className="py-1 @max-4xl/people:block @max-4xl/people:overflow-hidden">
										{activity?.account.lastWork && (
											<PersonLastWork lastWork={activity.account.lastWork} />
										)}
										{"latest" in row && row.latest && <RelativeTime value={row.latest} />}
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

export interface WorkspacePeopleListProps extends PeopleLinks {
	state: WorkspacePeopleState<ListRow>;
	removedFocusId?: string;
	syncing?: boolean;
	byName?: boolean;
	onByNameChange?: (byName: boolean) => void;
	/** Show recent contributors without the toolbar, followed by this link to the full list. */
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
	personLink,
	listLink,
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
	const matches = (row: ListRow) =>
		fold(row.name).includes(query) ||
		("accounts" in row
			? row.accounts.some((account) => fold(account).includes(query))
			: isAvailableReference(row.account.person.reference) &&
				fold(row.account.person.login).includes(query));
	const rows = state.people.filter((row) =>
		overview ? !("account" in row) || row.account.lastWork !== undefined : matches(row),
	);
	if (!overview && byName) {
		rows.sort((a, b) => nameOrder.compare(a.name, b.name));
	}
	const bots = overview ? [] : state.automation.filter(matches);
	const origins = [...state.people, ...state.automation].flatMap((row) =>
		"account" in row ? [row.origin] : [],
	);
	const providers =
		state.providers ?? [...new Set(origins.map((origin) => origin?.provider ?? ""))].sort();
	const showSource = new Set(origins.map((origin) => origin?.sourceKey)).size > 1;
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
					personLink={personLink}
					listLink={listLink}
					counted={state.providers !== undefined}
					rows={visible}
					label={overview ? "Active people" : "People"}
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
					Show all<span className="sr-only"> active people</span>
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
						personLink={personLink}
						listLink={listLink}
						counted={state.providers !== undefined}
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
