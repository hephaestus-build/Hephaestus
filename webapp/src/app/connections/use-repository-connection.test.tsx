import { QueryClient, QueryClientProvider, type QueryKey } from "@tanstack/react-query";
import { act, renderHook, screen, waitFor } from "@testing-library/react";
import { http, HttpResponse } from "msw";
import type { ReactNode } from "react";
import { assert, beforeEach, describe, expect, it, onTestFinished, vi } from "vitest";
import { installSession } from "@/app/access/install-session";
import { retainedReadFailure } from "@/runtime/tanstack-query/retained-read";
import { exampleReference } from "@/stories/integrations/test-data";

import type {
	ConnectionProject,
	ConnectionSyncStatus,
	IntegrationCatalogEntry,
	Workspace,
} from "@/api/types.gen";
import { ToastHost } from "@/components/ui/ToastHost";
import { toast } from "@/lib/toast";
import { server } from "@/mocks/server";
import { connectionCatalog } from "@/modules/context/connections/connection-cache";
import { connectionProjectsKey } from "@/modules/context/integrations/gitlab/connections/use-connection-projects";
import { workspaceSetup } from "@/modules/context/queries/setup/setup-cache";
import { syncStatusRead } from "@/modules/context/sync/sync-cache";
import { AuthProvider } from "@/runtime/auth/AuthContext";
import { createReadQueryCache } from "@/runtime/tanstack-query/read-failure";
import { deferred } from "@/test/async";

import { PAGE_WORKSPACE_KEY, usePageWorkspace } from "@/test/page-workspace";

import { useRepositoryConnection } from "./use-repository-connection";

installSession();

const PROJECT: ConnectionProject = {
	nativeId: "31",
	path: "team/example",
	group: "team",
	state: "reading",
	acting: true,
	alsoReadBy: [],
	can: ["pause"],
	version: "4",
};

/** Serves a workspace with one active GitLab connection that reads one project. */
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
		http.get("*/workspaces/acme/connections/7/sync/jobs", () =>
			HttpResponse.json({ content: [], totalPages: 1 }),
		),
		http.get("*/workspaces/acme/connections/7/projects", () =>
			HttpResponse.json({ newProjects: false, projects: [PROJECT] }),
		),
	);
	return { entry, workspace };
}

const refreshWorkspace = vi.fn(async () => undefined);
beforeEach(() => refreshWorkspace.mockClear());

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
			(id: number | undefined) =>
				useRepositoryConnection("acme", {
					connectionId: id,
					workspace: { query: usePageWorkspace("acme"), refresh: refreshWorkspace },
				}),
			{
				initialProps: connectionId,
				wrapper: Providers,
			},
		),
	};
}

const acme = { path: { workspaceSlug: "acme" } };

it("pauses a project, and the setup summary is read again", async () => {
	serveGitLab();
	const sent: unknown[] = [];
	const paused = { ...PROJECT, state: "paused", can: ["resume", "end"] };
	server.use(
		http.patch("*/workspaces/acme/connections/7/projects/31", async ({ request }) => {
			sent.push(await request.json());
			server.use(
				http.get("*/workspaces/acme/connections/7/projects", () =>
					HttpResponse.json({ newProjects: false, projects: [paused] }),
				),
			);
			return HttpResponse.json(paused);
		}),
	);
	const { queryClient, result } = mountScm();
	const invalidate = vi.spyOn(queryClient, "invalidateQueries");
	await waitFor(() => expect(result.current.gitLabProjects?.entries).toHaveLength(1));

	expect(result.current.reviewSetup).toStrictEqual({
		workspaceSlug: "acme",
		connectionId: 7,
		source: "GitLab",
		reviewsEnabled: false,
		reading: "ready",
	});
	act(() => result.current.gitLabProjects?.onPause(PROJECT));

	await screen.findByText("Project paused");
	await waitFor(() =>
		expect(result.current.gitLabProjects?.entries[0]?.can).toStrictEqual(["resume", "end"]),
	);
	expect(result.current.reviewSetup?.reading).toBe("unavailable");
	expect(sent).toStrictEqual([{ paused: true }]);
	expect(invalidate).toHaveBeenCalledWith({
		queryKey: workspaceSetup(acme.path.workspaceSlug).queryKey,
	});
});

it("removes a project with the version that the dialog read", async () => {
	serveGitLab();
	const removals: (string | null)[] = [];
	server.use(
		http.get("*/workspaces/acme/connections/7/projects/31", () =>
			HttpResponse.json({
				project: { ...PROJECT, state: "paused", can: ["resume", "end"], version: "9" },
				ending: { removes: [], keeps: ["Practice reviews stay."] },
			}),
		),
		http.delete("*/workspaces/acme/connections/7/projects/31", ({ request }) => {
			removals.push(new URL(request.url).searchParams.get("version"));
			return new HttpResponse(null, { status: 204 });
		}),
	);
	const { result } = mountScm();
	await waitFor(() => expect(result.current.gitLabProjects?.entries).toHaveLength(1));

	act(() => result.current.gitLabProjects?.onEndingChange(PROJECT));
	await waitFor(() => expect(result.current.gitLabProjects?.ending.status).toBe("ready"));
	act(() => result.current.gitLabProjects?.onEnd(PROJECT));

	await screen.findByText("Project removed");
	expect(removals).toStrictEqual(["9"]);
	expect(result.current.gitLabProjects?.endingId).toBeUndefined();
});

const availablePage = (cursor: string | null) =>
	cursor === "next"
		? { content: [{ nativeId: "33", path: "team/web", group: "team" }] }
		: { content: [{ nativeId: "32", path: "team/api", group: "team" }], nextCursor: "next" };

it("reads every page of GitLab's projects and sends each chosen one with its path", async () => {
	serveGitLab();
	const sent: unknown[] = [];
	server.use(
		http.get("*/workspaces/acme/connections/7/projects/available", ({ request }) =>
			HttpResponse.json(availablePage(new URL(request.url).searchParams.get("cursor"))),
		),
		http.post("*/workspaces/acme/connections/7/projects", async ({ request }) => {
			sent.push(await request.json());
			return HttpResponse.json({ results: [{ nativeId: "33" }] });
		}),
	);
	const { result } = mountScm();
	await waitFor(() => expect(result.current.gitLabProjects?.entries).toHaveLength(1));

	act(() => result.current.gitLabProjects?.onAddOpenChange(true));
	await waitFor(() =>
		expect(result.current.gitLabProjects?.available).toStrictEqual({
			status: "ready",
			items: [
				{ nativeId: "32", name: "team/api" },
				{ nativeId: "33", name: "team/web" },
			],
		}),
	);
	await act(async () => {
		await result.current.gitLabProjects?.onInclude(["33"]);
	});

	expect(sent).toStrictEqual([{ projects: [{ nativeId: "33", path: "team/web" }] }]);
});

describe("disconnect", () => {
	it("reads the workspace setup and its provider again after GitLab disconnects", async () => {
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
		// The setup summary names the missing part from the workspace, so both reads start again.
		expect(invalidate).toHaveBeenCalledWith({
			queryKey: workspaceSetup(acme.path.workspaceSlug).queryKey,
		});
		expect(refreshWorkspace).toHaveBeenCalledOnce();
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
		const asked = vi.fn();
		const first = deferred();
		server.use(
			http.get(
				"*/workspaces/acme/connections/7",
				async () => {
					asked();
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
			await waitFor(() => expect(asked).toHaveBeenCalledOnce());
			await act(async () => {
				await expect(result.current.tokenSettingsProps.onSave("new-token")).resolves.toBe(true);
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
				queryClient.invalidateQueries({
					queryKey: connectionCatalog(acme.path.workspaceSlug).queryKey,
				}),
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

const projectsShown: Shown = ({ gitLabProjects }) => ({
	kept: (gitLabProjects?.entries.length ?? 0) > 0,
	error: gitLabProjects && retainedReadFailure(gitLabProjects.state)?.error,
});

it.each([403, 503])(
	"offers no reconnect from the connection list when the first read of the workspace fails with %s",
	async (status) => {
		const { entry } = serveGitLab();
		Object.assign(entry, { connectionState: "DISCONNECTED", nextAction: "RECONNECT" });
		server.use(http.get("*/workspaces/acme", () => HttpResponse.json({ status }, { status })));
		const { queryClient, result } = mountScm();
		await waitFor(() =>
			expect(
				queryClient.getQueryData(connectionCatalog(acme.path.workspaceSlug).queryKey),
			).toHaveLength(1),
		);
		await waitFor(() =>
			expect(connectionShown(result.current).error).toHaveProperty("status", status),
		);
		expect(result.current.kind).toBeUndefined();
		expect(result.current.reconnectsWithToken).toBe(false);
	},
);

it.each<{ read: string; path: string; queryKey: QueryKey; shown: Shown }>([
	{ read: "workspace", path: "", queryKey: PAGE_WORKSPACE_KEY, shown: connectionShown },
	{
		read: "connection",
		path: "/connections/catalog",
		queryKey: connectionCatalog(acme.path.workspaceSlug).queryKey,
		shown: connectionShown,
	},
	{
		read: "project list",
		path: "/connections/7/projects",
		queryKey: connectionProjectsKey({ ...acme.path, connectionId: 7 }),
		shown: projectsShown,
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
		expect(result.current.gitLabProjects).toBeUndefined();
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

it("reads the projects of the synced connection again when its sync ends", async () => {
	serveGitLab();
	const { result, queryClient } = mountScm(7);
	const other = connectionProjectsKey({ ...acme.path, connectionId: 8 });
	queryClient.setQueryData(other, { newProjects: false, projects: [] });
	await waitFor(() => {
		expect(result.current.syncStatusHeaderProps.status).toBeDefined();
		expect(result.current.gitLabProjects?.entries).toHaveLength(1);
	});
	const { status } = result.current.syncStatusHeaderProps;
	assert(status !== undefined);
	server.use(
		http.get("*/workspaces/acme/connections/7/projects", () =>
			HttpResponse.json({ newProjects: false, projects: [] }),
		),
	);
	act(() => {
		queryClient.setQueryData(syncStatusRead({ workspaceSlug: "acme", connectionId: 7 }).queryKey, {
			...status,
			lastJob: {
				id: 12,
				status: "SUCCEEDED",
				trigger: "SCHEDULED",
				type: "RECONCILIATION",
				createdAt: new Date("2026-01-02T00:00:00Z"),
				cancelRequested: false,
			},
		} satisfies ConnectionSyncStatus);
	});
	await waitFor(() => expect(result.current.gitLabProjects?.entries).toStrictEqual([]));
	expect(queryClient.getQueryState(other)?.isInvalidated).toBe(false);
});
