import { useInfiniteQuery, useQuery, useQueries } from "@tanstack/react-query";
import { useNavigate } from "@tanstack/react-router";
import { useId } from "react";
import { getPersonOptions, getWorkPlacesOptions } from "@/api/@tanstack/react-query.gen";
import type { Places, Person } from "@/api/types.gen";
import { directoryData } from "@/areas/workspaces/people/directory";
import { peopleStack, workAddress } from "@/areas/workspaces/people/people-address";
import {
	PeopleDirectory,
	PeopleTable,
	type DirectoryView,
} from "@/areas/workspaces/people/PeopleDirectory";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { PageHeaderSkeleton } from "@/components/patterns/page/PageSkeleton";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";
import { useWorkspaceAccess } from "@/hooks/use-workspace-access";
import type { WorkViewer } from "@/integrations/levels/work-viewer";
import { allPlaces } from "@/integrations/places/people";
import { queryLoadState, type LoadState } from "@/lib/panel-state";
import { NoWorkspaceContainer } from "@/routes/-NoWorkspaceContainer";
import { infiniteListState, usePausedNextPage } from "@/runtime/tanstack-query/infinite-list";
import { retainedRead } from "@/runtime/tanstack-query/retained-read";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";
import { peopleRead } from "./-people-read";

function usePeople(workspaceSlug: string, where?: string, q?: string, enabled = true) {
	const options = peopleRead(workspaceSlug, where, q);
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
	places,
	placeKey,
	work,
}: {
	workspaceSlug: string;
	places: Places;
	placeKey: string;
	work: React.ComponentProps<typeof PeopleTable>["work"];
}) {
	const state = usePeople(workspaceSlug, placeKey);
	const data = directoryData(places, state.status === "ready" ? state.people : []);
	const selected = allPlaces(data.places).find((place) => place.key === placeKey);
	return (
		<PeopleTable
			state={state}
			more={state.status === "ready" ? state : undefined}
			rows={data.people}
			places={data.places}
			selected={selected}
			work={work}
		/>
	);
}

function Directory({
	viewer,
	retryRef,
	workspaceSlug,
	workspaceName,
	places,
	person,
	search,
}: ScreenProps & {
	viewer: Exclude<WorkViewer, "visitor">;
	workspaceName: string;
	places: Places;
	retryRef: React.Ref<HTMLButtonElement>;
}) {
	const navigate = useNavigate();
	const { where, q } = search;
	const rows = usePeople(workspaceSlug, where, q, person === undefined);
	const list = rows.status === "ready" && person === undefined ? rows.people : [];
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
	const data = directoryData(places, [...list, ...extra]);
	const visible = new Set(list.map((row) => row.key));
	return (
		<PeopleDirectory
			viewer={viewer}
			retryRef={retryRef}
			data={data}
			workspaceSlug={workspaceSlug}
			workspaceName={workspaceName}
			view={{ where, q, person }}
			visiblePeople={data.people.filter((entry) => visible.has(entry.id))}
			state={rows}
			more={rows.status === "ready" ? rows : undefined}
			personStates={states}
			placeRoster={(placeKey, work) => (
				<Roster workspaceSlug={workspaceSlug} places={places} placeKey={placeKey} work={work} />
			)}
			onChange={(next) => {
				void navigate({
					to: "/w/$workspaceSlug/people",
					params: { workspaceSlug },
					search: { q: next.q, where: next.where },
					replace: q !== next.q && where === next.where,
					resetScroll: false,
				});
			}}
			workHref={(target) => workAddress(workspaceSlug, target)}
		/>
	);
}
interface ScreenProps {
	workspaceSlug: string;
	person?: string;
	search: Pick<DirectoryView, "where" | "q"> & { detail?: string[] };
}
export function PeopleScreen(props: ScreenProps) {
	const { workspaceSlug, person } = props;
	const headingId = useId();
	const retryRef = useFocusOnLeave(headingId);
	const {
		chromeWorkspace: workspace,
		role,
		isAdmin,
		error,
		isLoading,
		retryPending,
		refetch,
	} = useWorkspaceAccess();
	const allowed =
		workspace?.workspaceSlug === workspaceSlug && role !== undefined && error === undefined;
	const options = getWorkPlacesOptions({ path: { workspaceSlug } });
	const query = useQuery({ ...options, enabled: allowed });
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	const { state, data } = retainedRead(query);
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
	const failure = state.status === "ready" ? state.refreshFailure : undefined;
	return (
		<PageLayout>
			{person === undefined && <PageHeader title="People" headingId={headingId} />}
			{failure && <QueryErrorAlert title="Couldn’t refresh filters" {...failure} />}
			{state.status === "loading" && <PageHeaderSkeleton />}
			{state.status === "error" && (
				<QueryErrorAlert retryRef={retryRef} title="Couldn’t load filters" {...state} />
			)}
			{data && (
				<Directory
					viewer={isAdmin ? "admin" : "member"}
					retryRef={retryRef}
					{...props}
					key={workspaceSlug}
					workspaceName={workspace.displayName}
					places={data}
				/>
			)}
		</PageLayout>
	);
}
