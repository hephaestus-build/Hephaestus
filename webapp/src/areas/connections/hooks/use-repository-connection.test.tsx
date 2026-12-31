import { QueryClient, QueryClientProvider, type QueryKey } from "@tanstack/react-query";
import { act, renderHook, screen, waitFor } from "@testing-library/react";
import { http, HttpResponse } from "msw";
import type { ReactNode } from "react";
import { assert, describe, expect, it, onTestFinished, vi } from "vitest";
import { retainedReadFailure } from "@/runtime/tanstack-query/retained-read";
import { exampleReference } from "@/stories/integrations/test-data";

import {
	getConnectionSyncStatusQueryKey,
	getGitLabRepositorySelectionQueryKey,
	getIntegrationCatalogQueryKey,
	getRepositoriesToMonitorQueryKey,
	getStoppedGitLabProjectsQueryKey,
	getWorkspaceQueryKey,
	getWorkspaceSetupQueryKey,
	listWorkspacesQueryKey,
} from "@/api/@tanstack/react-query.gen";
import type { ConnectionSyncStatus, IntegrationCatalogEntry, Workspace } from "@/api/types.gen";
import { ToastHost } from "@/components/ui/ToastHost";
import { problemType } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { server } from "@/mocks/server";
import { AuthProvider } from "@/runtime/auth/AuthContext";
import { createReadQueryCache } from "@/runtime/tanstack-query/read-failure";
import { deferred } from "@/test/async";

import { useRepositoryConnection } from "./use-repository-connection";

/** Serves a workspace with one active GitLab connection, a monitored project and a stopped one. */
function serveGitLab() {
	const date = new Date("2026-01-01T00:00:00Z");
	const workspace: Workspace = {
		id: 1,
		hasRoster: true,
		hasScmIdentity: true,
		ownActivitySources: [],
		accountLogin: "team",
		workspaceAddress: "team",
		workspaceSlug: "acme",
		displayName: "Acme",
		status: "ACTIVE",
		practiceReviewEventEnabled: false,
		practiceReviewRequestEnabled: false,
		boardReviewsEnabled: false,
		practicesEnabled: false,
		createdAt: date,
		updatedAt: date,
	};
	const entry: IntegrationCatalogEntry = {
		kind: "GITLAB",
		reference: exampleReference({
			provider: "GITLAB",
			kind: "tool",
			id: "7",
			title: "GitLab",
			host: "code.example.org:8443",
		}),
		scope: { one: "project", many: "projects" },
		displayName: "GitLab",
		severalConnections: true,
		nextAction: "SYNC",
		managedAtProvider: false,
		credentialsStored: true,
		connectionId: 7,
		connectionState: "ACTIVE",
		connectionEtag: '"5"',
	};
	server.use(
		http.get("*/workspaces/acme", () => HttpResponse.json(workspace)),
		http.get("*/workspaces/acme/connections/catalog", () => HttpResponse.json([entry])),
		http.get("*/workspaces/acme/connections/7", () =>
			HttpResponse.json({ id: 7, reference: entry.reference, kind: entry.kind }),
		),
		http.get("*/workspaces/acme/connections/7/sync", () =>
			HttpResponse.json({
				connectionId: 7,
				connectionState: "ACTIVE",
				kind: entry.kind,
				reference: entry.reference,
				health: "HEALTHY",
				resourceCounts: { total: 0, errored: 0, pending: 0, stale: 0 },
				backfillSupported: true,
				freshness: "NEVER",
			} satisfies ConnectionSyncStatus),
		),
		http.get("*/workspaces/acme/connections/7/sync/resources", () => HttpResponse.json([])),
		http.get("*/workspaces/acme/connections/7/sync/jobs", () =>
			HttpResponse.json({ content: [], totalPages: 1 }),
		),
		http.get("*/workspaces/acme/repositories", () => HttpResponse.json(["team/example"])),
		http.get("*/workspaces/acme/repositories/stopped", () =>
			HttpResponse.json([
				{
					repositoryItemId: "9001",
					pathWithNamespace: "team/stopped",
					stopReceipt: "00000000-0000-4000-8000-000000000001",
				},
			]),
		),
		http.get("*/workspaces/acme/repositories/selection", () =>
			HttpResponse.json({ repositorySelection: "ALL" }),
		),
	);
	return { entry, workspace };
}

function mountScm(connectionId?: number) {
	const queryClient = new QueryClient({
		queryCache: createReadQueryCache(),
		defaultOptions: { queries: { retry: false } },
	});
	function Providers({ children }: { children: ReactNode }) {
		return (
			<QueryClientProvider client={queryClient}>
				<AuthProvider>{children}</AuthProvider>
				<ToastHost />
			</QueryClientProvider>
		);
	}
	return {
		queryClient,
		...renderHook(
			(id: number | undefined) => useRepositoryConnection("acme", { connectionId: id }),
			{
				initialProps: connectionId,
				wrapper: Providers,
			},
		),
	};
}

const acme = { path: { workspaceSlug: "acme" } };

it("refreshes the repository list and reports the pending copy after monitoring stops", async () => {
	serveGitLab();
	server.use(
		http.delete("*/workspaces/acme/repositories", () => {
			server.use(http.get("*/workspaces/acme/repositories", () => HttpResponse.json([])));
			return HttpResponse.json(
				{ status: 503, type: problemType("journal-pending") },
				{ status: 503, headers: { "content-type": "application/problem+json" } },
			);
		}),
	);
	const { queryClient, result } = mountScm();
	const invalidate = vi.spyOn(queryClient, "invalidateQueries");
	await waitFor(() =>
		expect(result.current.repositoriesSettingsProps.repositories).toStrictEqual([
			{ nameWithOwner: "team/example" },
		]),
	);

	act(() => result.current.repositoriesSettingsProps.onRemoveRepository("team/example"));

	await screen.findByText("Monitoring stopped. The recovery copy is pending.");
	await waitFor(() =>
		expect(result.current.repositoriesSettingsProps.repositories).toStrictEqual([]),
	);
	// The workspace may have lost its last repository in scope, so Get started reads its setup again.
	expect(invalidate).toHaveBeenCalledWith({ queryKey: getWorkspaceSetupQueryKey(acme) });
});

describe("disconnect", () => {
	it("has Get started read the workspace setup and its provider again after GitLab disconnects", async () => {
		serveGitLab();
		server.use(
			http.delete("*/workspaces/acme/connections/7", () => new HttpResponse(null, { status: 204 })),
		);
		const { queryClient, result } = mountScm();
		const invalidate = vi.spyOn(queryClient, "invalidateQueries");
		await waitFor(() => expect(result.current.disconnectProps).toBeDefined());

		act(() => {
			const props = result.current.disconnectProps;
			props?.onDisconnect(props.target);
		});

		await screen.findByText("GitLab disconnected");
		// Get started names the missing part from the workspace list, so both reads start again.
		expect(invalidate).toHaveBeenCalledWith({ queryKey: getWorkspaceSetupQueryKey(acme) });
		expect(invalidate).toHaveBeenCalledWith({ queryKey: listWorkspacesQueryKey() });
	});

	it("adds no second error when the read after a refusal fails too, and is gone once the connection has ended", async () => {
		const { entry } = serveGitLab();
		server.use(
			http.delete("*/workspaces/acme/connections/7", () =>
				HttpResponse.json({ detail: "The connection changed." }, { status: 412 }),
			),
		);
		const failed = vi.spyOn(toast, "error");
		onTestFinished(() => failed.mockRestore());
		const { result } = mountScm();
		await waitFor(() => expect(result.current.disconnectProps).toBeDefined());
		const confirm = () => {
			const props = result.current.disconnectProps;
			assert(props !== undefined);
			act(() => props.onDisconnect(props.target));
		};

		const reportsOnce = () =>
			expect(failed).toHaveBeenCalledExactlyOnceWith("Couldn’t disconnect GitLab", {
				description: "The connection changed.",
			});

		server.use(
			http.get("*/workspaces/acme/connections/catalog", () =>
				HttpResponse.json({ status: 503 }, { status: 503 }),
			),
		);
		confirm();
		await waitFor(reportsOnce);
		await waitFor(() => expect(result.current.disconnectProps?.pending).toBe(false));
		reportsOnce();

		Object.assign(entry, { connectionState: "DISCONNECTED", nextAction: "RECONNECT" });
		server.use(http.get("*/workspaces/acme/connections/catalog", () => HttpResponse.json([entry])));
		confirm();
		await waitFor(() => expect(result.current.disconnectProps).toBeUndefined());
		expect(result.current.reconnectsWithToken).toBe(true);
	});

	it.each([
		{ kind: "GITLAB", managedAtProvider: false },
		{ kind: "GITHUB", managedAtProvider: true },
	] as const)(
		"offers no way to reconnect a $kind connection that this instance has not enabled",
		async ({ kind, managedAtProvider }) => {
			const { entry } = serveGitLab();
			Object.assign(entry, {
				kind,
				reference: exampleReference({ provider: kind, kind: "tool", id: "7", title: kind }),
				managedAtProvider,
				connectionState: "DISCONNECTED",
				nextAction: "NONE",
				noActionReason: "NOT_ENABLED",
			});
			const { result } = mountScm();
			await waitFor(() => expect(result.current.kind).toBe(kind));
			expect(result.current.reconnectsWithToken).toBe(false);
			expect(result.current.gitHubReconnectProps?.onReconnect).toBeUndefined();
		},
	);
});

describe("token replacement", () => {
	it("shows the expiry of the new token when the first answer about the old one is still open", async () => {
		serveGitLab();
		const asked = deferred();
		const first = deferred();
		server.use(
			http.get(
				"*/workspaces/acme/connections/7",
				async () => {
					asked.resolve();
					await first.promise;
					return HttpResponse.json({
						id: 7,
						kind: "GITLAB",
						reference: exampleReference({
							provider: "GITLAB",
							kind: "tool",
							id: "7",
							title: "GitLab",
						}),
						tokenExpiresAt: "2026-12-05",
					});
				},
				{ once: true },
			),
			http.get("*/workspaces/acme/connections/7", () =>
				HttpResponse.json({
					id: 7,
					kind: "GITLAB",
					reference: exampleReference({
						provider: "GITLAB",
						kind: "tool",
						id: "7",
						title: "GitLab",
					}),
					tokenExpiresAt: "2031-01-02",
				}),
			),
			http.put(
				"*/workspaces/acme/connections/7/token",
				() => new HttpResponse(null, { status: 204 }),
			),
		);
		const { result } = mountScm();
		try {
			await asked.promise;
			act(() => {
				void result.current.tokenSettingsProps.onSave("new-token");
			});
			await waitFor(() =>
				expect(result.current.tokenSettingsProps.tokenExpiresAt).toStrictEqual(
					new Date("2031-01-02"),
				),
			);
		} finally {
			first.resolve();
		}
	});

	it("does not bring back a connection that was refused while the replacement was open", async () => {
		serveGitLab();
		const answer = deferred();
		let refusals = 0;
		server.use(
			http.put("*/workspaces/acme/connections/7/token", async () => {
				await answer.promise;
				return new HttpResponse(null, { status: 204 });
			}),
		);
		const { queryClient, result } = mountScm();
		await waitFor(() => expect(result.current.hasConnection).toBe(true));
		let saved = Promise.resolve(false);
		act(() => {
			saved = result.current.tokenSettingsProps.onSave("new-token");
		});
		try {
			await waitFor(() => expect(result.current.tokenSettingsProps.pending).toBe(true));
			server.use(
				http.get("*/workspaces/acme/connections/catalog", () => {
					refusals += 1;
					return HttpResponse.json({ status: 403 }, { status: 403 });
				}),
			);
			await act(async () =>
				queryClient.invalidateQueries({ queryKey: getIntegrationCatalogQueryKey(acme) }),
			);
			await waitFor(() => expect(result.current.hasConnection).toBe(false));
		} finally {
			answer.resolve();
		}
		const refusalsBefore = refusals;
		await act(async () => {
			await saved;
		});
		expect(refusals).toBe(refusalsBefore);
		expect(result.current.hasConnection).toBe(false);
	});
});

type Shown = (scm: ReturnType<typeof useRepositoryConnection>) => { kept: boolean; error: unknown };

const connectionShown: Shown = ({ hasConnection, syncStatusHeaderProps }) => ({
	kept: hasConnection,
	error:
		syncStatusHeaderProps.state.status === "error" ? syncStatusHeaderProps.state.error : undefined,
});

it.each([403, 503])(
	"offers no reconnect from the connection list when the first read of the workspace fails with %s",
	async (status) => {
		const { entry } = serveGitLab();
		Object.assign(entry, { connectionState: "DISCONNECTED", nextAction: "RECONNECT" });
		server.use(http.get("*/workspaces/acme", () => HttpResponse.json({ status }, { status })));
		const { queryClient, result } = mountScm();
		await waitFor(() =>
			expect(queryClient.getQueryData(getIntegrationCatalogQueryKey(acme))).toHaveLength(1),
		);
		await waitFor(() =>
			expect(connectionShown(result.current).error).toHaveProperty("status", status),
		);
		expect(result.current.kind).toBeUndefined();
		expect(result.current.reconnectsWithToken).toBe(false);
	},
);

it.each<{ read: string; path: string; queryKey: QueryKey; shown: Shown }>([
	{ read: "workspace", path: "", queryKey: getWorkspaceQueryKey(acme), shown: connectionShown },
	{
		read: "connection",
		path: "/connections/catalog",
		queryKey: getIntegrationCatalogQueryKey(acme),
		shown: connectionShown,
	},
	{
		read: "monitored repositories",
		path: "/repositories",
		queryKey: getRepositoriesToMonitorQueryKey({ ...acme, query: { connectionId: 7 } }),
		shown: ({ repositoriesSettingsProps: props }) => ({
			kept: props.repositories.length > 0,
			error: retainedReadFailure(props.state)?.error,
		}),
	},
	{
		read: "stopped projects",
		path: "/repositories/stopped",
		queryKey: getStoppedGitLabProjectsQueryKey({ ...acme, query: { connectionId: 7 } }),
		shown: ({ stoppedProjectsProps: props }) => ({
			kept: props.projects.length > 0,
			error: retainedReadFailure(props.state)?.error,
		}),
	},
	{
		read: "project choice",
		path: "/repositories/selection",
		queryKey: getGitLabRepositorySelectionQueryKey({ ...acme, query: { connectionId: 7 } }),
		shown: ({ projectSelectionProps: props }) => ({
			kept: props.selection !== undefined,
			error: retainedReadFailure(props.state)?.error,
		}),
	},
])(
	"keeps the $read through an outage, and withdraws it for good on a refusal",
	async ({ path, queryKey, shown }) => {
		serveGitLab();
		const { queryClient, result } = mountScm();
		await waitFor(() =>
			expect(shown(result.current)).toStrictEqual({ kept: true, error: undefined }),
		);
		for (const { status, kept } of [
			{ status: 503, kept: true },
			{ status: 403, kept: false },
			{ status: 503, kept: false },
		]) {
			server.use(
				http.get(`*/workspaces/acme${path}`, () => HttpResponse.json({ status }, { status })),
			);
			await act(async () => queryClient.invalidateQueries({ queryKey }));
			await waitFor(() => {
				const { error, ...now } = shown(result.current);
				expect(error).toHaveProperty("status", status);
				expect(now).toStrictEqual({ kept });
			});
		}
	},
);

function otherGitLab(entry: IntegrationCatalogEntry): IntegrationCatalogEntry {
	return {
		...entry,
		connectionId: 8,
		reference: exampleReference({
			provider: "GITLAB",
			kind: "tool",
			id: "8",
			host: "other.example.org",
			title: "GitLab",
		}),
	};
}

it.each([undefined, 99])(
	"does not use a neighboring source for selection %s",
	async (connectionId) => {
		const { entry } = serveGitLab();
		server.use(
			http.get("*/workspaces/acme/connections/catalog", () =>
				HttpResponse.json([entry, otherGitLab(entry)]),
			),
		);
		const { result } = mountScm(connectionId);
		await waitFor(() => expect(result.current.selectionMissing).toBe(true));
		expect(result.current.hasConnection).toBe(false);
		expect(result.current.disconnectProps).toBeUndefined();
		expect(result.current.installationUrl).toBeUndefined();
		await expect(
			result.current.repositoriesSettingsProps.onAddRepository("team/example"),
		).resolves.toBe(false);
		await expect(result.current.projectSelectionProps.onSelectionChange("SELECTED")).resolves.toBe(
			false,
		);
		await expect(result.current.tokenSettingsProps.onSave("replacement")).resolves.toBe(false);
	},
);

it("uses the chosen connection when another account comes first", async () => {
	const { entry } = serveGitLab();
	server.use(
		http.get("*/workspaces/acme/connections/catalog", () =>
			HttpResponse.json([{ ...otherGitLab(entry), connectionState: "DISCONNECTED" }, entry]),
		),
	);
	const { result } = mountScm(7);
	await waitFor(() => expect(result.current.disconnectProps?.target.connectionId).toBe(7));
	expect(result.current.entry?.reference).toStrictEqual(entry.reference);
	expect(result.current.scope.one).toBe("project");
});

it.each([
	["https://github.com/settings/installations/12", "https://github.com/settings/installations/12"],
	[
		"https://code.example.org:8443/settings/installations/12",
		"https://code.example.org:8443/settings/installations/12",
	],
	[undefined, undefined],
	["javascript:alert(1)", undefined],
])("offers a GitHub App destination only when supplied and usable (%s)", async (url, expected) => {
	const { entry } = serveGitLab();
	Object.assign(entry, {
		kind: "GITHUB",
		displayName: "GitHub",
		managedAtProvider: true,
		reference: exampleReference({
			provider: "GITHUB",
			kind: "tool",
			id: "7",
			title: "GitHub",
			url,
		}),
	});
	server.use(
		http.get("*/workspaces/acme/connections/7/repositories", () =>
			HttpResponse.json({ chosenInGitHub: true, repositories: [] }),
		),
	);
	const { result } = mountScm(7);
	await waitFor(() => expect(result.current.hasConnection).toBe(true));
	expect(result.current.installationUrl).toBe(expected);
});

it("refreshes only the synced account’s monitored and stopped projects", async () => {
	serveGitLab();
	const { result, queryClient } = mountScm(7);
	const other = { ...acme, query: { connectionId: 8 } };
	const otherProjects = getRepositoriesToMonitorQueryKey(other);
	const otherStopped = getStoppedGitLabProjectsQueryKey(other);
	queryClient.setQueryData(otherProjects, ["another/team"]);
	queryClient.setQueryData(otherStopped, []);
	await waitFor(() => {
		expect(result.current.syncStatusHeaderProps.status).toBeDefined();
		expect(result.current.stoppedProjectsProps.projects).toHaveLength(1);
		expect(result.current.repositoriesSettingsProps.repositories).toHaveLength(1);
	});
	const { status } = result.current.syncStatusHeaderProps;
	assert(status !== undefined);
	server.use(
		http.get("*/workspaces/acme/repositories", () => HttpResponse.json(["team/new"])),
		http.get("*/workspaces/acme/repositories/stopped", () => HttpResponse.json([])),
	);
	act(() => {
		queryClient.setQueryData(
			getConnectionSyncStatusQueryKey({ path: { workspaceSlug: "acme", connectionId: 7 } }),
			{
				...status,
				lastJob: {
					id: 12,
					status: "SUCCEEDED",
					trigger: "SCHEDULED",
					type: "RECONCILIATION",
					createdAt: new Date("2026-01-02T00:00:00Z"),
					cancelRequested: false,
				},
			} satisfies ConnectionSyncStatus,
		);
	});
	await waitFor(() => {
		expect(result.current.repositoriesSettingsProps.repositories).toStrictEqual([
			{ nameWithOwner: "team/new" },
		]);
		expect(result.current.stoppedProjectsProps.projects).toStrictEqual([]);
	});
	expect(queryClient.getQueryState(otherProjects)?.isInvalidated).toBe(false);
	expect(queryClient.getQueryState(otherStopped)?.isInvalidated).toBe(false);
});

function requestedConnection(request: Request) {
	return new URL(request.url).searchParams.get("connectionId") ?? "missing";
}

it("keeps a pending project choice and its late answer with the chosen GitLab account", async () => {
	const { entry } = serveGitLab();
	const other = otherGitLab(entry);
	const answer = deferred();
	const writes: string[] = [];
	server.use(
		http.get("*/workspaces/acme/connections/catalog", () => HttpResponse.json([other, entry])),
		http.get("*/workspaces/acme/connections/8", () =>
			HttpResponse.json({ id: 8, reference: other.reference, kind: other.kind }),
		),
		http.get("*/workspaces/acme/connections/8/sync", () =>
			HttpResponse.json({ status: 503 }, { status: 503 }),
		),
		http.get("*/workspaces/acme/connections/8/sync/resources", () => HttpResponse.json([])),
		http.get("*/workspaces/acme/connections/8/sync/jobs", () =>
			HttpResponse.json({ content: [], totalPages: 0 }),
		),
		http.get("*/workspaces/acme/repositories", ({ request }) =>
			HttpResponse.json([`team/${requestedConnection(request)}`]),
		),
		http.get("*/workspaces/acme/repositories/stopped", ({ request }) =>
			HttpResponse.json([
				{
					repositoryItemId: "9001",
					pathWithNamespace: `stopped/${requestedConnection(request)}`,
					stopReceipt: `00000000-0000-4000-8000-00000000000${requestedConnection(request)}`,
				},
			]),
		),
		http.patch("*/workspaces/acme/repositories/selection", async ({ request }) => {
			writes.push(requestedConnection(request));
			await answer.promise;
			return HttpResponse.json({ repositorySelection: "SELECTED" });
		}),
	);
	const { result, rerender, queryClient } = mountScm(7);
	const checkAccount = (id: number) => {
		expect(result.current.repositoriesSettingsProps.repositories).toStrictEqual([
			{ nameWithOwner: `team/${id}` },
		]);
		expect(result.current.stoppedProjectsProps.projects[0]?.pathWithNamespace).toBe(
			`stopped/${id}`,
		);
		expect(result.current.projectSelectionProps.selection).toBe("ALL");
	};
	await waitFor(() => checkAccount(7));
	const previousStop = result.current.stoppedProjectsProps.projects[0];
	assert(previousStop !== undefined);
	let saving: Promise<boolean> | undefined;
	try {
		act(() => {
			saving = result.current.projectSelectionProps.onSelectionChange("SELECTED");
		});
		await waitFor(() => expect(writes).toStrictEqual(["7"]));
		expect(result.current.projectSelectionProps.saveState.status).toBe("pending");
		rerender(8);
		expect(result.current.projectSelectionProps.saveState.status).toBe("idle");
		await waitFor(() => checkAccount(8));
		await expect(result.current.stoppedProjectsProps.onRemove(previousStop)).rejects.toThrow(
			"no longer listed",
		);
	} finally {
		answer.resolve();
	}
	await act(async () => {
		await saving;
	});
	checkAccount(8);
	expect(
		queryClient.getQueryData(
			getGitLabRepositorySelectionQueryKey({ ...acme, query: { connectionId: 7 } }),
		),
	).toStrictEqual({ repositorySelection: "SELECTED" });
});
