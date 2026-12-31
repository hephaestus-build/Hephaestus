import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, renderHook, waitFor } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import type { ReactNode } from "react";
import { expect, it, onTestFinished, vi } from "vitest";
import { exampleReference, exampleWireReference } from "@/stories/integrations/test-data";

import {
	listConnectionSyncJobsQueryKey,
	listConnectionSyncResourcesQueryKey,
} from "@/api/@tanstack/react-query.gen";
import type {
	ConnectionSyncStatus,
	IntegrationCatalogEntry,
	SyncJob,
	SyncResourceState,
} from "@/api/types.gen";
import type { Wire } from "@/lib/dates";
import { problemStatusOf } from "@/lib/problem-detail";
import { server } from "@/mocks/server";
import { retainedReadFailure } from "@/runtime/tanstack-query/retained-read";
import { deferred } from "@/test/async";

import { useConnectionSync } from "./use-connection-sync";
import { useWorkspaceFailedEvents } from "./use-failed-events";
import { useFailedEventsCheck } from "./use-failed-events-check";
import { useOutlineIntegration } from "./use-outline-integration";
import { useRepositoryConnection } from "./use-repository-connection";
import { useSlackIntegration } from "./use-slack-integration";

const toasts = vi.hoisted(() => ({ info: vi.fn<(message: string) => void>() }));
vi.mock("@/lib/toast", () => ({
	toast: { info: toasts.info, success: vi.fn(), error: vi.fn() },
}));

const stoppingBackfill = {
	id: 7,
	createdAt: "2026-09-01T00:00:00Z",
	status: "RUNNING",
	type: "BACKFILL",
	trigger: "MANUAL",
	cancelRequested: true,
} satisfies Wire<SyncJob>;

it.each([
	{ returned: stoppingBackfill, message: "Still stopping; no new backfill started" },
	{
		returned: { ...stoppingBackfill, id: 8, status: "PENDING", cancelRequested: false },
		message: "Backfill queued",
	},
	{
		returned: { ...stoppingBackfill, id: 9, cancelRequested: false },
		message: "Backfill in progress",
	},
	{ returned: { ...stoppingBackfill, status: "CANCELLED" }, message: "Backfill canceled" },
] satisfies { returned: Wire<SyncJob>; message: string }[])(
	"retries a stopping backfill as a backfill and reports the returned job: $message",
	async ({ returned, message }) => {
		toasts.info.mockClear();
		const sent: unknown[] = [];
		server.use(
			http.get("*/workspaces/acme/connections/:connectionId/sync", () =>
				HttpResponse.json({
					connectionId: 1,
					connectionState: "ACTIVE",
					kind: "GITLAB",
					reference: exampleWireReference({
						provider: "GITLAB",
						kind: "tool",
						id: "1",
						title: "GitLab",
					}),
					health: "HEALTHY",
					resourceCounts: { total: 1, errored: 0, pending: 0, stale: 0 },
					backfillSupported: true,
					freshness: "NEVER",
					activeJob: stoppingBackfill,
				} satisfies Wire<ConnectionSyncStatus>),
			),
			http.get("*/workspaces/acme/connections/:connectionId/sync/resources", () =>
				HttpResponse.json([]),
			),
			http.get("*/workspaces/acme/connections/:connectionId/sync/jobs", () =>
				HttpResponse.json({ content: [], totalPages: 1 }),
			),
			http.post("*/workspaces/acme/connections/:connectionId/sync/jobs", async ({ request }) => {
				sent.push(await request.json());
				return HttpResponse.json(returned);
			}),
		);
		const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
		const { result, unmount } = renderHook(
			() =>
				useConnectionSync({
					workspaceSlug: "acme",
					connectionId: 1,
					isConnectionActive: true,
					nextAction: "SYNC",
					connectionReads: [],
					entry: {
						kind: "GITLAB",
						connectionId: 1,
						reference: exampleReference({
							provider: "GITLAB",
							kind: "tool",
							id: "1",
							title: "GitLab",
						}),
						scope: { one: "project", many: "projects" },
					},
					expectedClassKeys: ["issues"],
				}),
			{
				wrapper: ({ children }: { children: ReactNode }) => (
					<QueryClientProvider client={client}>{children}</QueryClientProvider>
				),
			},
		);
		try {
			await waitFor(() =>
				expect(result.current.syncStatusHeaderProps.status?.activeJob?.cancelRequested).toBe(true),
			);
			act(() => result.current.syncStatusHeaderProps.onBackfill?.());
			await waitFor(() => expect(toasts.info).toHaveBeenCalledWith(message));
			expect(sent).toStrictEqual([{ type: "BACKFILL" }]);
		} finally {
			unmount();
			client.clear();
		}
	},
);

function installSyncHandlers(requests: string[], replacement: Promise<void>) {
	server.use(
		http.get("*/workspaces/acme/connections/:connectionId/sync", ({ params }) =>
			HttpResponse.json({
				connectionId: Number(params.connectionId),
				connectionState: "ACTIVE",
				kind: "OUTLINE",
				reference: exampleWireReference({
					provider: "OUTLINE",
					kind: "tool",
					id: String(params.connectionId),
					title: "Outline",
				}),
				health: "HEALTHY",
				resourceCounts: { total: 1, errored: 0, pending: 0, stale: 0 },
				backfillSupported: false,
				freshness: "NEVER",
			} satisfies Wire<ConnectionSyncStatus>),
		),
		http.get("*/workspaces/acme/connections/:connectionId/sync/resources", () =>
			HttpResponse.json([]),
		),
		http.get(
			"*/workspaces/acme/connections/:connectionId/sync/jobs",
			async ({ params, request }) => {
				const page = new URL(request.url).searchParams.get("page");
				requests.push(`${String(params.connectionId)}:${String(page)}`);
				if (params.connectionId === "2") {
					await replacement;
				}
				return HttpResponse.json({
					content: [
						{
							id: Number(params.connectionId) * 10 + Number(page),
							createdAt: "2026-09-01T00:00:00Z",
							status: "SUCCEEDED",
							type: "RECONCILIATION",
							trigger: "MANUAL",
							cancelRequested: false,
						} satisfies Wire<SyncJob>,
					],
					totalPages: params.connectionId === "1" ? 3 : 1,
				});
			},
		),
	);
}

it("starts replacement connections on the first page without showing the old connection's jobs", async () => {
	const replacement = deferred();
	const requests: string[] = [];
	installSyncHandlers(requests, replacement.promise);
	const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
	const initialProps: { connectionId: number | undefined } = { connectionId: 1 };
	const { result, rerender, unmount } = renderHook(
		({ connectionId }: { connectionId: number | undefined }) =>
			useConnectionSync({
				workspaceSlug: "acme",
				connectionId,
				isConnectionActive: connectionId !== undefined,
				nextAction: "SYNC",
				connectionReads: [],
				entry: syncEntry(connectionId),
				expectedClassKeys: ["documents"],
			}),
		{
			initialProps,
			wrapper: ({ children }: { children: ReactNode }) => (
				<QueryClientProvider client={client}>{children}</QueryClientProvider>
			),
		},
	);
	try {
		await waitFor(() => expect(result.current.jobHistoryProps.jobs[0]?.id).toBe(10));
		act(() => result.current.jobHistoryProps.onPageChange(2));
		await waitFor(() => expect(result.current.jobHistoryProps.jobs[0]?.id).toBe(12));

		rerender({ connectionId: undefined });
		rerender({ connectionId: 2 });
		await waitFor(() => expect(requests).toContain("2:0"));
		expect(requests).not.toContain("2:2");
		expect(result.current.jobHistoryProps.page).toBe(0);
		expect(result.current.jobHistoryProps.jobs).toStrictEqual([]);
		expect(result.current.jobHistoryProps.state.status).toBe("loading");

		replacement.resolve();
		await waitFor(() => expect(result.current.jobHistoryProps.jobs[0]?.id).toBe(20));
	} finally {
		replacement.resolve();
		unmount();
		client.clear();
	}
});

it("keeps the resources and jobs through an outage, and withdraws them for good on a refusal", async () => {
	installSyncHandlers([], Promise.resolve());
	server.use(
		http.get("*/workspaces/acme/connections/1/sync/resources", () =>
			HttpResponse.json([
				{
					id: 1,
					externalId: "handbook",
					reference: exampleWireReference({
						provider: "OUTLINE",
						kind: "docs.collection",
						id: "handbook",
						title: "Handbook",
					}),
					type: "COLLECTION",
					counts: [],
					state: "SYNCED",
					freshness: "FRESH",
				},
			] satisfies Wire<SyncResourceState>[]),
		),
	);
	const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
	const { result, unmount } = renderHook(
		() =>
			useConnectionSync({
				workspaceSlug: "acme",
				connectionId: 1,
				isConnectionActive: true,
				nextAction: "SYNC",
				connectionReads: [],
				entry: {
					connectionId: 1,
					kind: "OUTLINE",
					reference: exampleReference({
						provider: "OUTLINE",
						kind: "tool",
						id: "1",
						title: "Outline",
					}),
					scope: { one: "collection", many: "collections" },
				},
				expectedClassKeys: ["documents"],
			}),
		{
			wrapper: ({ children }: { children: ReactNode }) => (
				<QueryClientProvider client={client}>{children}</QueryClientProvider>
			),
		},
	);
	const shown = () => {
		const { syncResourcesProps: resources, jobHistoryProps: jobs } = result.current;
		const states = [resources.state, jobs.state];
		return {
			rows: [resources.resources.length, jobs.jobs.length],
			retained: states.map((state) => state.status === "ready"),
			statuses: states.map((state) => problemStatusOf(retainedReadFailure(state)?.error)),
		};
	};
	const path = { workspaceSlug: "acme", connectionId: 1 };
	try {
		await waitFor(() => expect(shown().rows).toStrictEqual([1, 1]));
		for (const { status, rows, kept } of [
			{ status: 503, rows: 1, kept: true },
			{ status: 403, rows: 0, kept: false },
			{ status: 503, rows: 0, kept: false },
		]) {
			const fail = () => HttpResponse.json({ status }, { status });
			server.use(
				http.get("*/workspaces/acme/connections/1/sync/resources", fail),
				http.get("*/workspaces/acme/connections/1/sync/jobs", fail),
			);
			await act(async () => {
				await Promise.all([
					client.invalidateQueries({ queryKey: listConnectionSyncResourcesQueryKey({ path }) }),
					client.invalidateQueries({ queryKey: listConnectionSyncJobsQueryKey({ path }) }),
				]);
			});
			await waitFor(() =>
				expect(shown()).toStrictEqual({
					rows: [rows, rows],
					retained: [kept, kept],
					statuses: [status, status],
				}),
			);
		}
	} finally {
		unmount();
		client.clear();
	}
});

const STATUS = "/connections/7/sync";
const SYNC_LISTS = ["/connections/7/sync/resources", "/connections/7/sync/jobs"];
/** A level that lists what the connection reads itself has no list of synced resources. */
const OWN_LIST = SYNC_LISTS.filter((path) => !path.endsWith("/sync/resources"));
const CATALOG = "/connections/catalog";

/** One workspace with one connection. `reads` holds each read below the workspace, in order. */
function serveIntegrationPage(kind: "GITLAB" | "SLACK" | "OUTLINE") {
	const page = {
		activeJob: undefined as Wire<SyncJob> | undefined,
		lastJob: undefined as Wire<SyncJob> | undefined,
		reads: [] as string[],
		/** What the answer to a status read waits for. */
		statusGate: Promise.resolve(),
	};
	const reference = exampleWireReference({
		kind: "tool",
		provider: kind,
		id: "7",
		title: kind,
	});
	const connection = { id: 7, reference, kind, state: "ACTIVE", displayName: kind };
	const answers: Record<string, () => unknown> = {
		"": () => ({ workspaceSlug: "acme" }),
		"/connections": () => [connection],
		"/connections/7": () => connection,
		[CATALOG]: () => [
			{
				kind,
				reference: exampleReference({ kind: "tool", provider: kind, id: "7", title: kind }),
				displayName: kind,
				severalConnections: kind === "GITLAB",
				nextAction: "SYNC",
				managedAtProvider: false,
				credentialsStored: true,
				connectionId: 7,
				connectionState: "ACTIVE",
			} satisfies IntegrationCatalogEntry,
		],
		"/connections/7/token": () => ({ accepted: true }),
		"/connections/7/channels": () => ({ channels: [] }),
		"/connections/7/opt-outs": () => [],
		// No sync reads a paused collection, so it must not keep the page at 5 seconds.
		"/connections/7/collections": () => ({
			collections: [
				{
					collectionId: "1",
					nativeId: "handbook",
					name: "Handbook",
					state: "paused",
					version: "1",
					can: ["resume", "end"],
				},
			],
		}),
		[STATUS]: () =>
			({
				connectionId: 7,
				connectionState: "ACTIVE",
				kind,
				reference,
				health: "HEALTHY",
				resourceCounts: { total: 0, errored: 0, pending: 0, stale: 0 },
				backfillSupported: true,
				freshness: "NEVER",
				activeJob: page.activeJob,
				lastJob: page.lastJob,
			}) satisfies Wire<ConnectionSyncStatus>,
		"/connections/7/sync/jobs": () => ({ content: [], totalPages: 1 }),
		"/failed-events": () => ({ content: [] }),
		"/repositories/selection": () => ({ repositorySelection: "ALL" }),
		"/slack/scopes": () => ({ missingScopes: [] }),
	};
	server.use(
		http.get(/\/workspaces\/acme(?:\/|$)/u, async ({ request }) => {
			const { pathname, searchParams } = new URL(request.url);
			const path = pathname.slice(pathname.indexOf("/acme") + "/acme".length);
			page.reads.push(
				path === "/failed-events" ? `${path}?size=${searchParams.get("size") ?? ""}` : path,
			);
			if (path === STATUS) {
				await page.statusGate;
			}
			return HttpResponse.json(answers[path]?.() ?? []);
		}),
	);
	return page;
}

const later = async (ms: number) => act(async () => vi.advanceTimersByTimeAsync(ms));

/** Mounts what a page of the section reads, on fake timers, and waits for its first reads. */
async function openPage<T>(usePage: () => T) {
	vi.useFakeTimers();
	const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
	const { result, unmount } = renderHook(usePage, {
		wrapper: ({ children }: { children: ReactNode }) => (
			<QueryClientProvider client={client}>{children}</QueryClientProvider>
		),
	});
	onTestFinished(() => {
		unmount();
		client.clear();
		vi.useRealTimers();
	});
	await later(500);
	return result;
}

const once = (paths: readonly string[]) => new Map(paths.map((path) => [path, 1]));

const FAILED_EVENTS = ["/failed-events?size=1", "/failed-events?size=50"];

// The section's layout route reads the catalog and the workspace every minute, so these pages read them
// only when a sync ends. The route test of the failed events covers the layout.
it.each([
	{
		kind: "GITLAB",
		usePage: useRepositoryConnection,
		syncing: [...SYNC_LISTS, "/repositories", "/repositories/stopped"],
		idle: ["/connections/7"],
		layout: ["", CATALOG],
	},
	{
		kind: "SLACK",
		usePage: useSlackIntegration,
		syncing: [...OWN_LIST, "/connections/7/channels"],
		idle: ["/slack/scopes", "/connections/7/opt-outs"],
		layout: [CATALOG],
	},
	{
		kind: "OUTLINE",
		usePage: useOutlineIntegration,
		syncing: [...OWN_LIST, "/connections/7/collections"],
		idle: ["/connections", "/connections/7/token"],
		layout: [CATALOG],
	},
] as const)(
	"reads the $kind page once a minute, once per 5 seconds during a sync, and again when the sync ends",
	async ({ kind, usePage, syncing, idle, layout }) => {
		const page = serveIntegrationPage(kind);
		const result = await openPage(() => {
			useFailedEventsCheck("acme");
			useWorkspaceFailedEvents("acme");
			return usePage("acme").syncStatusHeaderProps.status?.activeJob?.id;
		});
		const counted = () =>
			new Map(page.reads.map((path) => [path, page.reads.filter((read) => read === path).length]));

		// Somebody else starts a sync.
		page.activeJob = { ...stoppingBackfill, cancelRequested: false };
		page.reads = [];
		await later(59_000);
		expect(page.reads).toStrictEqual([]);
		expect(result.current).toBeUndefined();
		await later(1500);
		expect(counted()).toStrictEqual(once([STATUS, ...syncing, ...idle, ...FAILED_EVENTS]));
		expect(result.current).toBe(stoppingBackfill.id);

		page.reads = [];
		await later(3500);
		expect(page.reads).toStrictEqual([]);
		await later(1500);
		expect(counted()).toStrictEqual(once([STATUS, ...syncing]));

		page.activeJob = undefined;
		page.lastJob = { ...stoppingBackfill, status: "SUCCEEDED" };
		await later(3500);
		page.reads = [];
		await later(1500);
		expect(result.current).toBeUndefined();
		const readsAfterEnd = page.reads.slice(page.reads.lastIndexOf(STATUS) + 1);
		expect(readsAfterEnd).toStrictEqual(
			expect.arrayContaining([
				...syncing,
				...layout,
				...FAILED_EVENTS,
				...idle.filter((path) => path !== "/connections/7"),
			]),
		);

		page.reads = [];
		await later(40_000);
		expect(page.reads).toStrictEqual([]);
	},
);

it.each([
	{ before: "no sync", lastJob: undefined },
	{ before: "an earlier sync", lastJob: { ...stoppingBackfill, id: 3, status: "SUCCEEDED" } },
] satisfies { before: string; lastJob: Wire<SyncJob> | undefined }[])(
	"reads the results again after a sync that started and ended between two reads, after $before",
	async ({ lastJob }) => {
		const page = serveIntegrationPage("GITLAB");
		page.lastJob = lastJob;
		await openPage(() => useRepositoryConnection("acme"));
		const statusAnswer = deferred();
		page.statusGate = statusAnswer.promise;

		// The lists of this minute are read before the sync ends, and the status says so only afterwards.
		await later(60_000);
		page.reads = [];
		page.lastJob = { ...stoppingBackfill, id: 8, status: "FAILED" };
		statusAnswer.resolve();
		await later(500);

		expect(new Set(page.reads)).toStrictEqual(
			new Set([...SYNC_LISTS, "/repositories", "/repositories/stopped", "", CATALOG]),
		);
	},
);

function syncEntry(connectionId: number | undefined) {
	return connectionId === undefined
		? undefined
		: {
				connectionId,
				kind: "OUTLINE",
				reference: exampleReference({
					provider: "OUTLINE",
					kind: "tool",
					id: String(connectionId),
					title: "Outline",
				}),
				scope: { one: "collection", many: "collections" },
			};
}
