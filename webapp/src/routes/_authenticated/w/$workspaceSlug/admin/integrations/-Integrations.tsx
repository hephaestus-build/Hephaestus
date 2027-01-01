import { useQuery } from "@tanstack/react-query";
import { type ComponentType, lazy, Suspense, useState } from "react";
import { IntegrationApps } from "@/routes/_authenticated/-IntegrationApps";

import {
	getIntegrationCatalogOptions,
	listConnectionsOptions,
} from "@/api/@tanstack/react-query.gen";
import type { IntegrationCatalogEntry } from "@/api/types.gen";
import {
	WorkspaceConnectionList,
	type WorkspaceConnectionTool,
} from "@/areas/context/connections/admin/integrations/WorkspaceConnectionList";
import { connectionScope, scmOffer, scmSettings } from "@/areas/context/connections/lib/settings";
import { syncPollInterval } from "@/areas/context/connections/lib/sync-poll";
import { parseDetailStack } from "@/components/patterns/details/drawer/detail-stack";
import { DetailDrawerStack } from "@/components/patterns/details/drawer/DetailDrawerStack";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { levelPathAt } from "@/components/patterns/details/drawer/level-path";
import { LevelHeader } from "@/components/patterns/details/drawer/LevelHeader";
import { useDetailStack } from "@/components/patterns/details/drawer/use-detail-stack";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { DrawerBody } from "@/components/ui/drawer";
import { Skeleton } from "@/components/ui/skeleton";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";
import { LevelLoading } from "@/components/patterns/status/LevelStates";
import { setupByProvider } from "@/domain/integrations/setup";
import { toolSource } from "@/domain/integrations/tools";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { useSearchState } from "@/lib/search-params";
import { retainedRead, retainedReadFailure } from "@/runtime/tanstack-query/retained-read";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

import { useConnectResult } from "./-connect-result";
import {
	connectionIdOf,
	INTEGRATION_LEVELS,
	type IntegrationsSearch,
} from "./-integrations-search";
import type { ConnectionLevelProps } from "./-RepositoryConnection";

const AddRepositoryConnection = lazy(async () => {
	const { AddRepositoryConnection: Level } = await import("./-AddRepositoryConnection");
	return { default: Level };
});
const InstallConnection = lazy(async () => {
	const { InstallConnection: Install } = await import("./-InstallConnection");
	return { default: Install };
});
// It carries the cleanup at the provider, which only an open level shows.
const MissingConnection = lazy(async () => {
	const { MissingConnection: Level } = await import("./-MissingConnection");
	return { default: Level };
});
const RepositoryConnection = lazy(async () => {
	const { RepositoryConnection: Level } = await import("./-RepositoryConnection");
	return { default: Level };
});
/** A tool whose level is not that of a code tool. A tool without one has no row to open. */
const TOOL_LEVELS: Partial<Record<string, ComponentType<ConnectionLevelProps>>> = {
	FIGMA: lazy(async () => {
		const { FigmaConnection: Level } = await import("./-FigmaConnection");
		return { default: Level };
	}),
	SLACK: lazy(async () => {
		const { SlackConnection: Level } = await import("./-SlackConnection");
		return { default: Level };
	}),
	OUTLINE: lazy(async () => {
		const { OutlineConnection: Level } = await import("./-OutlineConnection");
		return { default: Level };
	}),
};

function levelOf(kind: string) {
	return scmSettings(kind) ? RepositoryConnection : TOOL_LEVELS[kind];
}

/** GitHub is installed at GitHub, so adding it is a dialog. A tool that takes a token has steps, in a level. */
const INSTALLED_AT_PROVIDER = "GITHUB";
function installedAtProvider(entry: { kind: string; id: string }) {
	return entry.kind === "add" && entry.id === INSTALLED_AT_PROVIDER;
}

function toolOrder(kind: string) {
	return setupByProvider.get(kind)?.source.order ?? Infinity;
}

/** A code tool offers one more account in an entry of its own. Another tool offers its only one. */
function offersConnect(entries: readonly IntegrationCatalogEntry[]) {
	return entries.some(
		(entry) =>
			scmOffer(entry) !== undefined ||
			(scmSettings(entry.kind) === undefined &&
				entry.nextAction === "CONNECT" &&
				entry.noActionReason === undefined),
	);
}

export interface IntegrationsProps {
	workspaceSlug: string;
	search: IntegrationsSearch;
	draft: ConnectionLevelProps["draft"];
	/** The heading of the page, which takes focus when a retry or a closed level leaves none. */
	headingId: string;
}

/** The connections of the workspace and the level of the one that is open. */
export function Integrations({ workspaceSlug, search, draft, headingId }: IntegrationsProps) {
	const path = { workspaceSlug };
	// Each connection is a row of this read, with its problem, its next step and how far its sync is.
	const connectionsOptions = listConnectionsOptions({ path });
	const connectionsQuery = useQuery({
		...connectionsOptions,
		// The provider's answer says only that one came. This read says what is connected.
		refetchOnMount: search.status === "success" ? "always" : true,
		refetchInterval: ({ state: read }) =>
			syncPollInterval(read.data?.some((row) => row.progress?.activeJob !== undefined) ?? false),
	});
	useQueryReadRefusal(
		connectionsOptions.queryKey,
		connectionsQuery.isError,
		connectionsQuery.error,
	);
	// The catalog says which tools the instance offers and whether one more can be connected.
	const catalogOptions = getIntegrationCatalogOptions({ path });
	const catalogQuery = useQuery(catalogOptions);
	useQueryReadRefusal(catalogOptions.queryKey, catalogQuery.isError, catalogQuery.error);
	// An outage keeps the list and the open level. A refusal withdraws both.
	const connectionsRead = retainedRead(connectionsQuery);
	const catalogRead = retainedRead(catalogQuery);
	const state =
		connectionsRead.state.status === "ready" ? catalogRead.state : connectionsRead.state;
	const failure =
		retainedReadFailure(connectionsRead.state) ?? retainedReadFailure(catalogRead.state);
	const retryRef = useFocusOnLeave(headingId);
	const connections = connectionsRead.data ?? [];
	const catalog = catalogRead.data ?? [];

	const address = parseDetailStack(search.detail, INTEGRATION_LEVELS);
	const install = address.find(installedAtProvider);
	const stack = address.filter((entry) => entry !== install);
	// The draft belongs to the level that asked for the sign-in, for one visit.
	const top = stack.at(-1);
	const topKey = top && `${top.kind}:${top.id}`;
	const [draftLevel, setDraftLevel] = useState(topKey);
	if (draftLevel !== undefined && draftLevel !== topKey) {
		setDraftLevel(undefined);
	}
	const levelDraft = draftLevel === undefined ? null : draft;
	// A refused read withdraws the catalog. The open level still knows its tool, so it stays and
	// says what failed, with its own Retry.
	const topId = top?.kind === "connection" ? connectionIdOf(top.id) : undefined;
	const topKind = connections.find((row) => row.id === topId)?.kind;
	const [opened, setOpened] = useState<{ key: string; kind: string }>();
	if (topKey !== undefined && topKind !== undefined && opened?.key !== topKey) {
		setOpened({ key: topKey, kind: topKind });
	}
	const stackControls = useDetailStack();
	const setSearch = useSearchState();
	const answered = search.tool === undefined ? undefined : toolSource(search.tool).name;
	useConnectResult(
		answered ?? "the tool",
		search,
		connectionsQuery.isFetchedAfterMount
			? connectionsQuery.isSuccess &&
					connections.some(
						(row) => row.id === topId && row.kind === search.tool && row.state === "ACTIVE",
					)
			: undefined,
	);

	const kinds = [...new Set([...catalog, ...connections].map((row) => row.kind))].sort(
		(a, b) => toolOrder(a) - toolOrder(b),
	);
	const tools = kinds.flatMap((kind): WorkspaceConnectionTool[] => {
		const entries = catalog.filter((entry) => entry.kind === kind);
		const setup = setupByProvider.get(kind);
		const words = setup?.add;
		const { name, mark } = toolSource(kind);
		const rows = levelOf(kind)
			? connections
					.filter((connection) => connection.kind === kind)
					.map((connection) => ({
						connection,
						link: <DetailStackLink entry={{ kind: "connection", id: String(connection.id) }} />,
					}))
			: [];
		const add =
			words !== undefined && levelOf(kind) && offersConnect(entries)
				? { ...words, link: <DetailStackLink entry={{ kind: "add", id: kind }} /> }
				: undefined;
		const scope = connectionScope({ kind, scope: entries[0]?.scope });
		return rows.length > 0 || add
			? [{ kind, name, mark, scope, offers: setup?.offers, add, connections: rows }]
			: [];
	});

	const nameOf = (entry: (typeof stack)[number]) => {
		if (entry.kind === "add") {
			return setupByProvider.get(entry.id)?.add?.label ?? "Connect";
		}
		const id = connectionIdOf(entry.id);
		return connections.find((row) => row.id === id)?.displayName ?? "Connection";
	};
	const pathAt = levelPathAt(stack, { pageLabel: PAGE_LABELS.integrations, labelOf: nameOf });

	return (
		<>
			{/* An open level shows the failure itself, so the reader has one Retry. */}
			{failure && stack.length === 0 && (
				<QueryErrorAlert title="Couldn’t load integrations" {...failure} retryRef={retryRef} />
			)}
			{state.status === "loading" && (
				<div className="flex flex-col gap-6">
					<Skeleton className="h-16 w-full" />
					<Skeleton className="h-16 w-full" />
					<Skeleton className="h-16 w-full" />
				</div>
			)}
			{state.status === "ready" && <WorkspaceConnectionList tools={tools} />}
			{state.status === "ready" && (
				<IntegrationApps scope="workspace" key={workspaceSlug} workspaceSlug={workspaceSlug} />
			)}

			{install && (
				<Suspense>
					<InstallConnection
						key={workspaceSlug}
						workspaceSlug={workspaceSlug}
						kind={INSTALLED_AT_PROVIDER}
						title={nameOf(install)}
						returnFocusId={headingId}
						onClose={() => stackControls.close(address.indexOf(install))}
					/>
				</Suspense>
			)}

			<DetailDrawerStack stack={stack} onClose={stackControls.close} removedFocusId={headingId}>
				{(entry, level) => {
					const header = { nested: level.nested, path: pathAt(level) };
					const current = nameOf(entry);
					const connectionId = entry.kind === "connection" ? connectionIdOf(entry.id) : undefined;
					const key = `${entry.kind}:${entry.id}`;
					const kind =
						entry.kind === "add"
							? entry.id
							: (connections.find((row) => row.id === connectionId)?.kind ??
								(opened?.key === key ? opened.kind : undefined));
					if (kind === undefined && state.status !== "ready") {
						return (
							<>
								<LevelHeader {...header} current={current} loading={state.status === "loading"} />
								<DrawerBody>
									{state.status === "error" ? (
										<QueryErrorAlert title="Couldn’t load integrations" {...state} />
									) : (
										<LevelLoading label={`Loading ${current}…`} />
									)}
								</DrawerBody>
							</>
						);
					}
					const scm = scmSettings(kind);
					const Level = kind === undefined ? undefined : levelOf(kind);
					const name = kind === undefined ? current : toolSource(kind).name;
					let body = (
						<MissingConnection
							workspaceSlug={workspaceSlug}
							connectionId={connectionId}
							header={header}
						/>
					);
					if (entry.kind === "add" && scm) {
						body = (
							<AddRepositoryConnection
								key={`${workspaceSlug}/${scm.kind}`}
								workspaceSlug={workspaceSlug}
								kind={scm.kind}
								title={current}
								draft={levelDraft}
								header={header}
								onConnected={(id) => {
									void setSearch((previous) => ({ ...previous, detail: [`connection:${id}`] }), {
										replace: true,
									});
								}}
							/>
						);
					} else if (
						kind !== undefined &&
						Level &&
						(connectionId !== undefined || entry.kind === "add")
					) {
						body = (
							<Level
								key={`${workspaceSlug}/${entry.kind}/${entry.id}`}
								workspaceSlug={workspaceSlug}
								connectionId={connectionId}
								kind={kind}
								name={name}
								search={search}
								header={header}
								draft={levelDraft}
								onConnected={(id) => {
									// An answer that comes after the admin left the level opens nothing.
									void setSearch(
										(previous) => {
											const detail: unknown = previous.detail;
											return Array.isArray(detail) && detail.includes(`add:${entry.id}`)
												? { ...previous, detail: [`connection:${id}`] }
												: previous;
										},
										{ replace: true },
									);
								}}
							/>
						);
					}
					return (
						<Suspense
							fallback={
								<>
									<LevelHeader {...header} current={current} loading />
									<DrawerBody>
										<LevelLoading label={`Loading ${current}…`} />
									</DrawerBody>
								</>
							}
						>
							{body}
						</Suspense>
					);
				}}
			</DetailDrawerStack>
		</>
	);
}
