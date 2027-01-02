import { notifyManager, type QueryClient, type QueryKey } from "@tanstack/react-query";
import { act, cleanup, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http, type JsonBodyType } from "msw";
import { beforeAll, describe, expect, it, vi } from "vitest";
import { pageBridge } from "@/lib/page-tools/bridge";
import { authClient } from "@/runtime/auth/auth-client";
import { exampleReference, exampleWireReference } from "@/stories/integrations/test-data";
import { dismissConfirmAccess } from "@/test/confirm-access";
import { connectionsOf } from "@/test/connections";
import { failed, ok, serve, signInAgain } from "@/test/serve";
import { toWire } from "@/test/to-wire";

import type {
	ConnectionDetail,
	ConnectionSyncStatus,
	ConnectionRepositoryList,
	ConnectionProject,
	IntegrationCatalogEntry,
	SyncJob,
	Workspace,
	ConnectionChannel,
} from "@/api/types.gen";
import { zUpdateConnectionProjectsRequest } from "@/api/zod.gen";
import type { Wire } from "@/lib/dates";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import {
	connectionCatalog,
	connectionDetail,
	workspaceConnections,
} from "@/modules/context/connections/connection-cache";
import { DISCONNECT_EFFECTS } from "@/modules/context/connections/disconnect-fixtures";
import { connectionProjectsKey } from "@/modules/context/integrations/gitlab/connections/use-connection-projects";
import { connectionChannelsKey } from "@/modules/context/integrations/slack/connections/use-connection-channels";
import { syncStatusRead, syncJobsKey } from "@/modules/context/sync/sync-cache";
import { workspaceDetailsOptions } from "@/modules/organizations/workspaces/workspace-cache";
import { apiPathOf } from "@/test/api-path";
import { deferred } from "@/test/async";
import { precedes } from "@/test/dom";
import { holdReadRetry } from "@/test/read-retry";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAtWithRouter } from "@/test/router-harness";

const overviewUrl = "/w/acme/admin/integrations";
/** The level of a connection, and the level that adds one. */
const levelUrl = (id: number) => `${overviewUrl}?detail=connection%3A${id}`;
const addUrl = (kind: string) => `${overviewUrl}?detail=add%3A${kind}`;
/** Each test serves connection 7 unless it says otherwise. */
const scmUrl = levelUrl(7);
const slackUrl = levelUrl(7);
const outlineUrl = levelUrl(7);

beforeAll(async () => loadRouteCode(overviewUrl), ROUTE_RENDER_WAIT.timeout);

const acme = { path: { workspaceSlug: "acme" } };
const catalogKey = connectionCatalog(acme.path.workspaceSlug).queryKey;

/** What the server says next about an active connection with no problem, and about a disconnected account. */
const SYNCS = {
	connectionState: "ACTIVE",
	nextAction: "SYNC",
	noActionReason: undefined,
	problem: undefined,
} as const;
const RECONNECTS = { ...SYNCS, connectionState: "DISCONNECTED", nextAction: "RECONNECT" } as const;

const queuedJob = {
	id: 51,
	createdAt: "2026-10-15T08:00:00Z",
	type: "RECONCILIATION",
	trigger: "MANUAL",
	status: "PENDING",
	cancelRequested: false,
} satisfies Wire<SyncJob>;
const runningJob = { ...queuedJob, status: "RUNNING" } satisfies Wire<SyncJob>;

/** Serves one active connection to acme and to the other workspace. A test changes what comes next on the returned objects. */
function mockConnection(kind: "GITHUB" | "GITLAB", installationId?: number) {
	const listed = workspaceListItem("acme");
	const workspace: Workspace = {
		...listed,
		accountLogin: "acme-org",
		kind,
		hasRoster: true,
		hasScmIdentity: true,
		ownActivitySources: [],
		practiceReviewEventEnabled: false,
		practiceReviewRequestEnabled: false,
		boardReviewsEnabled: false,
		updatedAt: listed.createdAt,
	};
	const gitHubTool = installationId == null ? "GITHUB_TOKEN" : "GITHUB_APP";
	const displayName = kind === "GITLAB" ? "GitLab" : "GitHub";
	const entry: IntegrationCatalogEntry = {
		kind,
		displayName,
		severalConnections: true,
		reference: exampleReference({
			provider: kind,
			kind: "tool",
			id: "7",
			title: displayName,
			url:
				installationId === undefined
					? undefined
					: `https://github.com/settings/installations/${installationId}`,
			place: exampleReference({
				provider: kind,
				kind: "account",
				id: "acme-org",
				title: "acme-org",
			}),
		}),
		nextAction: "SYNC",
		managedAtProvider: installationId != null,
		credentialsStored: installationId == null,
		connectionId: 7,
		connectionState: "ACTIVE",
		connectionEtag: '"4"',
		disconnectEffects: DISCONNECT_EFFECTS[kind === "GITLAB" ? kind : gitHubTool],
	};
	const detail: Wire<ConnectionDetail> = {
		reference: toWire(entry.reference),
		id: 7,
		kind,
		family: "SCM",
		nextAction: "SYNC",
		credentialsStored: entry.credentialsStored,
		managedAtProvider: entry.managedAtProvider,
		state: "ACTIVE",
		createdAt: listed.createdAt.toISOString(),
		updatedAt: listed.createdAt.toISOString(),
		etag: '"4"',
	};
	const status = {
		reference: toWire(entry.reference),
		connectionId: 7,
		connectionState: "ACTIVE",
		kind,
		health: "HEALTHY",
		resourceCounts: { total: 0, errored: 0, pending: 0, stale: 0 },
		backfillSupported: true,
		freshness: "NEVER",
	} satisfies Wire<ConnectionSyncStatus>;
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([listed, workspaceListItem("other")])),
		http.get("*/workspaces/:workspaceSlug", () => HttpResponse.json(workspace)),
		http.get("*/workspaces/:workspaceSlug/members/me", () =>
			HttpResponse.json(ownMembership("ADMIN")),
		),
		http.get("*/workspaces/:workspaceSlug/connections/catalog", () => HttpResponse.json([entry])),
		http.get("*/workspaces/:workspaceSlug/connections/7", () => HttpResponse.json(detail)),
		http.get("*/workspaces/:workspaceSlug/connections/:connectionId/sync", () =>
			HttpResponse.json({
				...status,
				connectionId: entry.connectionId,
				kind: entry.kind,
				reference: entry.reference,
			}),
		),
		http.get("*/workspaces/:workspaceSlug/connections", () =>
			HttpResponse.json(connectionsOf([toWire(entry)])),
		),
		http.get("*/workspaces/:workspaceSlug/connections/:connectionId/sync/jobs", () =>
			HttpResponse.json({ content: [], totalPages: 0 }),
		),
		http.get(
			"*/workspaces/:workspaceSlug/practices/reviews/connections/:connectionId/last-change",
			() => HttpResponse.json({}),
		),
		http.get("*/workspaces/:workspaceSlug/connections/:connectionId/conversations", () =>
			HttpResponse.json({ sharedConversations: { enabled: false } }),
		),
		http.get("*/workspaces/:workspaceSlug/connections/:connectionId/members", () =>
			HttpResponse.json({ enabled: false, setsRoles: false, onlyThroughThis: 0 }),
		),
		http.get(
			"*/workspaces/:workspaceSlug/practices/reviews/connections/:connectionId/last-change",
			() => HttpResponse.json({}),
		),
		http.get("*/workspaces/:workspaceSlug/connections/:connectionId/repositories", () =>
			HttpResponse.json({
				chosenInGitHub: installationId != null,
				repositories: [],
			} satisfies Wire<ConnectionRepositoryList>),
		),
		http.get("*/workspaces/:workspaceSlug/connections/:connectionId/projects", () =>
			HttpResponse.json({ newProjects: false, projects: [] }),
		),
	);
	return { entry, workspace, detail, status };
}

function refused(status: 403 | 409 | 412 | 422 | 503, detail = "The server refused this.") {
	return HttpResponse.json({ status, title: "Request refused", detail }, { status });
}

/** Serves one GET with the answer the test last chose. An answer with `hold` waits for it. */
function serveRead(url: string, initial: JsonBodyType) {
	let respond = async (): Promise<Response> => HttpResponse.json(initial);
	server.use(http.get(url, async () => respond()));
	return {
		answer: (body: JsonBodyType, hold?: Promise<void>) => {
			respond = async () => {
				await hold;
				return HttpResponse.json(body);
			};
		},
		fail: (status: 403 | 503) => {
			respond = async () => refused(status);
		},
	};
}

/** Reads queries again through their own generated keys, as a poll or another tab's change does. */
async function reread(queryClient: QueryClient, ...queryKeys: QueryKey[]) {
	await act(async () => {
		await Promise.all(
			queryKeys.map(async (queryKey) => queryClient.invalidateQueries({ queryKey })),
		);
	});
}

type User = ReturnType<typeof userEvent.setup>;

async function press(user: User, name: string) {
	await user.click(await screen.findByRole("button", { name }, ROUTE_RENDER_WAIT));
}

async function confirmationCloses() {
	await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());
}

const projectsUrl = "*/workspaces/acme/connections/7/projects";
const projectKey = connectionProjectsKey({ workspaceSlug: "acme", connectionId: 7 });
const project: Wire<ConnectionProject> = {
	nativeId: "31",
	path: "acme/api",
	group: "acme",
	state: "reading",
	acting: true,
	alsoReadBy: [],
	can: ["pause"],
	version: "4",
};
const paused: Wire<ConnectionProject> = {
	...project,
	state: "paused",
	acting: false,
	can: ["resume", "end"],
	version: "00000000-0000-4000-8000-000000000001",
};

/** The level draws a line and room for each place, so a place with nothing in it is an empty gap. */
function placesOf(level: HTMLElement) {
	const places = [...level.querySelectorAll("[data-place]")];
	expect(places.filter((place) => place.childElementCount === 0)).toStrictEqual([]);
	return places.map((place) => (place instanceof HTMLElement ? place.dataset.place : undefined));
}

function showsNothingToManage() {
	expect(screen.queryByRole("alertdialog")).toBeNull();
	expect(screen.queryByText("acme/api")).toBeNull();
	expect(screen.queryByRole("button", { name: "Add projects" })).toBeNull();
	expect(screen.queryByLabelText("New access token")).toBeNull();
	expect(screen.queryByRole("button", { name: "Replace token" })).toBeNull();
}

async function openInOtherWorkspace(
	router: ReturnType<typeof renderRouteAtWithRouter>["router"],
	id: number,
) {
	await act(async () =>
		router.navigate({ href: `/w/other/admin/integrations?detail=connection%3A${id}` }),
	);
}

describe("selecting a source control connection", () => {
	it("reads the connection in the address and clears its draft on switching", async () => {
		const reads = serveTwoConnections();
		const { router } = renderRouteAtWithRouter(levelUrl(8));
		const user = userEvent.setup();
		await press(user, "Replace token");
		await user.type(screen.getByLabelText("New personal access token"), "draft");
		// The list reads no sync status. The level reads that of the connection in the address.
		await waitFor(() => expect(new Set(reads)).toStrictEqual(new Set(["8"])));
		expect(within(screen.getByRole("dialog")).queryAllByText("Second GitHub")).not.toHaveLength(0);
		await act(async () => router.navigate({ href: levelUrl(7) }));
		await waitFor(() =>
			expect(within(screen.getByRole("dialog")).queryAllByText("Second GitHub")).toHaveLength(0),
		);
		// The other connection shows its own closed form, without the draft.
		await press(user, "Replace token");
		expect(screen.getByLabelText("New personal access token")).toHaveProperty("value", "");
	});
	it("says that a connection is unavailable when the address names none of the workspace", async () => {
		serveTwoConnections();
		const { router } = renderRouteAtWithRouter(levelUrl(99));
		await screen.findByText("Connection unavailable", undefined, ROUTE_RENDER_WAIT);
		expect(router.state.location.search.detail).toBe("connection:99");
		expect(screen.queryByLabelText("New personal access token")).toBeNull();
	});
	it("opens the list from a former address when the tool has more than one connection", async () => {
		serveTwoConnections();
		const { router } = renderRouteAtWithRouter("/w/acme/admin/integrations/scm");
		await screen.findByRole("link", { name: /Second GitHub/u }, ROUTE_RENDER_WAIT);
		expect(router.state.location.pathname).toBe("/w/acme/admin/integrations");
		expect(router.state.location.search.detail).toBeUndefined();
		expect(screen.queryByRole("dialog")).toBeNull();
	});
});

function offer(kind: "GITHUB" | "GITLAB"): IntegrationCatalogEntry {
	const displayName = kind === "GITHUB" ? "GitHub" : "GitLab";
	return {
		kind,
		displayName,
		severalConnections: true,
		reference: exampleReference({ provider: kind, kind: "tool", id: kind, title: displayName }),
		nextAction: "CONNECT",
		credentialsStored: false,
		managedAtProvider: false,
	};
}

describe("connecting another tool", () => {
	it("opens the GitHub App offer alongside an installation and sends no account credentials", async () => {
		const { entry } = mockConnection("GITHUB", 42);
		serveRead("*/workspaces/acme/connections/catalog", [entry, offer("GITHUB")]);
		const url = new URL("#install", window.location.href).href;
		const install = serve("post", "*/workspaces/acme/connections", signInAgain);
		const { router } = renderRouteAtWithRouter(overviewUrl);
		const user = userEvent.setup();
		await user.click(
			await screen.findByRole("link", { name: "Add organization to GitHub" }, ROUTE_RENDER_WAIT),
		);
		await waitFor(() =>
			expect(router.state.location.search).toStrictEqual({ detail: "add:GITHUB" }),
		);
		await press(user, "Continue to GitHub");
		await dismissConfirmAccess();
		expect(install.requests).toHaveLength(1);
		install.answer = ok({
			nextAction: { type: "REDIRECT", url, expiresAt: "2026-12-01T09:10:00Z" },
		});
		try {
			await press(user, "Continue to GitHub");
			await waitFor(() => expect(window.location.href).toBe(url));
			expect(install.requests.map(({ body }) => body)).toStrictEqual([
				{ kind: "GITHUB" },
				{ kind: "GITHUB" },
			]);
		} finally {
			window.location.hash = "";
		}
	});

	it.each([
		{ reason: "withdrawn", offers: [], search: "" },
		{
			reason: "disabled",
			offers: [{ ...offer("GITHUB"), nextAction: "NONE", noActionReason: "NOT_ENABLED" }],
			search: "",
		},
		{ reason: "ambiguous", offers: [offer("GITHUB"), offer("GITHUB")], search: "" },
	])(
		"opens no form for an account that the catalog does not offer ($reason)",
		async ({ offers, search }) => {
			const { entry } = mockConnection("GITHUB", 42);
			serveRead("*/workspaces/acme/connections/catalog", [entry, ...offers]);
			renderRouteAtWithRouter(addUrl("GITHUB") + search);
			await screen.findByText("Connection unavailable", undefined, ROUTE_RENDER_WAIT);
			expect(screen.queryByRole("link", { name: /Manage installation/u })).toBeNull();
			expect(screen.queryByRole("button", { name: "Continue to GitHub" })).toBeNull();
		},
	);

	it("drops the token when the catalog withdraws the offer", async () => {
		const { entry } = mockConnection("GITHUB");
		const catalog = serveRead("*/workspaces/acme/connections/catalog", [entry, offer("GITLAB")]);
		serveRead("*/api/tools", {
			creationPolicy: "SELF_SERVICE",
			available: [{ kind: "GITLAB", setupUrl: "https://gitlab.example.org" }],
		});
		const { queryClient } = renderRouteAtWithRouter(addUrl("GITLAB"));
		const user = userEvent.setup();
		await user.type(
			await screen.findByLabelText("Access token", {}, ROUTE_RENDER_WAIT),
			"temporary",
		);
		catalog.answer([entry]);
		await reread(queryClient, catalogKey);
		await screen.findByText("Connection unavailable");
		expect(screen.queryByLabelText("Access token")).toBeNull();
	});

	it("connects the chosen GitLab projects, then opens the returned id beside the other accounts", async () => {
		const { entry } = mockConnection("GITHUB", 42);
		const rows = [entry, offer("GITLAB")];
		const serverUrl = "https://gitlab.example.org";
		const groupPath = "acme/lab";
		serveRead("*/workspaces/acme/connections/catalog", rows);
		server.use(
			http.get("*/workspaces/acme/connections", () =>
				HttpResponse.json(connectionsOf(rows.map((row) => toWire(row)))),
			),
		);
		serveRead("*/api/tools", {
			creationPolicy: "SELF_SERVICE",
			available: [{ kind: "GITLAB", setupUrl: serverUrl }],
		});
		const token = serve(
			"post",
			"*/workspaces/gitlab/token-validation",
			ok({ username: "maintainer", userId: 1 }),
		);
		const groups = serve(
			"post",
			"*/workspaces/gitlab/groups",
			ok({ content: [{ id: 12, name: "Lab", fullPath: groupPath }] }),
		);
		const projects = serve(
			"post",
			"*/workspaces/gitlab/projects",
			ok({ content: [{ id: 31, name: "Web", fullPath: `${groupPath}/web` }] }),
		);
		const write = serve("post", "*/workspaces/acme/connections", signInAgain);
		const { router } = renderRouteAtWithRouter(overviewUrl);
		const user = userEvent.setup();
		await user.click(
			await screen.findByRole("link", { name: "Add group to GitLab" }, ROUTE_RENDER_WAIT),
		);

		const input = await screen.findByLabelText("Access token", {}, ROUTE_RENDER_WAIT);
		const { agent } = await pageBridge();
		expect(agent.snapshot().map(({ label }) => label)).not.toContain("Access token");
		expect(input).toHaveProperty("value", "");
		await user.type(input, "sample-token");
		await press(user, "Show token");
		expect(JSON.stringify(agent.snapshot())).not.toContain("sample-token");
		// One press checks the token, reads its groups and opens them.
		await press(user, "Next");
		await user.click(await screen.findByRole("radio", { name: /Lab/u }));
		await press(user, "Next");
		expect(screen.queryByLabelText("Short name")).toBeNull();
		await user.click(await screen.findByRole("radio", { name: /^Selected projects/u }));
		expect(screen.getByRole("button", { name: "Connect" })).toHaveProperty("disabled", true);
		await user.click(await screen.findByRole("checkbox", { name: "Web" }));
		await press(user, "Connect");
		await dismissConfirmAccess();
		expect(write.requests).toHaveLength(1);
		expect(JSON.stringify(sessionStorage)).not.toContain("sample-token");
		write.answer = failed(409, { detail: "This GitLab group is connected already." });
		await press(user, "Connect");
		await screen.findByText("This GitLab group is connected already.");
		screen.getByText("Couldn’t connect GitLab");
		expect(screen.getByRole("checkbox", { name: "Web" }).getAttribute("aria-checked")).toBe("true");
		const reference = exampleReference({
			provider: "GITLAB",
			kind: "tool",
			id: "8",
			title: "GitLab",
		});
		write.answer = () => {
			rows.push({
				...offer("GITLAB"),
				reference,
				...SYNCS,
				credentialsStored: true,
				connectionId: 8,
			});
			return HttpResponse.json({
				connection: { id: 8, kind: "GITLAB", state: "ACTIVE", reference },
			});
		};
		serveRead("*/workspaces/acme/connections/8", {
			id: 8,
			kind: "GITLAB",
			state: "ACTIVE",
			reference,
		});
		await press(user, "Connect");
		await screen.findByRole("button", { name: "Replace token" }, ROUTE_RENDER_WAIT);
		expect(router.state.location.search).toStrictEqual({ detail: "connection:8" });
		const sent = {
			kind: "GITLAB",
			serverUrl,
			accountId: 12,
			groupPath,
			accessToken: "sample-token",
			repositorySelection: "SELECTED",
			selectedProjectIds: [31],
		};
		expect(write.requests.map(({ body }) => body)).toStrictEqual([sent, sent, sent]);
		for (const request of [
			...token.requests,
			...groups.requests,
			...projects.requests,
			...write.requests,
		]) {
			expect(request.url.href).not.toContain("sample-token");
		}
	});

	it("keeps what was typed when GitLab refuses a token or fails, and runs the step again", async () => {
		const { entry } = mockConnection("GITHUB", 42);
		serveRead("*/workspaces/acme/connections/catalog", [entry, offer("GITLAB")]);
		serveRead("*/api/tools", {
			creationPolicy: "SELF_SERVICE",
			available: [{ kind: "GITLAB", setupUrl: "https://gitlab.example.org" }],
		});
		const token = serve(
			"post",
			"*/workspaces/gitlab/token-validation",
			failed(400, { detail: "GitLab does not accept this token." }),
		);
		const groups = serve("post", "*/workspaces/gitlab/groups", failed(503));
		renderRouteAtWithRouter(addUrl("GITLAB"));
		const user = userEvent.setup();
		const input = await screen.findByLabelText("Access token", {}, ROUTE_RENDER_WAIT);
		await user.type(input, "sample-token");
		await press(user, "Next");
		await screen.findByText("GitLab does not accept this token.");
		expect(input).toHaveProperty("value", "sample-token");
		// A refused token reads no groups.
		expect(groups.requests).toHaveLength(0);

		token.answer = ok({ username: "maintainer", userId: 1 });
		await press(user, "Next");
		await screen.findByText("Couldn’t load your groups");
		expect(screen.queryByText("GitLab does not accept this token.")).toBeNull();
		expect(input).toHaveProperty("value", "sample-token");

		// A new check drops what the last one said about the groups.
		token.answer = failed(400, { detail: "GitLab does not accept this token." });
		await press(user, "Next");
		await screen.findByText("GitLab does not accept this token.");
		expect(screen.queryByText("Couldn’t load your groups")).toBeNull();

		token.answer = ok({ username: "maintainer", userId: 1 });
		groups.answer = ok({ content: [{ id: 12, name: "Lab", fullPath: "acme/lab" }] });
		await press(user, "Next");
		await screen.findByRole("radio", { name: /Lab/u });
		expect(screen.queryByText("Couldn’t load your groups")).toBeNull();
		expect(groups.requests).toHaveLength(2);
		// Each press checks the token again before it reads the groups.
		expect(token.requests).toHaveLength(4);
	});
});

describe("Confirm access", () => {
	it.each([
		{
			action: "Replace token",
			// A token that works has its form behind a button of the same name.
			opens: ["Replace token"],
			state: SYNCS,
			method: "put",
			path: "*/workspaces/acme/connections/7/token",
		},
		{
			action: "Reconnect GitLab",
			opens: [],
			state: RECONNECTS,
			method: "post",
			path: "*/workspaces/acme/connections",
		},
	] as const)(
		"asks before $action and never replays the write",
		async ({ action, opens, state, method, path }) => {
			const { entry } = mockConnection("GITLAB");
			Object.assign(entry, state);
			const writes = serve(method, path, signInAgain);
			renderRouteAtWithRouter(scmUrl);
			const user = userEvent.setup();
			for (const name of opens) {
				await press(user, name);
			}
			await user.type(
				await screen.findByLabelText("New access token", {}, ROUTE_RENDER_WAIT),
				"new-token",
			);
			await press(user, action);
			await screen.findByRole("dialog", { name: "Confirm access" });
			expect(screen.queryByLabelText("New access token")).toBeNull();
			await dismissConfirmAccess();
			// Focus moves after the dialog is gone. A text comparison keeps each failed poll cheap.
			await waitFor(
				() => expect(document.activeElement?.textContent).toBe("Access token"),
				ROUTE_RENDER_WAIT,
			);
			for (const name of opens) {
				await press(user, name);
			}
			await expect(screen.findByLabelText("New access token")).resolves.toHaveProperty("value", "");
			expect(writes.requests).toHaveLength(1);
		},
	);

	it("restores only the Outline address after sign-in", async () => {
		const { entry } = mockConnection("GITHUB");
		Object.assign(entry, {
			kind: "OUTLINE",
			reference: exampleReference({ provider: "OUTLINE", kind: "tool", id: "7", title: "Outline" }),
			displayName: "Outline",
			connectionState: "DISCONNECTED",
			nextAction: "CONNECT",
		});
		serve("get", "*/workspaces/acme/connections", () => HttpResponse.json([]));
		const writes = serve("post", "*/workspaces/acme/connections", signInAgain);
		const login = vi.spyOn(authClient, "login").mockReturnValue(undefined);
		try {
			renderRouteAtWithRouter(addUrl("OUTLINE"));
			const user = userEvent.setup();
			await user.type(
				await screen.findByLabelText("Server URL", {}, ROUTE_RENDER_WAIT),
				"https://wiki.example.com",
			);
			await user.type(screen.getByLabelText("API key"), "example-key");
			await press(user, "Connect Outline");
			await press(user, "Continue with GitLab");
			expect(login).toHaveBeenCalledOnce();
			expect(JSON.stringify(sessionStorage)).not.toContain("example-key");
			expect(JSON.stringify(sessionStorage)).toContain("https://wiki.example.com");
			cleanup();
			// After a full page load, the router can mount the page before the account reaches useAuth.
			notifyManager.setScheduler((notify) => {
				// oxlint-disable-next-line no-restricted-globals -- The delay is the late account under test.
				setTimeout(notify, 100);
			});
			const { router } = renderRouteAtWithRouter(addUrl("OUTLINE"));
			await expect(
				screen.findByLabelText("Server URL", {}, ROUTE_RENDER_WAIT),
			).resolves.toHaveProperty("value", "https://wiki.example.com");
			expect(screen.getByLabelText("API key")).toHaveProperty("value", "");
			expect(JSON.stringify(sessionStorage)).not.toContain("https://wiki.example.com");
			expect(writes.requests).toHaveLength(1);

			// The draft serves one visit, also when the router still knows the page.
			await act(async () => router.navigate({ href: overviewUrl }));
			await waitFor(() => expect(screen.queryByLabelText("Server URL")).toBeNull());
			await act(async () => router.navigate({ href: addUrl("OUTLINE") }));
			await expect(
				screen.findByLabelText("Server URL", {}, ROUTE_RENDER_WAIT),
			).resolves.toHaveProperty("value", "");
		} finally {
			notifyManager.setScheduler((notify) => {
				// oxlint-disable-next-line no-restricted-globals -- This is TanStack Query's own scheduler.
				setTimeout(notify, 0);
			});
			login.mockRestore();
		}
	});
});

describe("GitLab", () => {
	it("replaces a refused token, keeps the draft when the server refuses it, and drops the old problem only once the server does", async () => {
		const { entry, detail, status } = mockConnection("GITLAB");
		const problem = { type: "CREDENTIAL_REFUSED", action: "REPLACE_TOKEN" };
		const refusedEntry = { ...entry, nextAction: "NONE", noActionReason: "PROBLEM", problem };
		// The schedule still holds a time for a connection that cannot sync.
		serveRead("*/workspaces/acme/connections/7/sync", {
			...status,
			lastSuccessfulSyncAt: "2026-12-01T09:00:00Z",
			nextScheduledSyncAt: "2099-01-01T00:00:00Z",
		});
		const catalog = serveRead("*/workspaces/acme/connections/catalog", [refusedEntry]);
		const connection = serveRead("*/workspaces/acme/connections/7", {
			...detail,
			problem,
			tokenExpiresAt: "2026-12-05",
		});
		const sent: unknown[] = [];
		server.use(
			http.put(
				"*/workspaces/acme/connections/7/token",
				async ({ request }) => {
					sent.push(await request.json());
					return refused(409, "This connection changed.");
				},
				{ once: true },
			),
			http.put("*/workspaces/acme/connections/7/token", async ({ request }) => {
				sent.push(await request.json());
				catalog.fail(503);
				connection.fail(503);
				return new HttpResponse(null, { status: 204 });
			}),
		);
		const { queryClient } = renderRouteAtWithRouter(scmUrl);
		const warning = "GitLab no longer accepts this token";
		// The row of the list says it too. These checks read the level.
		const level = within(await screen.findByRole("dialog", undefined, ROUTE_RENDER_WAIT));
		await level.findByText(warning, undefined, ROUTE_RENDER_WAIT);
		await screen.findByText("The token expires on 5 December 2026.");
		expect(screen.queryByRole("button", { name: "Sync now" })).toBeNull();
		// The projects were read before GitLab refused the token, so they prove nothing now.
		await level.findByText("Reviews wait until the connection syncs again.");
		expect(level.queryByText(/^Hephaestus can read/u)).toBeNull();
		// Nothing syncs, so the level names no next run.
		expect(level.queryByText(/next run/u)).toBeNull();

		const user = userEvent.setup();
		const input = screen.getByLabelText("New access token");
		expect(input).toHaveProperty("type", "password");
		await user.type(input, "  new-token  ");
		await press(user, "Replace token");
		await screen.findByText("This connection changed.");
		expect(input).toHaveProperty("value", "  new-token  ");
		level.getByText(warning);

		await press(user, "Replace token");
		await waitFor(() => expect(input).toHaveProperty("value", ""));
		// The form stays with an empty field. Focus is still on its button, not on the drawer.
		expect(document.activeElement).toBe(level.getByRole("button", { name: "Replace token" }));
		expect(sent).toStrictEqual([{ token: "new-token" }, { token: "new-token" }]);
		// Both reads after the replacement failed, so nothing says yet that GitLab accepts the token.
		level.getByText(warning);

		// The catalog can carry the old refusal for longer than the connection itself.
		catalog.answer([refusedEntry]);
		connection.answer({ ...detail, tokenExpiresAt: "2031-01-02" });
		await reread(
			queryClient,
			catalogKey,
			connectionDetail({ workspaceSlug: "acme", id: 7 }).queryKey,
		);
		await screen.findByText("The token expires on 2 January 2031.");
		expect(level.queryByText(warning)).toBeNull();
		expect(screen.queryByRole("button", { name: "Sync now" })).toBeNull();

		catalog.answer([entry]);
		await reread(queryClient, catalogKey);
		await screen.findByRole("button", { name: "Sync now" });
		// The form is closed now. Focus is on the button that opens it again.
		expect(screen.queryByLabelText("New access token")).toBeNull();
		await waitFor(() =>
			expect(document.activeElement).toBe(level.getByRole("button", { name: "Replace token" })),
		);
	});

	it.each(["CREDENTIAL_SHARED", "CREDENTIAL_EXPIRING"])(
		"keeps the sync and the reviews of a token that still works (%s)",
		async (type) => {
			const { entry, detail } = mockConnection("GITLAB");
			// The server asks for a new token and still offers the sync: neither problem stops it.
			const problem = { type, action: "REPLACE_TOKEN" };
			serveRead("*/workspaces/acme/connections/catalog", [{ ...entry, problem }]);
			serveRead("*/workspaces/acme/connections/7", { ...detail, problem });
			serveRead(projectsUrl, { newProjects: false, projects: [project] });
			renderRouteAtWithRouter(scmUrl);
			const dialog = await screen.findByRole("dialog", undefined, ROUTE_RENDER_WAIT);
			const level = within(dialog);
			await level.findByText("Hephaestus can read these projects.", undefined, ROUTE_RENDER_WAIT);
			await level.findByRole("switch", { name: "Shared conversations" });
			level.getByRole("button", { name: "Sync now" });
			// The form for the new token stands open before the projects.
			expect(placesOf(dialog).slice(0, 2)).toStrictEqual(["access", "reads"]);
			expect(
				precedes(
					level.getByLabelText("New access token"),
					level.getByRole("heading", { name: "Projects" }),
				),
			).toBe(true);
		},
	);

	it("keeps a typed token and its focus when a new problem moves the form before the projects", async () => {
		const { entry, detail } = mockConnection("GITLAB");
		const catalog = serveRead("*/workspaces/acme/connections/catalog", [entry]);
		const connection = serveRead("*/workspaces/acme/connections/7", detail);
		serveRead(projectsUrl, { newProjects: false, projects: [project] });
		const { queryClient } = renderRouteAtWithRouter(scmUrl);
		const dialog = await screen.findByRole("dialog", undefined, ROUTE_RENDER_WAIT);
		const user = userEvent.setup();
		await press(user, "Replace token");
		const input = await screen.findByLabelText("New access token");
		await user.type(input, "draft");
		expect(placesOf(dialog).slice(0, 4)).toStrictEqual(["reads", "writes", "people", "access"]);

		const problem = { type: "CREDENTIAL_EXPIRING", action: "REPLACE_TOKEN" };
		catalog.answer([{ ...entry, problem }]);
		connection.answer({ ...detail, problem });
		await reread(
			queryClient,
			catalogKey,
			connectionDetail({ workspaceSlug: "acme", id: 7 }).queryKey,
		);
		await screen.findByText("The GitLab token is about to expire");
		await waitFor(() => expect(placesOf(dialog)[0]).toBe("access"));
		expect(screen.getByLabelText("New access token")).toBe(input);
		expect(input).toHaveProperty("value", "draft");
		expect(document.activeElement).toBe(input);
	});

	it("keeps an open confirmation and the token draft through an outage, and withdraws them for good on a refusal", async () => {
		const { entry, status } = mockConnection("GITLAB");
		const catalog = serveRead("*/workspaces/acme/connections/catalog", []);
		catalog.fail(503);
		const connections = serveRead("*/workspaces/acme/connections", []);
		connections.fail(503);
		serveRead(projectsUrl, { newProjects: false, projects: [project] });
		const statusReads: unknown[] = [];
		server.use(
			http.get("*/workspaces/acme/connections/:connectionId/sync", ({ params }) => {
				statusReads.push(params.connectionId);
				return HttpResponse.json(status);
			}),
		);
		const requests: string[] = [];
		const record = ({ request }: { request: Request }) => {
			requests.push(`${request.method} ${apiPathOf(request.url)}`);
		};
		const { queryClient } = renderRouteAtWithRouter(scmUrl);
		// Before the first answer nothing says which tool the connection belongs to.
		await screen.findByText("Couldn’t load integrations", undefined, ROUTE_RENDER_WAIT);
		server.events.on("request:start", record);
		try {
			expect(statusReads).toStrictEqual([]);
			catalog.answer([entry]);
			connections.answer(connectionsOf([toWire(entry)]));
			const user = userEvent.setup();
			await press(user, "Retry");
			await press(user, "Replace token");
			await user.type(screen.getByLabelText("New access token"), "draft");
			await user.click(await screen.findByRole("switch", { name: "Include new projects" }));
			await screen.findByRole("alertdialog", { name: "Add new projects from the group?" });

			catalog.fail(503);
			await reread(queryClient, catalogKey);
			await screen.findByText("Couldn’t load the GitLab connection");
			screen.getByRole("alertdialog", { name: "Add new projects from the group?" });
			expect(screen.getByLabelText("New access token")).toHaveProperty("value", "draft");

			catalog.fail(403);
			await reread(queryClient, catalogKey);
			// The level names its tool, also when the read of the connection is refused.
			await screen.findByText("You do not have access to the GitLab connection");
			showsNothingToManage();
			expect(screen.queryByRole("button", { name: "Retry" })).toBeNull();

			catalog.fail(503);
			await reread(queryClient, catalogKey);
			await screen.findByText(/^Couldn’t load the .+ connection$/u);
			showsNothingToManage();

			catalog.answer([entry]);
			await reread(queryClient, catalogKey);
			await screen.findByRole("button", { name: "Pause acme/api" });
			expect(screen.queryByRole("alertdialog")).toBeNull();
			expect(screen.queryByLabelText("New access token")).toBeNull();
			screen.getByRole("button", { name: "Replace token" });
			expect(requests.filter((request) => !request.startsWith("GET "))).toStrictEqual([]);
		} finally {
			server.events.removeListener("request:start", record);
		}
	});

	it("pauses and resumes a project, then removes only the confirmed version and adds it back", async () => {
		mockConnection("GITLAB");
		const list = serveRead(projectsUrl, { newProjects: false, projects: [project] });
		const changes: unknown[] = [];
		const versions: (string | null)[] = [];
		const additions: unknown[] = [];
		const item = `${projectsUrl}/31`;
		const detail = serveRead(item, {
			project: paused,
			ending: { removes: [], keeps: ["Practice reviews stay."] },
		});
		server.use(
			...[paused, project, paused].map((next) =>
				http.patch(
					item,
					async ({ request }) => {
						changes.push(await request.json());
						list.answer({ newProjects: false, projects: [next] });
						return HttpResponse.json(next);
					},
					{ once: true },
				),
			),
			http.delete(
				item,
				({ request }) => {
					versions.push(new URL(request.url).searchParams.get("version"));
					detail.answer({
						project: { ...paused, version: "00000000-0000-4000-8000-000000000002" },
						ending: { removes: [], keeps: ["Another connection still reads this project."] },
					});
					return refused(409);
				},
				{ once: true },
			),
			http.delete(item, ({ request }) => {
				versions.push(new URL(request.url).searchParams.get("version"));
				list.answer({ newProjects: false, projects: [] });
				return new HttpResponse(null, { status: 204 });
			}),
			http.get(`${projectsUrl}/available`, () =>
				HttpResponse.json({ content: [{ nativeId: "31", path: "acme/api", group: "acme" }] }),
			),
			http.post(
				projectsUrl,
				async ({ request }) => {
					additions.push(await request.json());
					return HttpResponse.json({
						results: [{ nativeId: "31", refusal: "GitLab did not answer." }],
					});
				},
				{ once: true },
			),
			http.post(projectsUrl, async ({ request }) => {
				additions.push(await request.json());
				list.answer({ newProjects: false, projects: [project] });
				return HttpResponse.json({ results: [{ nativeId: "31", project }] });
			}),
		);
		const user = userEvent.setup();
		renderRouteAtWithRouter(scmUrl);
		await press(user, "Pause acme/api");
		await press(user, "Resume acme/api");
		await press(user, "Pause acme/api");
		await press(user, "Remove… acme/api");
		expect(changes).toStrictEqual([{ paused: true }, { paused: false }, { paused: true }]);
		await screen.findByText("Practice reviews stay.");
		await press(user, "Remove");
		await screen.findByText("Another connection still reads this project.");
		await press(user, "Remove");
		await screen.findByText("No projects yet");
		expect(versions).toStrictEqual([paused.version, "00000000-0000-4000-8000-000000000002"]);
		await press(user, "Add projects");
		await user.click(await screen.findByRole("option", { name: "acme/api" }));
		await press(user, "Add 1 project");
		await screen.findByText("acme/api: GitLab did not answer.");
		await press(user, "Add 1 project");
		await screen.findByRole("button", { name: "Pause acme/api" });
		const add = { projects: [{ nativeId: "31", path: "acme/api" }] };
		expect(additions).toStrictEqual([add, add]);
	});

	it("confirms a wider selection and closes the confirmation if another admin already included new projects", async () => {
		mockConnection("GITLAB");
		const list = serveRead(projectsUrl, { newProjects: false, projects: [project] });
		const changes: unknown[] = [];
		server.use(
			http.patch(
				projectsUrl,
				async ({ request }) => {
					changes.push(await request.json());
					return refused(409, "The project choice changed. Try again.");
				},
				{ once: true },
			),
			http.patch(projectsUrl, async ({ request }) => {
				const change = zUpdateConnectionProjectsRequest.parse(await request.json());
				changes.push(change);
				const answer = { ...change, projects: [project] };
				list.answer(answer);
				return HttpResponse.json(answer);
			}),
		);
		const user = userEvent.setup();
		const { queryClient } = renderRouteAtWithRouter(scmUrl);
		const toggle = await screen.findByRole(
			"switch",
			{ name: "Include new projects" },
			ROUTE_RENDER_WAIT,
		);
		await user.click(toggle);
		await screen.findByRole("alertdialog", { name: "Add new projects from the group?" });
		list.answer({ newProjects: true, projects: [project] });
		await reread(queryClient, projectKey);
		await confirmationCloses();
		expect(changes).toStrictEqual([]);
		await user.click(toggle);
		await screen.findByText("The project choice changed. Try again.");
		expect(toggle.getAttribute("aria-checked")).toBe("true");
		await user.click(toggle);
		await waitFor(() => expect(toggle.getAttribute("aria-checked")).toBe("false"));
		await user.click(toggle);
		await press(user, "Add new projects");
		await confirmationCloses();
		await waitFor(() => expect(toggle.getAttribute("aria-checked")).toBe("true"));
		expect(changes).toStrictEqual([
			{ newProjects: false },
			{ newProjects: false },
			{ newProjects: true },
		]);
	});

	it("disconnects only on a confirmation of the current connection, and reconnects with a new token", async () => {
		const { entry, workspace, detail } = mockConnection("GITLAB");
		detail.tokenExpiresAt = "2026-12-05";
		const catalog = serveRead("*/workspaces/acme/connections/catalog", [entry]);
		const changedRead = deferred();
		const versions: (string | null)[] = [];
		const connects: unknown[] = [];
		server.use(
			http.delete(
				"*/workspaces/acme/connections/7",
				({ request }) => {
					versions.push(request.headers.get("If-Match"));
					// The settings of the token changed after the page was read, so it now ends with the connection.
					entry.connectionEtag = '"4-token-ends"';
					entry.disconnectEffects = { ...DISCONNECT_EFFECTS.GITLAB, atProvider: [] };
					catalog.answer([entry], changedRead.promise);
					return refused(412, "The connection changed.");
				},
				{ once: true },
			),
			http.delete("*/workspaces/acme/connections/7", ({ request }) => {
				versions.push(request.headers.get("If-Match"));
				Object.assign(entry, RECONNECTS);
				workspace.kind = undefined;
				return new HttpResponse(null, { status: 204 });
			}),
			http.post(
				"*/workspaces/acme/connections",
				async ({ request }) => {
					connects.push(await request.json());
					return refused(422, "Check the token access to this group.");
				},
				{ once: true },
			),
			http.post("*/workspaces/acme/connections", async ({ request }) => {
				connects.push(await request.json());
				Object.assign(entry, SYNCS);
				workspace.kind = "GITLAB";
				detail.tokenExpiresAt = "2031-01-02";
				return HttpResponse.json({
					connection: {
						id: 7,
						reference: entry.reference,
						kind: "GITLAB",
						family: "SCM",
						state: "ACTIVE",
					},
				});
			}),
		);
		renderRouteAtWithRouter(scmUrl);
		const user = userEvent.setup();
		await press(user, "Disconnect GitLab…");
		const dialog = await screen.findByRole("alertdialog", { name: "Disconnect GitLab?" });
		// The words come from the list that the server sent with the connection.
		within(dialog).getByText("Issues, merge requests, comments and commits");
		within(dialog).getByText("Revoke the access token yourself if nothing else uses it.");
		await press(user, "Cancel");
		await confirmationCloses();
		expect(versions).toStrictEqual([]);

		await press(user, "Disconnect GitLab…");
		await press(user, "Disconnect GitLab");
		await screen.findByText("Couldn’t disconnect GitLab");
		await screen.findByRole("button", { name: "Disconnecting…" });
		changedRead.resolve();
		await press(user, "Disconnect GitLab…");
		const changed = within(await screen.findByRole("alertdialog", { name: "Disconnect GitLab?" }));
		changed.getByText(/It also revokes its access token in GitLab/u);
		expect(changed.queryByText(/Revoke the access token yourself/u)).toBeNull();
		await press(user, "Disconnect GitLab");
		await screen.findByRole("button", { name: "Reconnect GitLab" });
		expect(versions).toStrictEqual(['"4"', '"4-token-ends"']);
		expect(screen.queryByRole("button", { name: "Disconnect GitLab…" })).toBeNull();
		expect(screen.queryByRole("button", { name: "Sync now" })).toBeNull();

		const input = screen.getByLabelText("New access token");
		await user.type(input, " new-token ");
		await press(user, "Reconnect GitLab");
		await screen.findByText("Check the token access to this group.");
		expect(input).toHaveProperty("value", " new-token ");
		await press(user, "Reconnect GitLab");
		await screen.findByRole("button", { name: "Sync now" });
		await screen.findByText("The token expires on 2 January 2031.");
		// The token works again, so its form is closed.
		expect(screen.queryByLabelText("New access token")).toBeNull();
		const connect = { kind: "GITLAB", connectionId: 7, accessToken: "new-token" };
		expect(connects).toStrictEqual([connect, connect]);
	});
});

describe("GitHub", () => {
	it("draws no empty place for an installation of the GitHub App, which has no token here", async () => {
		const { entry, workspace } = mockConnection("GITHUB", 42);
		const catalog = serveRead("*/workspaces/acme/connections/catalog", [entry]);
		const workspaceRead = deferred();
		server.use(
			http.get("*/workspaces/acme", async () => {
				await workspaceRead.promise;
				return HttpResponse.json(workspace);
			}),
		);
		const { queryClient } = renderRouteAtWithRouter(scmUrl);
		const dialog = await screen.findByRole("dialog", undefined, ROUTE_RENDER_WAIT);
		// While the connection is on its way, the level already names its tool.
		await within(dialog).findByRole("heading", { name: "Loading GitHub…" }, ROUTE_RENDER_WAIT);
		expect(dialog.textContent).not.toContain("Source control");
		expect(placesOf(dialog)).toStrictEqual([]);
		workspaceRead.resolve();
		await within(dialog).findByRole("button", { name: "Disconnect GitHub…" }, ROUTE_RENDER_WAIT);
		await waitFor(() =>
			expect(placesOf(dialog)).toStrictEqual([
				"reads",
				"writes",
				"people",
				"history",
				"pause",
				"end",
			]),
		);
		// Nothing waits for removal at GitHub, so the level has no part for it.
		expect(within(dialog).queryByText(/cleanup/iu)).toBeNull();

		catalog.answer([{ ...entry, ...RECONNECTS }]);
		await reread(queryClient, catalogKey);
		await within(dialog).findByRole("button", { name: "Reconnect GitHub" });
		expect(placesOf(dialog)).toStrictEqual([]);
		// The step that connects again says it once.
		expect(within(dialog).getAllByText(/GitHub is disconnected/u)).toHaveLength(1);
	});

	it("withdraws the installation when the catalog refuses access during a workspace retry", async () => {
		const { workspace } = mockConnection("GITHUB", 42);
		const { queryClient } = renderRouteAtWithRouter(scmUrl);
		// The installation gives access to no repository yet, so the list offers the way to GitHub.
		const manage = { name: /^Choose in GitHub/u };
		await screen.findByRole("link", manage, ROUTE_RENDER_WAIT);
		const catalog = holdReadRetry("*/workspaces/acme/connections/catalog", () => refused(403));
		const details = holdReadRetry("*/workspaces/acme", () => HttpResponse.json(workspace));
		const workspaceKey = workspaceDetailsOptions(acme.path.workspaceSlug).queryKey;
		await reread(queryClient, workspaceKey, catalogKey);
		const retry = await screen.findByRole("button", { name: "Retry" });
		screen.getByRole("link", manage);
		retry.focus();
		try {
			await userEvent.keyboard("{Enter}");
			await waitFor(() => expect([details.readCount(), catalog.readCount()]).toStrictEqual([2, 2]));
			catalog.finish();
			await waitFor(() => expect(queryClient.getQueryData(catalogKey)).toBeUndefined());
			expect(queryClient.getQueryState(workspaceKey)?.fetchStatus).toBe("fetching");
			expect(screen.queryByRole("link", manage)).toBeNull();
			expect(screen.getByRole("button", { name: "Retrying…" })).toBe(retry);
			expect(document.activeElement).toBe(retry);
			expect(retry.getAttribute("aria-disabled")).toBe("true");
			screen.getByText("You do not have access to the GitHub connection");
		} finally {
			catalog.finish();
			details.finish();
		}
		await waitFor(() => expect(retry.isConnected).toBe(false));
		expect([details.readCount(), catalog.readCount()]).toStrictEqual([2, 2]);
	});

	it("says that the app is connected on return, disconnects it, and opens its installation again", async () => {
		const { entry, workspace } = mockConnection("GITHUB", 42);
		const workspaceRead = deferred();
		const requests: unknown[] = [];
		// jsdom follows a hash change without loading a page.
		const installation = new URL("#github-install", window.location.href).href;
		server.use(
			http.get("*/workspaces/acme/connections/7/repositories", () =>
				HttpResponse.json({ chosenInGitHub: true, repositories: [] }),
			),
			http.get("*/workspaces/acme", async () => {
				await workspaceRead.promise;
				return HttpResponse.json(workspace);
			}),
			http.delete("*/workspaces/acme/connections/7", ({ request }) => {
				requests.push(request.headers.get("If-Match"));
				Object.assign(entry, RECONNECTS);
				workspace.kind = undefined;
				return new HttpResponse(null, { status: 204 });
			}),
			http.post("*/workspaces/acme/connections", async ({ request }) => {
				requests.push(await request.json());
				return HttpResponse.json({
					nextAction: { type: "REDIRECT", url: installation, expiresAt: "2026-12-01T09:10:00Z" },
				});
			}),
		);
		renderRouteAtWithRouter(`${scmUrl}&status=success&tool=GITHUB`);
		// The installation gives access to no repository yet, so the list offers the way to GitHub.
		// jsdom's name drops the space before the new-tab words; Chromium keeps it, and the stories check it.
		const manage = { name: /^Choose in GitHub/u };
		await screen.findByText("GitHub connected", undefined, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("link", manage)).toBeNull();
		workspaceRead.resolve();
		const link = await screen.findByRole("link", manage);
		expect(link.getAttribute("href")).toBe("https://github.com/settings/installations/42");
		expect(screen.queryByLabelText("New personal access token")).toBeNull();

		const user = userEvent.setup();
		await press(user, "Disconnect GitHub…");
		const dialog = within(await screen.findByRole("alertdialog", { name: "Disconnect GitHub?" }));
		dialog.getByText(/The app stays installed on GitHub\./u);
		expect(requests).toStrictEqual([]);
		await press(user, "Disconnect GitHub");
		await screen.findByText(/on the GitHub account/u);
		expect(screen.getAllByText("acme-org")).not.toHaveLength(0);
		expect(screen.queryByRole("link", manage)).toBeNull();
		try {
			await press(user, "Reconnect GitHub");
			await waitFor(() => expect(window.location.href).toBe(installation));
			expect(requests).toStrictEqual(['"4"', { kind: "GITHUB" }]);
		} finally {
			window.location.hash = "";
		}
	});

	it("reconnects with a new token, and carries no token, job or answer into another workspace", async () => {
		const { entry, workspace } = mockConnection("GITHUB");
		Object.assign(entry, {
			nextAction: "NONE",
			noActionReason: "PROBLEM",
			problem: { type: "CREDENTIAL_UNREADABLE", action: "REPLACE_TOKEN" },
		});
		const connects: unknown[] = [];
		const gitLabReads: string[] = [];
		const otherPages: (string | null)[] = [];
		const replaced = deferred();
		const otherJobs = deferred();
		const gitLabOnly = ({ request }: { request: Request }) => {
			gitLabReads.push(request.url);
			return HttpResponse.json([]);
		};
		server.use(
			http.get("*/workspaces/:workspaceSlug/connections/7", gitLabOnly),
			http.get("*/workspaces/:workspaceSlug/connections/7/projects", gitLabOnly),
			http.delete("*/workspaces/acme/connections/7", () => {
				Object.assign(entry, RECONNECTS);
				workspace.kind = undefined;
				return new HttpResponse(null, { status: 204 });
			}),
			http.post("*/workspaces/acme/connections", async ({ request }) => {
				connects.push(await request.json());
				Object.assign(entry, SYNCS);
				workspace.kind = "GITHUB";
				return HttpResponse.json({
					connection: {
						id: 7,
						reference: entry.reference,
						kind: "GITHUB",
						family: "SCM",
						state: "ACTIVE",
					},
				});
			}),
			http.put("*/workspaces/acme/connections/7/token", async () => {
				await replaced.promise;
				return new HttpResponse(null, { status: 204 });
			}),
			http.get("*/workspaces/acme/connections/7/sync/jobs", () =>
				HttpResponse.json({
					content: [
						{ ...queuedJob, status: "SUCCEEDED", itemsProcessed: 123_456 } satisfies Wire<SyncJob>,
					],
					totalPages: 2,
				}),
			),
			http.get("*/workspaces/other/connections/7/sync/jobs", async ({ request }) => {
				otherPages.push(new URL(request.url).searchParams.get("page"));
				await otherJobs.promise;
				return HttpResponse.json({ content: [], totalPages: 0 });
			}),
		);
		const { queryClient, router } = renderRouteAtWithRouter(scmUrl);
		const user = userEvent.setup();
		const level = within(await screen.findByRole("dialog", undefined, ROUTE_RENDER_WAIT));
		await level.findByText("The stored token cannot be read", undefined, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("button", { name: "Sync now" })).toBeNull();
		await press(user, "Disconnect GitHub…");
		const dialog = within(await screen.findByRole("alertdialog", { name: "Disconnect GitHub?" }));
		dialog.getByText("Revoke the access token yourself if nothing else uses it.");
		await press(user, "Disconnect GitHub");
		await screen.findByRole("button", { name: "Reconnect GitHub" });
		const label = "New personal access token";
		await user.type(screen.getByLabelText(label), "new-token");
		await press(user, "Reconnect GitHub");
		await screen.findByRole("button", { name: "Sync now" });
		expect(connects).toStrictEqual([{ kind: "GITHUB", connectionId: 7, accessToken: "new-token" }]);
		expect(gitLabReads).toStrictEqual([]);

		await screen.findByText("123,456");
		await press(user, "Go to next page");
		await press(user, "Replace token");
		await user.type(screen.getByLabelText(label), "acme-token");
		await press(user, "Replace token");
		await screen.findByRole("button", { name: "Replacing token…" });
		try {
			await openInOtherWorkspace(router, 7);
			await waitFor(() => expect(otherPages).toStrictEqual(["0"]));
			expect(screen.queryByText("123,456")).toBeNull();
			expect(screen.queryByLabelText(label)).toBeNull();
			expect(screen.getByRole("button", { name: "Replace token" })).toHaveProperty(
				"disabled",
				false,
			);
		} finally {
			replaced.resolve();
			otherJobs.resolve();
		}
		await screen.findByText("No syncs yet");
		await waitFor(() => expect(queryClient.getQueryState(catalogKey)?.isInvalidated).toBe(true));
	});
});

/** Reads the status and the jobs of acme's connection again. */
async function refreshSync(queryClient: QueryClient) {
	const path = { workspaceSlug: "acme", connectionId: 7 };
	await reread(
		queryClient,
		syncStatusRead(path).queryKey,
		syncJobsKey(path),
		workspaceConnections("acme").queryKey,
	);
}

/** An active connection whose server queues a sync, and stops it on request. Each command waits for `state.reply`. */
function serveSyncRuns(kind: "GITHUB" | "GITLAB") {
	const { entry, status } = mockConnection(kind);
	const state = {
		job: undefined as Wire<SyncJob> | undefined,
		previous: [] as Wire<SyncJob>[],
		statusFailure: undefined as 403 | 503 | undefined,
		reply: Promise.resolve(),
		commands: [] as unknown[],
	};
	const api = "*/workspaces/acme/connections/7/sync";
	server.use(
		// The list reads how far each sync is from its connection, not from the sync status.
		http.get("*/workspaces/acme/connections", () => {
			const { job, statusFailure } = state;
			const active = job?.status === "PENDING" || job?.status === "RUNNING";
			const progress =
				statusFailure !== undefined || !job
					? undefined
					: {
							included: { total: 1, pending: 0, errored: 0, stale: 0 },
							activeJob: active ? { id: job.id, type: job.type, status: job.status } : undefined,
						};
			return HttpResponse.json(connectionsOf([toWire(entry)], progress));
		}),
		http.get(api, () => {
			const { job, previous, statusFailure } = state;
			if (statusFailure !== undefined) {
				return refused(statusFailure);
			}
			const active = job?.status === "PENDING" || job?.status === "RUNNING";
			return HttpResponse.json({
				...status,
				activeJob: active ? job : undefined,
				lastJob: active ? previous[0] : job,
			});
		}),
		http.get(`${api}/jobs`, ({ request }) => {
			const first = new URL(request.url).searchParams.get("page") === "0";
			const { job, previous } = state;
			return HttpResponse.json({
				content: first && job ? [job, ...previous] : previous,
				totalPages: 2,
			});
		}),
		http.post(`${api}/jobs`, async ({ request }) => {
			state.commands.push(await request.json());
			await state.reply;
			state.job = queuedJob;
			return HttpResponse.json(queuedJob, { status: 202 });
		}),
		http.patch(`${api}/jobs/:jobId`, async ({ params, request }) => {
			state.commands.push({ id: params.jobId, body: await request.json() });
			await state.reply;
			state.job = { ...(state.job ?? runningJob), cancelRequested: true };
			return HttpResponse.json(state.job, { status: 202 });
		}),
	);
	return { entry, state };
}

describe("a sync", () => {
	const followedRun = { name: /This run/u };

	it("is followed from its start to its end, announced once for each change, and canceled as the run that is shown", async () => {
		const { state } = serveSyncRuns("GITHUB");
		state.previous = [{ ...queuedJob, id: 50, status: "FAILED" }];
		const { queryClient } = renderRouteAtWithRouter(scmUrl);
		await screen.findByRole("button", { name: "Sync now" }, ROUTE_RENDER_WAIT);
		const live = screen.getByRole("status", { name: "Sync run status" });
		const announced: (string | null)[] = [];
		const observer = new MutationObserver(() => {
			announced.push(live.textContent);
		});
		observer.observe(live, { childList: true, subtree: true, characterData: true });
		const cancelReply = deferred();
		const user = userEvent.setup();
		try {
			await press(user, "Sync now");
			await screen.findByText("Sync queued");
			expect(screen.getByRole("link", { name: "Sync history" }).getAttribute("href")).toBe(
				`#${screen.getByRole("region", { name: "Sync history" }).id}`,
			);
			const row = await screen.findByRole("row", followedRun);
			expect(row.dataset.jobId).toBe("51");
			await press(user, "Go to next page");
			await screen.findByText("This run is outside this page.");
			expect(screen.queryByRole("row", followedRun)).toBeNull();
			await press(user, "Go to previous page");
			await screen.findByRole("row", followedRun);

			state.statusFailure = 503;
			await refreshSync(queryClient);
			await screen.findByText("Details could not load. Status unconfirmed.");
			state.statusFailure = undefined;
			state.job = runningJob;
			await press(user, "Retry");
			await screen.findByText("Sync in progress");
			expect(screen.queryByText(/Status unconfirmed/u)).toBeNull();
			expect(state.commands).toStrictEqual([{ type: "RECONCILIATION" }]);

			state.reply = cancelReply.promise;
			const cancel = screen.getByRole("button", { name: "Cancel sync" });
			await user.click(cancel);
			await expect(screen.findByRole("button", { name: "Canceling…" })).resolves.toBe(cancel);
			cancelReply.resolve();
			const stopping = "Still stopping; no new sync started";
			await screen.findByText(stopping);
			expect(state.commands.at(-1)).toStrictEqual({ id: "51", body: { cancelRequested: true } });

			const canceled = { ...queuedJob, status: "CANCELLED", cancelRequested: true } as const;
			state.job = canceled;
			await refreshSync(queryClient);
			await screen.findByText("Sync canceled");
			// The control leaves only when focus does, so a keyboard user keeps their place.
			expect(document.activeElement).toBe(cancel);
			expect(cancel.getAttribute("aria-disabled")).toBe("true");
			expect(announced).toStrictEqual([
				"Sync queued",
				"Sync in progress",
				stopping,
				"Sync canceled",
			]);

			state.previous = [canceled];
			state.job = {
				...runningJob,
				id: 52,
				trigger: "SCHEDULED",
				progress: { currentStep: "Syncing acme/web" },
			};
			await refreshSync(queryClient);
			await screen.findByText("Syncing acme/web");
			expect(screen.getByRole("row", followedRun).dataset.jobId).toBe("52");
			act(() => cancel.blur());
			await press(user, "Cancel sync");
			await screen.findByText(stopping);
			expect(state.commands.at(-1)).toStrictEqual({ id: "52", body: { cancelRequested: true } });
		} finally {
			cancelReply.resolve();
			observer.disconnect();
		}
	});

	it("says in the list how the sync of a connection stands, and follows the run in its level", async () => {
		const { state } = serveSyncRuns("GITLAB");
		const { queryClient } = renderRouteAtWithRouter(overviewUrl);
		const row = await screen.findByRole("link", { name: /acme-org/u }, ROUTE_RENDER_WAIT);
		state.statusFailure = 403;
		await refreshSync(queryClient);
		await within(row).findByText("Sync status not known");

		state.statusFailure = undefined;
		const stopping = { ...runningJob, cancelRequested: true };
		state.job = { ...stopping, type: "BACKFILL" };
		await refreshSync(queryClient);
		await within(row).findByText("Backfill running");
		state.job = queuedJob;
		await refreshSync(queryClient);
		await within(row).findByText("Reconciliation queued");

		await userEvent.setup().click(row);
		const level = within(await screen.findByRole("dialog", undefined, ROUTE_RENDER_WAIT));
		await level.findByText("Reconciliation queued", undefined, ROUTE_RENDER_WAIT);
		state.job = { ...queuedJob, status: "SUCCEEDED" };
		await refreshSync(queryClient);
		await level.findByText("Succeeded");
	});
});

/** An active Slack connection. A test changes what comes next on the returned entry. */
function mockSlackConnection() {
	const { entry } = mockConnection("GITHUB");
	Object.assign(entry, {
		kind: "SLACK",
		reference: exampleReference({ provider: "SLACK", kind: "tool", id: "7", title: "Slack" }),
		displayName: "Slack",
		disconnectEffects: DISCONNECT_EFFECTS.SLACK,
	});
	server.use(
		http.get("*/workspaces/:workspaceSlug/connections/:connectionId/channels", () =>
			HttpResponse.json({ channels: [] }),
		),
		http.get("*/workspaces/:workspaceSlug/connections/:connectionId/opt-outs", () =>
			HttpResponse.json([]),
		),
		http.get("*/workspaces/:workspaceSlug/connections/:connectionId/check", () =>
			HttpResponse.json({ accepted: true, missingPermissions: [] }),
		),
	);
	return entry;
}

const standupChannel: Wire<ConnectionChannel> = {
	nativeId: "C02ACTIVE002",
	channelId: "2",
	name: "team-standup",
	reference: exampleWireReference({
		provider: "SLACK",
		kind: "chat.channel",
		id: "C02ACTIVE002",
		nativeLabel: "#team-standup",
	}),
	state: "reading",
	consent: "active",
	consentAnnouncedAt: "2026-10-01T09:00:00Z",
	archived: false,
	readersNotice: "posted",
	can: ["pause", "end"],
	version: "2.1",
};
const designChannel: Wire<ConnectionChannel> = {
	...standupChannel,
	nativeId: "C03DESIGN03",
	channelId: "3",
	name: "team-design",
	reference: exampleWireReference({
		provider: "SLACK",
		kind: "chat.channel",
		id: "C03DESIGN03",
		nativeLabel: "#team-design",
	}),
	state: "waiting",
	consent: "pending",
	consentAnnouncedAt: undefined,
	can: ["activate", "end"],
	version: "3.1",
};

function showsNoChannel() {
	expect(screen.queryByRole("alertdialog")).toBeNull();
	expect(screen.queryByText("#team-standup")).toBeNull();
	expect(screen.queryByText("#team-design")).toBeNull();
}

describe("Slack", () => {
	it("replaces an unreadable token through one authorization, asks Slack what the new one may do, and disconnects on confirmation", async () => {
		const entry = mockSlackConnection();
		Object.assign(entry, {
			nextAction: "NONE",
			noActionReason: "PROBLEM",
			problem: { type: "CREDENTIAL_UNREADABLE", action: "RECONNECT" },
		});
		const scopes = serveRead("*/workspaces/acme/connections/7/check", {
			accepted: true,
			missingPermissions: [],
		});
		scopes.fail(503);
		// jsdom follows a hash change without loading a page.
		const authorization = new URL("#slack-authorize", window.location.href).href;
		const started = deferred();
		const connects: unknown[] = [];
		const versions: (string | null)[] = [];
		server.use(
			http.post(
				"*/workspaces/acme/connections",
				async ({ request }) => {
					connects.push(await request.json());
					return refused(503, "Slack is not configured.");
				},
				{ once: true },
			),
			http.post("*/workspaces/acme/connections", async ({ request }) => {
				connects.push(await request.json());
				await started.promise;
				return HttpResponse.json({
					nextAction: { type: "REDIRECT", url: authorization, expiresAt: "2026-12-01T09:10:00Z" },
				});
			}),
			http.delete("*/workspaces/acme/connections/7", ({ request }) => {
				versions.push(request.headers.get("If-Match"));
				Object.assign(entry, {
					connectionState: "DISCONNECTED",
					nextAction: "CONNECT",
					disconnectEffects: undefined,
				});
				return new HttpResponse(null, { status: 204 });
			}),
		);
		const { queryClient } = renderRouteAtWithRouter(slackUrl);
		const user = userEvent.setup();
		await screen.findByText("Token unreadable", undefined, ROUTE_RENDER_WAIT);
		expect(screen.queryByText("Connected")).toBeNull();
		await press(user, "Reconnect Slack");
		await screen.findByText("Slack is not configured.");
		await press(user, "Reconnect Slack");
		await press(user, "Redirecting to Slack…");
		started.resolve();
		try {
			await waitFor(() => expect(window.location.href).toBe(authorization));
		} finally {
			window.location.hash = "";
		}
		expect(connects).toStrictEqual([{ kind: "SLACK" }, { kind: "SLACK" }]);
		expect(versions).toStrictEqual([]);

		Object.assign(entry, SYNCS);
		await reread(queryClient, catalogKey);
		await screen.findByText("Permissions unknown");
		expect(screen.queryByText("Connected")).toBeNull();
		scopes.answer({ accepted: true, missingPermissions: ["reactions:write"] });
		await press(user, "Check connection");
		await screen.findByText("Permissions missing");
		screen.getByText("reactions:write");

		await press(user, "Disconnect Slack…");
		const dialog = await screen.findByRole("alertdialog", { name: "Disconnect Slack?" });
		within(dialog).getByText("Questions asked in Slack and their answers");
		expect(versions).toStrictEqual([]);
		await press(user, "Disconnect Slack");
		await screen.findByRole("button", { name: "Connect Slack workspace" });
		expect(versions).toStrictEqual(['"4"']);
	});

	it("removes the channel that was confirmed, and shows no channel after a refusal or in another workspace", async () => {
		const entry = mockSlackConnection();
		const catalog = serveRead("*/workspaces/acme/connections/catalog", [entry]);
		const channels = serveRead("*/workspaces/acme/connections/7/channels", {
			channels: [standupChannel, designChannel],
		});
		const firstRemoval = deferred();
		const removals: unknown[] = [];
		const changes: unknown[] = [];
		server.use(
			http.get("*/workspaces/:workspaceSlug/model-assignments", () => HttpResponse.json([])),
			http.get("*/workspaces/acme/connections/7/channels/:nativeId", () =>
				HttpResponse.json({
					channel: standupChannel,
					ending: { removes: [], keeps: ["The messages stay in Slack."] },
				}),
			),
			http.delete(
				"*/workspaces/acme/connections/7/channels/:nativeId",
				async ({ request, params }) => {
					removals.push([params.nativeId, new URL(request.url).searchParams.get("version")]);
					await firstRemoval.promise;
					return new HttpResponse(null, { status: 204 });
				},
			),
			http.patch(
				"*/workspaces/acme/connections/7/channels/:nativeId",
				async ({ request, params }) => {
					changes.push([params.nativeId, await request.json()]);
					return HttpResponse.json({ ...designChannel, consent: "activating" });
				},
			),
			// The activation dialog asks whether a model serves reviews.
			http.get("*/workspaces/acme/model-assignments", () => HttpResponse.json([])),
		);
		const channelsKey = connectionChannelsKey({ ...acme.path, connectionId: 7 });
		const { queryClient, router } = renderRouteAtWithRouter(slackUrl);
		const user = userEvent.setup();
		const openRemove = async (name: string) => {
			await press(user, `Remove… #${name}`);
			const dialog = await screen.findByRole("alertdialog", { name: `Remove #${name}?` });
			await within(dialog).findByText("The messages stay in Slack.");
		};
		try {
			await openRemove("team-standup");
			await press(user, "Remove");
			await screen.findByRole("button", { name: "Removing…" });
			await user.keyboard("{Escape}");
			screen.getByRole("alertdialog");

			channels.fail(403);
			await reread(queryClient, channelsKey);
			await screen.findByText("You do not have access to the channels");
			await confirmationCloses();
			showsNoChannel();
			channels.fail(503);
			await reread(queryClient, channelsKey);
			await screen.findByText("Couldn’t load the channels");
			showsNoChannel();

			channels.answer({ channels: [standupChannel, designChannel] });
			await reread(queryClient, channelsKey);
			await screen.findByRole("button", { name: "Remove… #team-design" });
			expect(screen.queryByRole("alertdialog")).toBeNull();
		} finally {
			firstRemoval.resolve();
		}
		expect(removals).toStrictEqual([["C02ACTIVE002", "2.1"]]);

		await press(user, "Activate… #team-design");
		await press(user, "Activate monitoring");
		await waitFor(() => expect(changes).toStrictEqual([["C03DESIGN03", { consent: "active" }]]));
		await confirmationCloses();

		catalog.fail(403);
		await reread(queryClient, catalogKey);
		await screen.findByText("You do not have access to the Slack connection");
		showsNoChannel();
		expect(screen.queryByRole("button", { name: "Add channels" })).toBeNull();
		catalog.fail(503);
		await reread(queryClient, catalogKey);
		await screen.findByText("Couldn’t load the Slack connection");
		showsNoChannel();

		catalog.answer([entry]);
		await reread(queryClient, catalogKey);
		await screen.findByRole("button", { name: "Remove… #team-design" });
		await openInOtherWorkspace(router, 7);
		await screen.findByText("No channels yet", undefined, ROUTE_RENDER_WAIT);
		showsNoChannel();
	});
});

describe("Outline", () => {
	it("connects, disconnects on confirmation, and carries no server or key into another workspace", async () => {
		const { entry } = mockConnection("GITHUB");
		const disconnected = {
			connectionState: "DISCONNECTED",
			nextAction: "CONNECT",
			disconnectEffects: undefined,
		} as const;
		Object.assign(entry, {
			kind: "OUTLINE",
			reference: exampleReference({ provider: "OUTLINE", kind: "tool", id: "7", title: "Outline" }),
			displayName: "Outline",
			...disconnected,
		});
		const connects: unknown[] = [];
		const versions: (string | null)[] = [];
		server.use(
			http.get("*/workspaces/:workspaceSlug/connections", () =>
				HttpResponse.json([
					{
						id: 7,
						kind: "OUTLINE",
						family: "DOCUMENTATION",
						reference: entry.reference,
						state: entry.connectionState,
						displayName: "Acme Wiki",
						createdAt: "2026-07-01T00:00:00Z",
						etag: '"4"',
					},
				]),
			),
			http.get("*/workspaces/:workspaceSlug/connections/:connectionId/collections", () =>
				HttpResponse.json({ collections: [] }),
			),
			http.get("*/workspaces/:workspaceSlug/connections/:connectionId/check", () =>
				HttpResponse.json({ accepted: true }),
			),
			http.post("*/workspaces/acme/connections", async ({ request }) => {
				connects.push(await request.json());
				Object.assign(entry, SYNCS, { disconnectEffects: DISCONNECT_EFFECTS.OUTLINE });
				return HttpResponse.json({
					connection: { id: 7, reference: entry.reference, kind: "OUTLINE", state: "ACTIVE" },
				});
			}),
			http.delete("*/workspaces/acme/connections/7", ({ request }) => {
				versions.push(request.headers.get("If-Match"));
				Object.assign(entry, disconnected);
				return new HttpResponse(null, { status: 204 });
			}),
		);
		const { router } = renderRouteAtWithRouter(outlineUrl);
		const user = userEvent.setup();
		const enter = async (apiKey: string) => {
			const serverUrl = await screen.findByLabelText("Server URL", undefined, ROUTE_RENDER_WAIT);
			expect(serverUrl).toHaveProperty("value", "");
			expect(screen.getByLabelText("API key")).toHaveProperty("value", "");
			await user.type(serverUrl, "https://o.test");
			await user.type(screen.getByLabelText("API key"), apiKey);
		};
		await enter("first-key");
		const level = screen.getByRole("dialog");
		// Before the connection exists, the level is the one step that connects.
		expect(placesOf(level)).toStrictEqual(["access"]);
		await press(user, "Connect Outline");
		const replacements = serve("put", "*/workspaces/acme/connections/7/token", signInAgain);
		// A key that works is one row after the collections, and its form opens on request.
		await press(user, "Replace key");
		await waitFor(() =>
			expect(placesOf(level)).toStrictEqual([
				"reads",
				"writes",
				"access",
				"history",
				"pause",
				"end",
			]),
		);
		await user.type(screen.getByLabelText("New API key"), "replacement-key");
		await press(user, "Replace key");
		await dismissConfirmAccess();
		await waitFor(() =>
			expect(document.activeElement).toBe(screen.getByRole("heading", { name: "API key" })),
		);
		expect(screen.queryByLabelText("New API key")).toBeNull();
		expect(replacements.requests).toHaveLength(1);
		await press(user, "Disconnect Outline…");
		expect(connects).toStrictEqual([
			{ kind: "OUTLINE", serverUrl: "https://o.test", apiKey: "first-key" },
		]);
		const dialog = await screen.findByRole("alertdialog", { name: "Disconnect Outline?" });
		await within(dialog).findByText("The list of mirrored collections");
		expect(versions).toStrictEqual([]);
		await press(user, "Disconnect Outline");
		await screen.findByRole("button", { name: "Connect Outline" });
		expect(versions).toStrictEqual(['"4"']);

		await enter("second-key");
		await openInOtherWorkspace(router, 7);
		await waitFor(() => {
			expect(screen.getByLabelText("API key")).toHaveProperty("value", "");
			expect(screen.getByLabelText("Server URL")).toHaveProperty("value", "");
		});
	});
});

/** One Outline connection with one collection that was read, and a key that Outline refuses now. */
function serveOutline(changes: Partial<IntegrationCatalogEntry>) {
	const { entry } = mockConnection("GITHUB");
	Object.assign(entry, {
		kind: "OUTLINE",
		reference: exampleReference({ provider: "OUTLINE", kind: "tool", id: "7", title: "Outline" }),
		displayName: "Outline",
		disconnectEffects: DISCONNECT_EFFECTS.OUTLINE,
		...changes,
	});
	server.use(
		http.get("*/workspaces/:workspaceSlug/connections", () =>
			HttpResponse.json([
				{
					id: 7,
					kind: "OUTLINE",
					family: "DOCUMENTATION",
					reference: entry.reference,
					state: "ACTIVE",
					displayName: "Acme Wiki",
					createdAt: "2026-07-01T00:00:00Z",
					etag: '"4"',
					problem: entry.problem,
				},
			]),
		),
		http.get("*/workspaces/:workspaceSlug/connections/:connectionId/collections", () =>
			HttpResponse.json({
				collections: [
					{
						nativeId: "col-1",
						collectionId: "col-1",
						name: "Engineering",
						state: "reading",
						can: ["pause", "end"],
						version: "1",
					},
				],
			}),
		),
		http.get("*/workspaces/:workspaceSlug/connections/:connectionId/check", () =>
			HttpResponse.json({ accepted: false }),
		),
	);
}

describe("an Outline key that waits for the admin", () => {
	it("puts a refused key before the collections, opens its form and claims no sync", async () => {
		serveOutline({
			nextAction: "NONE",
			noActionReason: "PROBLEM",
			problem: { type: "CREDENTIAL_REFUSED", action: "REPLACE_TOKEN" },
		});
		renderRouteAtWithRouter(outlineUrl);
		const dialog = await screen.findByRole("dialog", undefined, ROUTE_RENDER_WAIT);
		const level = within(dialog);
		await level.findByText("Outline no longer accepts this API key", undefined, ROUTE_RENDER_WAIT);
		await level.findAllByText("Engineering");
		await level.findByText("Reviews wait until the connection syncs again.");
		expect(placesOf(dialog)).toStrictEqual([
			"access",
			"reads",
			"writes",
			"history",
			"pause",
			"end",
		]);
		// The collection was read before Outline refused the key, so it does not say that it syncs.
		expect(level.queryByText("Active")).toBeNull();
		expect(level.queryByRole("button", { name: "Sync now" })).toBeNull();
		// The form stands open, and nothing closes it. The notice says the refusal once.
		level.getByLabelText("New API key");
		expect(level.queryByRole("button", { name: "Cancel" })).toBeNull();
		expect(level.queryByText("Outline no longer accepts this key")).toBeNull();
	});

	it("draws no place for the key while the Outline app is unavailable", async () => {
		serveOutline({ nextAction: "NONE", noActionReason: "APP_UNAVAILABLE" });
		renderRouteAtWithRouter(outlineUrl);
		const dialog = await screen.findByRole("dialog", undefined, ROUTE_RENDER_WAIT);
		const level = within(dialog);
		await level.findByText("The Outline app is unavailable", undefined, ROUTE_RENDER_WAIT);
		await level.findByRole("button", { name: "Disconnect Outline…" });
		expect(placesOf(dialog)).toStrictEqual(["history", "pause", "end"]);
		expect(level.queryByRole("heading", { name: "API key" })).toBeNull();
	});
});

function serveTwoConnections() {
	const { entry, status } = mockConnection("GITHUB");
	const second = {
		...entry,
		connectionId: 8,
		displayName: "Second GitHub",
		reference: exampleReference({
			provider: "GITHUB",
			kind: "tool",
			id: "8",
			title: "Second GitHub",
			sourceKey: "GitHub/8",
		}),
	};
	const reads: string[] = [];
	server.use(
		http.get("*/workspaces/acme/connections/catalog", () => HttpResponse.json([entry, second])),
		http.get("*/workspaces/acme/connections", () =>
			HttpResponse.json(connectionsOf([toWire(entry), toWire(second)])),
		),
		http.get("*/workspaces/acme/connections/:connectionId/sync", ({ params }) => {
			reads.push(String(params.connectionId));
			const selected = params.connectionId === "8" ? second : entry;
			return HttpResponse.json({
				...status,
				connectionId: selected.connectionId,
				reference: selected.reference,
			});
		}),
	);
	return reads;
}

describe("the projects of a GitLab connection", () => {
	it("reads again on Retry after a failed first read, and keeps the rows of a later one", async () => {
		const user = userEvent.setup();
		mockConnection("GITLAB");
		const projects = serveRead(projectsUrl, { newProjects: false, projects: [] });
		projects.fail(503);
		const { queryClient } = renderRouteAtWithRouter(scmUrl);
		await screen.findByText("Couldn’t load the projects", undefined, ROUTE_RENDER_WAIT);

		projects.answer({ newProjects: false, projects: [project] });
		await user.click(screen.getByRole("button", { name: /retry|try again/iu }));
		await screen.findByRole("button", { name: "Pause acme/api" }, ROUTE_RENDER_WAIT);

		projects.fail(503);
		await reread(queryClient, projectKey);
		await screen.findByText("Couldn’t refresh projects", undefined, ROUTE_RENDER_WAIT);
		screen.getByRole("button", { name: "Pause acme/api" });
	});
});
