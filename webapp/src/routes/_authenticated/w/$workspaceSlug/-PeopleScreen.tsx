import {
	useInfiniteQuery,
	useMutation,
	useQueries,
	useQuery,
	useQueryClient,
} from "@tanstack/react-query";
import { Link, useNavigate } from "@tanstack/react-router";
import { lazy, Suspense, use, useId, useState } from "react";
import { getPersonOptions, getWorkspaceOptions } from "@/api/@tanstack/react-query.gen";
import type { Person } from "@/api/types.gen";
import { ActivityVisibility } from "@/areas/organizations/membership/people/ActivityVisibility";
import {
	directoryData,
	structureTrees,
	type ToolStructure,
} from "@/areas/organizations/membership/people/directory";
import {
	chosenIn,
	PEOPLE_EXCEPTIONS,
	type PeopleException,
	peopleStack,
	searchFor,
	type StructureSearch,
} from "@/areas/organizations/membership/people/people-address";
import {
	EXCEPTION_TEXT,
	STRIP_EXCEPTIONS,
} from "@/areas/organizations/membership/people/people-exceptions";
import {
	PeopleDirectory,
	PeopleTable,
	type DirectoryView,
} from "@/areas/organizations/membership/people/PeopleDirectory";
import { PeopleExceptions } from "@/areas/organizations/membership/people/PeopleExceptions";
import { PageSectionContext } from "@/components/patterns/page/page-section";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { PageHeaderSkeleton } from "@/components/patterns/page/PageSkeleton";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";
import { pathString, usePendingMutationIds } from "@/lib/hooks/use-pending-mutation-ids";
import { useWorkspaceAccess } from "@/app/access/use-workspace-access";
import { peopleReads } from "@/domain/integrations/reads";
import {
	allStructures,
	parseStructureKey,
	type Structure,
	type VisibilityWrite,
} from "@/domain/people/structure";
import {
	combinePanelStates,
	combineReadFailures,
	queryLoadState,
	type LoadState,
} from "@/lib/panel-state";
import { problemDetailOf } from "@/lib/problem-detail";
import { firstNonBlank } from "@/lib/text";
import { toast } from "@/lib/toast";
import { hasMinimumWorkspaceRole, type WorkspaceRole } from "@/domain/workspaces/workspace-roles";
import { useWorkspaceTools } from "@/domain/workspaces/workspace-tools";
import { NoWorkspaceContainer } from "@/routes/-NoWorkspaceContainer";
import { useAuth } from "@/runtime/auth/AuthContext";
import { infiniteListState, usePausedNextPage } from "@/runtime/tanstack-query/infinite-list";
import { invalidateWorkspaceReads } from "@/runtime/tanstack-query/invalidate-workspace-reads";
import { MEMBER_VISIBILITY_READS } from "@/runtime/tanstack-query/member-visibility-reads";
import { retainedRead, retainedReadFailure } from "@/runtime/tanstack-query/retained-read";
import {
	useQueriesReadRefusal,
	useQueryReadRefusal,
} from "@/runtime/tanstack-query/use-query-read-refusal";
import {
	connectedReads,
	exceptionRead,
	listRead,
	type Narrowed,
	narrowedTo,
	PEOPLE_PAGE,
	readsOf,
} from "./-people-read";

const MemberAccess = lazy(async () => import("./-MemberAccess"));
const PersonAdministration = lazy(async () => import("./-PersonAdministration"));

/** What each tool says about the people on the page: one read per tool for each page of people. */
function useMemberships(
	workspaceSlug: string,
	structures: readonly ToolStructure[],
	keys: readonly string[],
) {
	const pages: string[][] = [];
	for (let start = 0; start < keys.length; start += PEOPLE_PAGE) {
		pages.push(keys.slice(start, start + PEOPLE_PAGE));
	}
	const reads = useQueries({
		queries: structures.flatMap(({ tool }) => {
			const tools = peopleReads.get(tool.provider);
			return tools ? pages.map((page) => tools.memberships(workspaceSlug, page)) : [];
		}),
	});
	return { facts: reads.flatMap((read) => read.data ?? []), failure: combineReadFailures(reads) };
}

/**
 * The rows of the list: everybody, or the members of the chosen organization, team or group, with
 * what each tool says about where they belong.
 */
function useRows(
	workspaceSlug: string,
	structures: readonly ToolStructure[],
	chosen: string | undefined,
	q: string | undefined,
	enabled: boolean,
	extra: readonly Person[] = [],
	admin = false,
	narrowed?: Narrowed,
) {
	const read = listRead(workspaceSlug, chosen, q, narrowed);
	const query = useInfiniteQuery({ ...read, enabled });
	useQueryReadRefusal(read.queryKey, query.isError, query.error);
	const state = infiniteListState(
		query,
		(pages) => ({ rows: pages.flatMap((page) => page.content) }),
		usePausedNextPage(read.queryKey, query.fetchStatus),
	);
	const rows = enabled && state.status === "ready" ? state.rows : [];
	const shown = new Set(rows.map(({ person }) => person.key));
	const people = [
		...rows.map(({ person }) => person),
		...extra.filter((person) => !shown.has(person.key)),
	];
	const memberships = useMemberships(
		workspaceSlug,
		structures,
		people.map((person) => person.key),
	);
	// The members of the chosen one come first: only they hold inherited memberships.
	const said = chosen === undefined ? [] : (readsOf(chosen)?.memberFacts(chosen, rows) ?? []);
	const data = directoryData(
		structures,
		people,
		[...said, ...memberships.facts],
		useAuth().getUserId(),
		admin,
	);
	return { state, data, shown, membershipFailure: memberships.failure };
}

function Roster({
	workspaceSlug,
	structures,
	chosen,
}: {
	workspaceSlug: string;
	structures: readonly ToolStructure[];
	chosen: string;
}) {
	const { state, data, membershipFailure } = useRows(
		workspaceSlug,
		structures,
		chosen,
		undefined,
		true,
	);
	return (
		<>
			{membershipFailure && (
				<QueryErrorAlert title="Couldn’t load memberships" {...membershipFailure} />
			)}
			<PeopleTable
				state={state}
				more={state.status === "ready" ? state : undefined}
				rows={data.people}
				selected={allStructures(data.structures).find((structure) => structure.key === chosen)}
			/>
		</>
	);
}

/** For workspace admins: leave a team or group out of workspace activity, or show it again. */
function StructureVisibility({
	workspaceSlug,
	structure,
}: {
	workspaceSlug: string;
	structure: Structure;
}) {
	const queryClient = useQueryClient();
	const reads = peopleReads.get(structure.tool.provider);
	const id = parseStructureKey(structure.key)?.id ?? "";
	const key = ["people", workspaceSlug, "activity-visibility", structure.tool.provider] as const;
	const pending = usePendingMutationIds(key, (variables) => pathString(variables, "id")).has(id);
	const write = useMutation({
		mutationKey: key,
		mutationFn: async (variables: VisibilityWrite) => reads?.hide(variables),
		onSuccess: async (_data, { path }) =>
			invalidateWorkspaceReads(
				queryClient,
				path.workspaceSlug,
				new Set([...MEMBER_VISIBILITY_READS, ...(reads?.hides ?? [])]),
			),
		onError: (error, { path }) => {
			toast.error(`We could not update ${structure.name}`, {
				description: `${problemDetailOf(error)} In workspace ${path.workspaceSlug}.`,
			});
		},
	});
	return (
		<ActivityVisibility
			name={structure.name}
			hidden={structure.hidden === true}
			pending={pending}
			onChange={(hidden) => write.mutate({ path: { workspaceSlug, id }, body: { hidden } })}
		/>
	);
}

function Directory({
	adminRole,
	hasRoster,
	retryRef,
	workspaceSlug,
	structures,
	narrowed,
	narrowable,
	person,
	search,
}: ScreenProps & {
	structures: readonly ToolStructure[];
	narrowed?: Narrowed;
	narrowable: readonly PeopleException[];
	adminRole?: WorkspaceRole;
	hasRoster?: boolean;
	retryRef: React.Ref<HTMLButtonElement>;
}) {
	const navigate = useNavigate();
	const { q } = search;
	const chosen = chosenIn(search);
	const readable =
		chosen === undefined ||
		allStructures(structureTrees(structures)).some(
			(node) => node.key === chosen && node.membersVisible,
		);
	const keys = new Set(
		peopleStack(search)
			.filter((entry) => entry.kind === "person")
			.map((entry) => entry.id),
	);
	if (person !== undefined) {
		keys.add(person);
	}
	const opened = [...keys];
	const reads = useQueries({
		queries: opened.map((personKey) => ({
			...getPersonOptions({ path: { workspaceSlug, personKey } }),
			gcTime: 0,
		})),
	});
	const states = new Map<string, LoadState>();
	const extra: Person[] = [];
	for (const [index, key] of opened.entries()) {
		const read = reads[index];
		if (read) {
			states.set(key, queryLoadState(read));
			if (read.isSuccess && read.data.key === key) {
				extra.push(read.data);
			}
		}
	}
	const { state, data, shown, membershipFailure } = useRows(
		workspaceSlug,
		structures,
		readable ? chosen : undefined,
		q,
		person === undefined && readable,
		extra,
		adminRole !== undefined,
		narrowed,
	);
	return (
		<>
			{membershipFailure && (
				<QueryErrorAlert title="Couldn’t load memberships" {...membershipFailure} />
			)}
			<PeopleDirectory
				adminControls={
					adminRole &&
					((subject) => (
						<Suspense key={subject.id} fallback={<Skeleton className="h-16 w-full" />}>
							{subject.accountId !== undefined && (
								<MemberAccess
									workspaceSlug={workspaceSlug}
									accountId={subject.accountId}
									readerRole={adminRole}
									hasRoster={hasRoster}
								/>
							)}
							<PersonAdministration workspaceSlug={workspaceSlug} person={subject} />
						</Suspense>
					))
				}
				setup={
					adminRole &&
					((structure) => (
						<StructureVisibility workspaceSlug={workspaceSlug} structure={structure} />
					))
				}
				retryRef={retryRef}
				data={data}
				workspaceSlug={workspaceSlug}
				view={{ structure: chosen, q, person, show: narrowed?.exception }}
				exceptions={narrowable}
				visiblePeople={data.people.filter((entry) => shown.has(entry.id))}
				state={state}
				more={state.status === "ready" ? state : undefined}
				personStates={states}
				structureRoster={(key) => (
					<Roster workspaceSlug={workspaceSlug} structures={structures} chosen={key} />
				)}
				onChange={(next) => {
					void navigate({
						to: "/w/$workspaceSlug/people",
						params: { workspaceSlug },
						search: { q: next.q, show: next.show, ...searchFor(next.structure) },
						replace: q !== next.q && chosen === next.structure,
						resetScroll: false,
					});
				}}
			/>
		</>
	);
}
interface ScreenProps {
	workspaceSlug: string;
	person?: string;
	search: Pick<DirectoryView, "q" | "show"> & StructureSearch & { detail?: string[] };
}
export function PeopleScreen(props: ScreenProps) {
	const { workspaceSlug, person } = props;
	const headingId = useId();
	const retryRef = useFocusOnLeave(headingId);
	const section = use(PageSectionContext);
	const {
		chromeWorkspace: workspace,
		role,
		error,
		isLoading,
		retryPending,
		refetch,
	} = useWorkspaceAccess();
	const allowed =
		workspace?.workspaceSlug === workspaceSlug && role !== undefined && error === undefined;
	const { tools, state: toolState } = useWorkspaceTools();
	// Each connected tool lists its own structure. The page reads every list of every tool at once.
	const connected = allowed ? connectedReads(tools) : [];
	const lists = connected.flatMap(({ tool, reads }) =>
		reads.lists(workspaceSlug).map((read) => ({ tool, read })),
	);
	const answers = useQueries({ queries: lists.map(({ read }) => read) });
	useQueriesReadRefusal(
		lists.map(({ read }) => read.queryKey),
		answers,
	);
	const listed = answers.map((answer) => retainedRead(answer));
	const state = combinePanelStates([toolState, ...listed.map((entry) => entry.state)]);
	// A tool has a structure when each of its lists has answered.
	const structures = connected.flatMap(({ tool }) => {
		const parts = lists.flatMap((list, index) => (list.tool === tool ? [listed[index]?.data] : []));
		const complete = parts.filter((part) => part !== undefined);
		return complete.length === parts.length ? [{ tool, parts: complete }] : [];
	});
	const loaded = toolState.status === "ready" && structures.length === connected.length;
	const adminRole = allowed && hasMinimumWorkspaceRole(role, "ADMIN") ? role : undefined;
	const settings = useQuery({
		...getWorkspaceOptions({ path: { workspaceSlug } }),
		enabled: adminRole !== undefined,
	});
	const hasRoster = settings.isSuccess ? settings.data.hasRoster : undefined;
	const connectedTools = tools.flatMap((tool) => (tool.connected === true ? [tool.key] : []));
	const { show } = props.search;
	// Only an admin gets these lists, and a team or group has its own read, which cannot narrow so.
	const narrowed =
		adminRole !== undefined && show !== undefined && chosenIn(props.search) === undefined
			? narrowedTo(show, connectedTools)
			: undefined;
	// What an admin can narrow the list to. Nobody else gets these lists.
	const narrowable =
		adminRole !== undefined && toolState.status === "ready"
			? PEOPLE_EXCEPTIONS.filter((exception) => narrowedTo(exception, connectedTools))
			: [];
	// The list of one group says itself what the strip says about it, so the strip leaves.
	const exceptions =
		person === undefined && !narrowed
			? STRIP_EXCEPTIONS.flatMap((exception) =>
					narrowable.includes(exception) ? (narrowedTo(exception, connectedTools) ?? []) : [],
				)
			: [];
	const exceptionReads = exceptions.map((each) => exceptionRead(workspaceSlug, each));
	const exceptionAnswers = useQueries({ queries: exceptionReads });
	useQueriesReadRefusal(
		exceptionReads.map((read) => read.queryKey),
		exceptionAnswers,
	);
	// The list waits for the strip above it, so that the strip does not push it down later. It waits
	// only before it shows for the first time: a strip that reads again must not take the list, its
	// search and an open person away.
	const exceptionsSettled = exceptionAnswers.every((answer) => !answer.isPending);
	const [shownIn, setShownIn] = useState<string>();
	const groups = exceptions.flatMap(({ exception }, index) => {
		const page = exceptionAnswers[index]?.data;
		return page === undefined || page.content.length === 0
			? []
			: [
					{
						exception,
						names: page.content.map(
							({ name }) => firstNonBlank(name.trim()) ?? EXCEPTION_TEXT[exception].unnamed,
						),
						more: page.nextCursor !== undefined,
					},
				];
	});
	if (error !== undefined) {
		return (
			<PageLayout>
				<PageHeader title={person === undefined ? "People" : "Person"} headingId={headingId} />
				<QueryErrorAlert
					title="Couldn’t check workspace access"
					error={error}
					pending={retryPending}
					onRetry={refetch}
					retryRef={retryRef}
				/>
			</PageLayout>
		);
	}
	if (isLoading) {
		return (
			<PageLayout>
				<PageHeaderSkeleton />
			</PageLayout>
		);
	}
	if (!allowed) {
		return <NoWorkspaceContainer />;
	}
	const listShows = loaded && (exceptionsSettled || shownIn === workspaceSlug);
	if (listShows && shownIn !== workspaceSlug) {
		setShownIn(workspaceSlug);
	}
	// The tools first: without them the page does not know which lists to read again.
	const failure =
		state.status === "ready"
			? (retainedReadFailure(toolState) ?? combineReadFailures(answers))
			: undefined;
	return (
		<PageLayout>
			{person === undefined && (
				<PageSectionContext
					value={{
						title: "People",
						tabs: section?.tabs ?? null,
						actions: adminRole ? (
							<Button
								render={
									<Link
										to="/w/$workspaceSlug/admin/members"
										params={{ workspaceSlug }}
										hash="invite"
									/>
								}
							>
								Invite
							</Button>
						) : undefined,
					}}
				>
					<PageHeader title="People" headingId={headingId} />
				</PageSectionContext>
			)}
			{failure && <QueryErrorAlert title="Couldn’t refresh filters" {...failure} />}
			{(state.status === "loading" || (loaded && !listShows)) && <PageHeaderSkeleton />}
			{state.status === "error" && (
				<QueryErrorAlert retryRef={retryRef} title="Couldn’t load filters" {...state} />
			)}
			{listShows && (
				<>
					<PeopleExceptions
						groups={groups}
						failure={combineReadFailures(exceptionAnswers)}
						listLink={(exception) => (
							<Link
								to="/w/$workspaceSlug/people"
								params={{ workspaceSlug }}
								search={{ show: exception }}
							/>
						)}
					/>
					<Directory
						adminRole={adminRole}
						hasRoster={hasRoster}
						retryRef={retryRef}
						{...props}
						key={workspaceSlug}
						structures={structures}
						narrowed={narrowed}
						narrowable={narrowable}
					/>
				</>
			)}
		</PageLayout>
	);
}
