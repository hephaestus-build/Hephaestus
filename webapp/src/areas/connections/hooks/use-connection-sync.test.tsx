import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, renderHook, waitFor } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import type { ReactNode } from "react";
import { expect, it, vi } from "vitest";

import {
	listConnectionSyncJobsQueryKey,
	listConnectionSyncResourcesQueryKey,
} from "@/api/@tanstack/react-query.gen";
import type { ConnectionSyncStatus, SyncJob, SyncResourceState } from "@/api/types.gen";
import type { Wire } from "@/lib/dates";
import { problemStatusOf } from "@/lib/problem-detail";
import { server } from "@/mocks/server";
import { deferred } from "@/test/async";

import { useConnectionSync } from "./use-connection-sync";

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
					isConnectionLoading: false,
					connectionError: null,
					connectionReads: [],
					resourceNoun: "project",
					resourceNounPlural: "projects",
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
				isConnectionLoading: false,
				connectionError: null,
				connectionReads: [],
				resourceNoun: "collection",
				resourceNounPlural: "collections",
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
		expect(result.current.jobHistoryProps.loading).toBe(true);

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
					name: "Handbook",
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
				isConnectionLoading: false,
				connectionError: null,
				connectionReads: [],
				resourceNoun: "collection",
				resourceNounPlural: "collections",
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
		return {
			rows: [resources.resources.length, jobs.jobs.length],
			outOfDate: [resources.refreshFailure !== undefined, jobs.refreshFailure !== undefined],
			statuses: [problemStatusOf(resources.error), problemStatusOf(jobs.error)],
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
					outOfDate: [kept, kept],
					statuses: [status, status],
				}),
			);
		}
	} finally {
		unmount();
		client.clear();
	}
});
