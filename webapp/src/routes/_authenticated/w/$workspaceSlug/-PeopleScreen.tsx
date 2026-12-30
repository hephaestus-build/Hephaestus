import { useInfiniteQuery, useQuery, useQueries } from "@tanstack/react-query";
import { Link, useNavigate } from "@tanstack/react-router";
import { useId } from "react";
import {
	getWorkspaceMembershipOptions,
	getWorkspaceOptions,
	getPersonOptions,
	listPlacesOptions,
	listToolsOptions,
} from "@/api/@tanstack/react-query.gen";
import type { Person } from "@/api/types.gen";
import { workspaceMemberRows } from "@/areas/workspaces/admin/members/workspace-members";
import { WorkspaceMemberAccess } from "@/areas/workspaces/admin/members/WorkspaceMembersTable";
import { directoryData, type PlaceList } from "@/areas/workspaces/people/directory";
import { peopleStack } from "@/areas/workspaces/people/people-address";
import {
	PeopleDirectory,
	PeopleTable,
	type DirectoryView,
} from "@/areas/workspaces/people/PeopleDirectory";
import { PageSectionContext } from "@/components/patterns/page/page-section";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { PageHeaderSkeleton } from "@/components/patterns/page/PageSkeleton";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";
import { useWorkspaceAccess } from "@/hooks/use-workspace-access";
import { teamSetupLabel } from "@/integrations/items/team-noun";
import { allPlaces } from "@/integrations/places/people";
import {
	combinePanelStates,
	combineReadFailures,
	queryLoadState,
	type LoadState,
} from "@/lib/panel-state";
import { hasMinimumWorkspaceRole, type WorkspaceRole } from "@/lib/workspace-roles";
import { NoWorkspaceContainer } from "@/routes/-NoWorkspaceContainer";
import { useAuth } from "@/runtime/auth/AuthContext";
import { infiniteListState, usePausedNextPage } from "@/runtime/tanstack-query/infinite-list";
import { retainedRead } from "@/runtime/tanstack-query/retained-read";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";
import { peopleRead } from "./-people-read";
import { useMemberActions } from "./admin/-use-member-actions";

function usePeople(workspaceSlug: string, place?: string, q?: string, enabled = true) {
	const options = peopleRead(workspaceSlug, place, q);
	const query = useInfiniteQuery({ ...options, enabled });
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	const paused = usePausedNextPage(options.queryKey, query.fetchStatus);
	return infiniteListState(
		query,
		(pages) => ({ people: pages.flatMap((page) => page.content) }),
		paused,
	);
}

function Roster({
	workspaceSlug,
	filters,
	placeKey,
}: {
	workspaceSlug: string;
	filters: PlaceList;
	placeKey: string;
}) {
	const state = usePeople(workspaceSlug, placeKey);
	const data = directoryData(filters, state.status === "ready" ? state.people : []);
	const selected = allPlaces(data.places).find((place) => place.key === placeKey);
	return (
		<PeopleTable
			state={state}
			more={state.status === "ready" ? state : undefined}
			rows={data.people}
			selected={selected}
		/>
	);
}

function MemberAccess({
	workspaceSlug,
	accountId,
	readerRole,
	hasRoster,
}: {
	workspaceSlug: string;
	accountId: string;
	readerRole: WorkspaceRole;
	hasRoster?: boolean;
}) {
	const options = getWorkspaceMembershipOptions({ path: { workspaceSlug, accountId } });
	const query = useQuery({ ...options, gcTime: 0, staleTime: 0 });
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	const members = workspaceMemberRows(
		query.isSuccess && query.data.account.id === accountId && query.data.leftAt === null
			? [query.data]
			: [],
	);
	const { controls, dialogs } = useMemberActions({ workspaceSlug, readerRole, members, hasRoster });
	return (
		<>
			<WorkspaceMemberAccess member={members[0]} state={queryLoadState(query)} {...controls} />
			{dialogs}
		</>
	);
}

function Directory({
	adminRole,
	hasRoster,
	retryRef,
	workspaceSlug,
	filters,
	person,
	search,
}: ScreenProps & {
	filters: PlaceList;
	adminRole?: WorkspaceRole;
	hasRoster?: boolean;
	retryRef: React.Ref<HTMLButtonElement>;
}) {
	const navigate = useNavigate();
	const { place, q } = search;
	const readable =
		place === undefined || filters.places.some((node) => node.key === place && node.membersVisible);
	const rows = usePeople(workspaceSlug, place, q, person === undefined && readable);
	const list = rows.status === "ready" && person === undefined && readable ? rows.people : [];
	const keys = new Set(
		peopleStack(search)
			.filter((entry) => entry.kind === "person")
			.map((entry) => entry.id),
	);
	if (person !== undefined) {
		keys.add(person);
	}
	for (const row of list) {
		keys.delete(row.key);
	}
	const missing = [...keys];
	const reads = useQueries({
		queries: missing.map((personKey) => ({
			...getPersonOptions({ path: { workspaceSlug, personKey } }),
			gcTime: 0,
		})),
	});
	const states = new Map<string, LoadState>();
	const extra: Person[] = [];
	for (const [index, key] of missing.entries()) {
		const read = reads[index];
		if (read) {
			states.set(key, queryLoadState(read));
			if (read.isSuccess && read.data.key === key) {
				extra.push(read.data);
			}
		}
	}
	const data = directoryData(filters, [...list, ...extra], useAuth().getUserId());
	const visible = new Set(list.map((row) => row.key));
	return (
		<PeopleDirectory
			memberAccess={
				adminRole &&
				((accountId) => (
					<MemberAccess
						key={accountId}
						workspaceSlug={workspaceSlug}
						accountId={accountId}
						readerRole={adminRole}
						hasRoster={hasRoster}
					/>
				))
			}
			teamSetup={
				adminRole &&
				((team) => (
					<InlineLink
						render={
							<Link
								to="/w/$workspaceSlug/admin/teams"
								params={{ workspaceSlug }}
								search={{ q: team.name }}
							/>
						}
					>
						{teamSetupLabel}
					</InlineLink>
				))
			}
			retryRef={retryRef}
			data={data}
			workspaceSlug={workspaceSlug}
			view={{ place, q, person }}
			visiblePeople={data.people.filter((entry) => visible.has(entry.id))}
			state={rows}
			more={rows.status === "ready" ? rows : undefined}
			personStates={states}
			placeRoster={(placeKey) => (
				<Roster workspaceSlug={workspaceSlug} filters={filters} placeKey={placeKey} />
			)}
			onChange={(next) => {
				void navigate({
					to: "/w/$workspaceSlug/people",
					params: { workspaceSlug },
					search: { q: next.q, place: next.place },
					replace: q !== next.q && place === next.place,
					resetScroll: false,
				});
			}}
		/>
	);
}
interface ScreenProps {
	workspaceSlug: string;
	person?: string;
	search: Pick<DirectoryView, "place" | "q"> & { detail?: string[] };
}
export function PeopleScreen(props: ScreenProps) {
	const { workspaceSlug, person } = props;
	const headingId = useId();
	const retryRef = useFocusOnLeave(headingId);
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
	const path = { workspaceSlug };
	const placesOptions = listPlacesOptions({ path });
	const toolsOptions = listToolsOptions({ path });
	const places = useQuery({ ...placesOptions, enabled: allowed });
	const tools = useQuery({ ...toolsOptions, enabled: allowed });
	useQueryReadRefusal(placesOptions.queryKey, places.isError, places.error);
	useQueryReadRefusal(toolsOptions.queryKey, tools.isError, tools.error);
	const placeRead = retainedRead(places);
	const toolRead = retainedRead(tools);
	const state = combinePanelStates([placeRead.state, toolRead.state]);
	const adminRole = allowed && hasMinimumWorkspaceRole(role, "ADMIN") ? role : undefined;
	const settings = useQuery({
		...getWorkspaceOptions({ path: { workspaceSlug } }),
		enabled: adminRole !== undefined,
	});
	const hasRoster = settings.isSuccess ? settings.data.hasRoster : undefined;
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
	const failure = state.status === "ready" ? combineReadFailures([places, tools]) : undefined;
	return (
		<PageLayout>
			{person === undefined && (
				<PageSectionContext
					value={{
						title: "People",
						tabs: null,
						actions:
							adminRole && hasRoster === false ? (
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
			{state.status === "loading" && <PageHeaderSkeleton />}
			{state.status === "error" && (
				<QueryErrorAlert retryRef={retryRef} title="Couldn’t load filters" {...state} />
			)}
			{placeRead.data && toolRead.data && (
				<Directory
					adminRole={adminRole}
					hasRoster={hasRoster}
					retryRef={retryRef}
					{...props}
					key={workspaceSlug}
					filters={{ places: placeRead.data, tools: toolRead.data }}
				/>
			)}
		</PageLayout>
	);
}
