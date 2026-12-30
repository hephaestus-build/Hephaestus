import { millisecondsInWeek } from "date-fns/constants";
import { type ReactElement, useState } from "react";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { Spark } from "@/components/patterns/metrics/Spark";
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
import { useNow } from "@/hooks/use-now";
import { WorkReference } from "@/integrations/items/WorkRow";
import { personLevel } from "@/integrations/levels/level-kinds";
import { PersonRow } from "@/integrations/levels/PersonRow";
import { WorkLevelLink } from "@/integrations/levels/WorkLevelLink";
import { byProvider } from "@/integrations/registry";
import { isAvailableReference } from "@/lib/item-reference";
import { formatNumber } from "@/lib/numbers";
import { nameOrder } from "@/lib/text";
import { ActivityProvider } from "./activity-grammar";
import { contributionWeekRows } from "./activity-tally";
import { ActivityCountCell, ActivityCountHeader, type CountedCategory } from "./ActivityCountCell";
import { ActivityEmpty } from "./ActivityEmpty";
import { CategoryLink } from "./CategoryLink";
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
	const { login } = row.account.person;
	if (category === undefined) {
		return (
			<WorkLevelLink
				level={personLevel(login)}
				levelSearch={row.sourceKey === undefined ? undefined : { source: row.sourceKey }}
			/>
		);
	}
	return <CategoryLink category={category} person={login} source={row.sourceKey} />;
}

function viewer(row: ListRow, viewerId?: number) {
	return "isYou" in row ? row.isYou : row.account.person.id === viewerId;
}

function latest(row: ListRow) {
	return "account" in row ? row.account.lastWork?.occurredAt : row.latest;
}

function Person({
	row,
	removedFocusId,
	personLink,
	showSource,
	isYou,
}: { row: ListRow; removedFocusId: string; showSource: boolean; isYou: boolean } & Pick<
	PeopleLinks,
	"personLink"
>) {
	const ref = useFocusOnLeave(removedFocusId);
	if ("counts" in row) {
		const accounts = row.accounts.join(" · ");
		return (
			<PersonRow
				person={row}
				ref={ref}
				isYou={isYou}
				link={personLink?.(row.key)}
				detail={<span title={accounts}>{accounts}</span>}
			/>
		);
	}
	const { login, reference } = row.account.person;
	const available = isAvailableReference(reference);
	const handle = available ? (reference.nativeLabel ?? login) : undefined;
	const name = available ? (reference.title ?? reference.nativeLabel ?? row.name) : row.name;
	const detail = [showSource ? row.origin?.name : undefined, handle === name ? undefined : handle]
		.filter(Boolean)
		.join(" · ");
	return (
		<PersonRow
			ref={ref}
			person={{
				name,
				login: available ? login : undefined,
				avatarUrl: available ? reference.avatarUrl : undefined,
			}}
			isYou={isYou}
			link={row.canOpen ? workLink(row) : undefined}
			detail={
				<>
					{row.first && (
						<span role="img" aria-label="First contribution in this period">
							New{detail && " · "}
						</span>
					)}
					<span title={detail}>{detail}</span>
				</>
			}
		/>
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
	overview,
	viewerId,
	providers,
	showSource,
	removedFocusId,
	stale,
}: {
	rows: ListRow[];
	counted: boolean;
	overview: boolean;
	viewerId?: number;
	providers: string[];
	showSource: boolean;
	removedFocusId: string;
	stale: boolean;
} & PeopleLinks) {
	return (
		<Table
			bordered
			aria-label="People"
			columns={
				overview
					? ["32%", null, "22%"]
					: ["22%", ...providers.map(() => null), ...(counted ? [] : ["8rem"]), "24%"]
			}
			rowHeight="two-lines"
			aria-busy={stale || undefined}
			data-stale={stale}
			containerClassName="@container/people"
			className="[--cell-inset:--spacing(2)] @max-4xl/people:block @max-4xl/people:[&>colgroup]:hidden"
		>
			<TableHeader className="@max-4xl/people:sr-only">
				<TableRow variant="static">
					<TableHead>Person</TableHead>
					{overview ? (
						<TableHead>Working on</TableHead>
					) : (
						providers.map((provider) => {
							const tool = byProvider.get(provider);
							return (
								<TableHead key={provider} className="px-0 py-1 text-center">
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
						})
					)}
					{!overview && !counted && <TableHead>Weekly activity</TableHead>}
					<TableHead>Last activity</TableHead>
				</TableRow>
			</TableHeader>
			<TableBody className="@max-4xl/people:block">
				{rows.map((row) => {
					const activity = "account" in row ? row : undefined;
					const origin = activity?.origin;
					const isYou = viewer(row, viewerId);
					const when = latest(row);
					const work = activity?.account.lastWork?.work;
					return (
						<ActivityProvider
							key={
								"key" in row ? row.key : JSON.stringify([origin?.sourceKey, row.account.person.id])
							}
							value={origin?.provider}
						>
							<TableRow
								variant={isYou ? "highlighted" : "static"}
								className="@max-4xl/people:block"
							>
								<TableCell className="@max-4xl/people:block @max-4xl/people:h-auto!">
									<Person
										personLink={personLink}
										row={row}
										removedFocusId={removedFocusId}
										isYou={isYou}
										showSource={showSource}
									/>
								</TableCell>
								{overview ? (
									<TableCell className="overflow-hidden @max-4xl/people:block @max-4xl/people:h-auto! @max-4xl/people:whitespace-normal">
										{work ? (
											<div className="grid min-w-0 grid-cols-[minmax(0,1fr)]">
												<div className="relative -m-1 truncate p-1">
													<WorkReference item={work} />
												</div>
											</div>
										) : (
											"–"
										)}
									</TableCell>
								) : (
									providers.map((provider) => (
										<TableCell
											key={provider}
											className="py-1 @max-4xl/people:block @max-4xl/people:h-auto! @max-4xl/people:empty:hidden"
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
									))
								)}
								{!overview && activity && (
									<TableCell className="py-1 @max-4xl/people:block @max-4xl/people:h-auto!">
										<WeeklyActivity row={activity} />
									</TableCell>
								)}
								<TableCell className="overflow-hidden @max-4xl/people:block @max-4xl/people:h-auto! @max-4xl/people:whitespace-normal">
									{!overview && activity?.account.lastWork ? (
										<PersonLastWork lastWork={activity.account.lastWork} />
									) : (
										<RelativeTime value={when} />
									)}
								</TableCell>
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
	viewerId?: number;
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
	viewerId,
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
	if (overview) {
		rows.sort(
			(a, b) =>
				Number(viewer(b, viewerId)) - Number(viewer(a, viewerId)) ||
				(latest(b)?.getTime() ?? 0) - (latest(a)?.getTime() ?? 0),
		);
	} else if (byName) {
		rows.sort((a, b) => nameOrder.compare(a.name, b.name));
	}
	const bots = state.automation.length;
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
					overview={overview}
					viewerId={viewerId}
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
					Show all<span className="sr-only"> people</span>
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
			{bots > 0 && (
				<p aria-busy={state.stale} className="text-sm text-muted-foreground">
					Automation · {formatNumber(bots)}
				</p>
			)}
		</div>
	);
}
