import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http, type PathParams } from "msw";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { toast } from "@/lib/toast";

import {
	getOutlineApiKeyStatusQueryKey,
	listOutlineCollectionsQueryKey,
} from "@/api/@tanstack/react-query.gen";
import type { IntegrationCatalogEntry } from "@/api/types.gen";
import { useOutlineIntegration } from "@/areas/connections/hooks/use-outline-integration";
import { SyncLivenessProvider } from "@/areas/connections/hooks/use-sync-liveness";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Skeleton } from "@/components/ui/skeleton";
import { server } from "@/mocks/server";
import { type Deferred, deferred } from "@/test/async";

import { OutlineCollectionsSection } from "./outline/OutlineCollectionsSection";
import { OutlineConnectCard } from "./outline/OutlineConnectCard";
import { WorkspaceConnectionStateNotice } from "./WorkspaceConnectionStateNotice";
import { WorkspaceSyncResourcesTable } from "./WorkspaceSyncResourcesTable";
import { WorkspaceSyncStatusHeader } from "./WorkspaceSyncStatusHeader";

vi.mock("@/lib/toast", () => ({
	toast: { success: vi.fn(), info: vi.fn(), error: vi.fn() },
}));

function renderContainer({ livePushUnavailable = false } = {}) {
	const queryClient = new QueryClient({
		defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
	});
	const { unmount } = render(
		<QueryClientProvider client={queryClient}>
			<SyncLivenessProvider livePushUnavailable={livePushUnavailable}>
				<OutlineIntegrationTestContainer />
			</SyncLivenessProvider>
		</QueryClientProvider>,
	);
	return { queryClient, unmount };
}

function OutlineIntegrationTestContainer() {
	const outline = useOutlineIntegration("demo");
	if (outline.isLoading) {
		return <Skeleton className="h-48 w-full" />;
	}
	if (outline.connectionsError) {
		return (
			<QueryErrorAlert
				error={outline.connectionsError}
				title="We could not load the Outline connection"
				{...outline.connectionsRetry}
			/>
		);
	}
	return (
		<>
			{outline.tokenState.status === "error" && (
				<QueryErrorAlert
					error={outline.tokenState.error}
					title="We could not verify the Outline key"
					pending={outline.tokenState.pending}
					onRetry={outline.tokenState.onRetry}
				/>
			)}
			{outline.hasConnection && (
				<WorkspaceConnectionStateNotice
					problem={outline.problem}
					kind="OUTLINE"
					displayName="Outline"
				/>
			)}
			{outline.hasConnection && (
				<WorkspaceSyncStatusHeader label="Outline" {...outline.syncStatusHeaderProps} />
			)}
			<OutlineConnectCard {...outline.connectCardProps} />
			{outline.collectionsProps && <OutlineCollectionsSection {...outline.collectionsProps} />}
		</>
	);
}

const activeOutlineConnection = {
	id: 7,
	kind: "OUTLINE",
	state: "ACTIVE",
	family: "DOCUMENTATION",
	displayName: "Acme Wiki",
	etag: '"1"',
};

const engineering = {
	id: 1,
	collectionId: "col-eng",
	name: "Engineering",
	urlId: "engineering-4nZ3x",
	color: "#4E5C6E",
	state: "ENABLED",
	syncStatus: "COMPLETE",
	documentCount: 12,
	lastSyncedAt: "2026-07-01T00:00:00Z",
	createdAt: "2026-06-01T00:00:00Z",
};

/**
 * The same collection as the sync API reports it: one Documents class with its own watermark. This is
 * the only place the document count and freshness are rendered — the management row prints neither, so
 * the two surfaces cannot show different numbers for one fact.
 */
const engineeringResource = [
	{
		id: 1,
		externalId: "col-eng",
		name: "Engineering",
		type: "COLLECTION",
		state: "COMPLETE",
		lastSyncedAt: "2026-07-01T00:00:00Z",
		freshness: "UNKNOWN",
		itemCount: 12,
		counts: [
			{
				key: "documents",
				label: "Documents",
				count: 12,
				lastSyncedAt: "2026-07-01T00:00:00Z",
			},
		],
	},
];

const healthyStatus = {
	connectionId: 7,
	connectionState: "ACTIVE",
	kind: "OUTLINE",
	health: "HEALTHY",
	webhookRegistered: true,
	lastSuccessfulSyncAt: "2026-07-01T00:00:00Z",
	freshness: "UNKNOWN",
	resourceCounts: { total: 1, errored: 0 },
};

const runningJob = {
	id: 1,
	type: "RECONCILIATION",
	trigger: "MANUAL",
	status: "RUNNING",
	cancelRequested: false,
	createdAt: "2026-07-01T00:00:00Z",
};

const healthyToken = {
	accepted: true,
	name: "Hephaestus mirror",
	last4: "9f2c",
	lastActiveAt: "2026-07-01T00:00:00Z",
};

function serveCatalog(
	next: Pick<IntegrationCatalogEntry, "nextAction"> & Partial<IntegrationCatalogEntry>,
) {
	return http.get("*/workspaces/demo/connections/catalog", () =>
		HttpResponse.json([
			{
				kind: "OUTLINE",
				displayName: "Outline",
				managedAtProvider: false,
				credentialsStored: next.nextAction === "SYNC",
				...next,
			} satisfies IntegrationCatalogEntry,
		]),
	);
}

function useConnectedHandlers(collectionsRef: { current: unknown[] }) {
	server.use(
		serveCatalog({ nextAction: "SYNC", connectionId: 7, connectionState: "ACTIVE" }),
		http.get("*/workspaces/demo/connections", () => HttpResponse.json([activeOutlineConnection])),
		http.get("*/workspaces/demo/connections/7/sync", () => HttpResponse.json(healthyStatus)),
		http.get("*/workspaces/demo/connections/outline/api-key", () =>
			HttpResponse.json(healthyToken),
		),
		http.get("*/workspaces/demo/outline/collections", () =>
			HttpResponse.json(collectionsRef.current),
		),
		http.get("*/workspaces/demo/connections/7/sync/resources", () =>
			HttpResponse.json(engineeringResource),
		),
	);
}

beforeEach(() => {
	vi.clearAllMocks();
	// This instance has enabled Outline, so the card offers its connect form.
	server.use(serveCatalog({ nextAction: "CONNECT" }));
});

describe("Outline integration — connect", () => {
	const detail = "Outline refused this key.";

	async function submitKey() {
		const response = deferred<Response>();
		server.use(
			http.get("*/workspaces/demo/connections", () => HttpResponse.json([])),
			http.post("*/workspaces/demo/connections", async () => response.promise),
		);
		const { unmount } = renderContainer();
		fireEvent.input(await screen.findByLabelText("API key"), { target: { value: "ol_api_test" } });
		fireEvent.change(screen.getByLabelText(/server url/iu), {
			target: { value: "https://wiki.acme.dev" },
		});
		fireEvent.click(screen.getByRole("button", { name: "Connect Outline" }));
		await screen.findByRole("button", { name: /Connecting/u });
		return {
			unmount,
			refuse: () => response.resolve(HttpResponse.json({ status: 400, detail }, { status: 400 })),
		};
	}

	it("reports a refused key once in the form", async () => {
		const { refuse } = await submitKey();
		const alert = screen.getByRole("alert");
		refuse();
		await within(alert).findByText(detail);
		expect(toast.error).not.toHaveBeenCalled();
	});

	it("reports a refused key in a toast after the admin leaves", async () => {
		const { unmount, refuse } = await submitKey();
		unmount();
		refuse();
		await waitFor(() =>
			expect(toast.error).toHaveBeenCalledWith("We could not connect Outline", {
				description: detail,
			}),
		);
	});

	it("connects with server URL + token only (no allow-list field) and flips to the connected state", async () => {
		let connections: unknown[] = [];
		let connectBody: unknown;
		server.use(
			http.get("*/workspaces/demo/connections", () => HttpResponse.json(connections)),
			http.post("*/workspaces/demo/connections", async ({ request }) => {
				connectBody = await request.json();
				connections = [activeOutlineConnection];
				server.use(
					serveCatalog({ nextAction: "SYNC", connectionId: 7, connectionState: "ACTIVE" }),
				);
				return HttpResponse.json({ connection: activeOutlineConnection }, { status: 201 });
			}),
			http.get("*/workspaces/demo/connections/7/sync", () =>
				HttpResponse.json({
					connectionId: 7,
					connectionState: "ACTIVE",
					kind: "OUTLINE",
					health: "HEALTHY",
					webhookRegistered: true,
					resourceCounts: { total: 0, errored: 0 },
				}),
			),
			http.get("*/workspaces/demo/connections/outline/api-key", () =>
				HttpResponse.json(healthyToken),
			),
			http.get("*/workspaces/demo/outline/collections", () => HttpResponse.json([])),
		);

		renderContainer();

		await screen.findByLabelText("API key");
		expect(screen.queryByLabelText(/allow-list/iu)).toBeNull();
		expect(screen.queryByLabelText(/collections/iu)).toBeNull();

		// The server URL starts EMPTY: a prefilled cloud URL would send a self-hoster's key to
		// Outline Cloud if they only pasted the key. Connect stays disabled until it is typed.
		const serverUrl = screen.getByLabelText<HTMLInputElement>(/server url/iu);
		expect(serverUrl.value).toBe("");
		fireEvent.input(screen.getByLabelText("API key"), {
			target: { value: "ol_api_secret" },
		});
		expect(
			screen.getByRole<HTMLButtonElement>("button", { name: /connect outline/iu }).disabled,
		).toBe(true);

		fireEvent.change(serverUrl, { target: { value: "https://wiki.acme.dev" } });
		fireEvent.click(screen.getByRole("button", { name: /connect outline/iu }));

		await waitFor(() =>
			expect(connectBody).toStrictEqual({
				kind: "OUTLINE",
				serverUrl: "https://wiki.acme.dev",
				apiKey: "ol_api_secret",
			}),
		);

		// The invalidated connections query refetches → the card flips to connected, showing written
		// copy ("Outline connected") and the Sync control, not a raw status token.
		await screen.findByText(/outline connected/iu);
		await screen.findByRole("button", { name: /sync now/iu });
		expect(toast.success).toHaveBeenCalledWith("Outline connected");
	});
});

describe("Outline integration — add-collection round trip", () => {
	it("registers a picked candidate, disables already-mirrored entries, and shows the new row", async () => {
		const architecture = {
			...engineering,
			id: 2,
			collectionId: "col-arch",
			name: "Architecture Decisions",
			urlId: "adr-9kQ2p",
			syncStatus: "PENDING",
			documentCount: 0,
			lastSyncedAt: undefined,
		};
		const collectionsRef = { current: [engineering] as unknown[] };
		let registerBody: unknown;
		useConnectedHandlers(collectionsRef);
		server.use(
			http.get("*/workspaces/demo/outline/collections/candidates", () =>
				HttpResponse.json([
					{ collectionId: "col-eng", name: "Engineering", alreadyMirrored: true },
					{ collectionId: "col-arch", name: "Architecture Decisions", alreadyMirrored: false },
				]),
			),
			http.post("*/workspaces/demo/outline/collections", async ({ request }) => {
				registerBody = await request.json();
				collectionsRef.current = [engineering, architecture];
				return HttpResponse.json(architecture, { status: 201 });
			}),
		);

		renderContainer();
		await screen.findByText("Engineering");

		fireEvent.click(screen.getByRole("button", { name: /add collection/iu }));
		const dialog = await screen.findByRole("dialog");

		const mirrored = await within(dialog).findByRole("option", { name: /engineering/iu });
		expect(mirrored.getAttribute("aria-disabled")).toBe("true");

		fireEvent.click(within(dialog).getByRole("option", { name: /architecture decisions/iu }));
		fireEvent.click(within(dialog).getByRole("button", { name: /add 1 collection/iu }));

		await waitFor(() => expect(registerBody).toStrictEqual({ collectionId: "col-arch" }));

		await screen.findByText("Architecture Decisions");
	});
});

describe("Outline integration — pause / resume", () => {
	it("pauses via the row menu and reflects the refetched PAUSED state, then resumes", async () => {
		const collectionsRef = { current: [engineering] as unknown[] };
		const patchBodies: unknown[] = [];
		useConnectedHandlers(collectionsRef);
		server.use(
			http.patch<PathParams, { state: string }>(
				"*/workspaces/demo/outline/collections/:collectionId",
				async ({ request, params }) => {
					const body = await request.json();
					patchBodies.push({ collectionId: params.collectionId, ...body });
					// The handler echoes the row's new state, so only a real refetch can move the UI.
					const next = { ...engineering, state: body.state };
					collectionsRef.current = [next];
					return HttpResponse.json(next);
				},
			),
		);

		renderContainer();
		await screen.findByText("Engineering");

		fireEvent.click(screen.getByRole("button", { name: /actions for engineering/iu }));
		fireEvent.click(await screen.findByRole("menuitem", { name: /^pause$/iu }));

		await waitFor(() =>
			expect(patchBodies).toContainEqual({ collectionId: "col-eng", state: "PAUSED" }),
		);
		await screen.findByText("Paused");

		fireEvent.click(screen.getByRole("button", { name: /actions for engineering/iu }));
		fireEvent.click(await screen.findByRole("menuitem", { name: /^resume$/iu }));

		await waitFor(() =>
			expect(patchBodies).toContainEqual({ collectionId: "col-eng", state: "ENABLED" }),
		);
		await screen.findByText("Mirroring");
	});
});

describe("Outline integration — remove with confirm", () => {
	it("states the erase in the confirm copy, deletes, and refetches to the empty state", async () => {
		const collectionsRef = { current: [engineering] as unknown[] };
		let deletedId: string | undefined;
		useConnectedHandlers(collectionsRef);
		server.use(
			http.delete("*/workspaces/demo/outline/collections/:collectionId", ({ params }) => {
				deletedId = String(params.collectionId);
				collectionsRef.current = [];
				return new HttpResponse(null, { status: 204 });
			}),
		);

		renderContainer();
		await screen.findByText("Engineering");

		fireEvent.click(screen.getByRole("button", { name: /actions for engineering/iu }));
		fireEvent.click(await screen.findByRole("menuitem", { name: /remove and erase/iu }));

		const dialog = await screen.findByRole("alertdialog");
		// Nothing is deleted until the confirm — and the copy must state the mirror erase.
		expect(deletedId).toBeUndefined();
		expect(dialog.textContent).toMatch(
			/permanently erases all 12 mirrored documents\s+from Hephaestus/iu,
		);

		fireEvent.click(within(dialog).getByRole("button", { name: /remove and erase/iu }));

		await waitFor(() => expect(deletedId).toBe("col-eng"));
		await screen.findByText(/no collections mirrored yet/iu);
		expect(toast.success).toHaveBeenCalledWith(
			"Collection removed and its mirrored documents erased",
		);
	});
});

describe("Outline integration — sync now", () => {
	it("fires the reconcile trigger and confirms with a toast", async () => {
		const collectionsRef = { current: [engineering] as unknown[] };
		let syncRequestBody: unknown;
		useConnectedHandlers(collectionsRef);
		server.use(
			http.post("*/workspaces/demo/connections/7/sync/jobs", async ({ request }) => {
				syncRequestBody = await request.json();
				return HttpResponse.json(runningJob);
			}),
		);

		renderContainer();
		const syncButton = await screen.findByRole<HTMLButtonElement>("button", { name: /sync now/iu });
		await waitFor(() => expect(syncButton.disabled).toBe(false));
		fireEvent.click(syncButton);

		await waitFor(() => expect(syncRequestBody).toStrictEqual({ type: "RECONCILIATION" }));
		await waitFor(() => expect(toast.info).toHaveBeenCalledWith("Sync in progress"));
	});
});

describe("Outline integration — token lifecycle", () => {
	it("surfaces token status failures and offers a retry", async () => {
		const collectionsRef = { current: [engineering] as unknown[] };
		useConnectedHandlers(collectionsRef);
		server.use(
			http.get("*/workspaces/demo/connections/outline/api-key", () =>
				HttpResponse.json(
					{ title: "Bad Gateway", status: 502, detail: "Outline did not respond" },
					{ status: 502 },
				),
			),
		);

		renderContainer();

		await screen.findByText(/we could not verify the outline key/iu);
		screen.getByRole("button", { name: /retry/iu });
	});

	it.each([
		{ accepted: true, verdict: /outline accepts this key/iu },
		{ accepted: false, verdict: /outline no longer accepts this key/iu },
	])(
		"withdraws the last answer about the key ($accepted) while a new check fails",
		async ({ accepted, verdict }) => {
			useConnectedHandlers({ current: [engineering] });
			const token = "*/workspaces/demo/connections/outline/api-key";
			const answer = http.get(token, () => HttpResponse.json({ accepted }));
			const outage = http.get(token, () =>
				HttpResponse.json({ title: "Bad Gateway", status: 502 }, { status: 502 }),
			);
			server.use(answer);
			const { queryClient } = renderContainer();
			await screen.findByText(verdict);

			server.use(outage);
			await act(async () =>
				queryClient.invalidateQueries({
					queryKey: getOutlineApiKeyStatusQueryKey({ path: { workspaceSlug: "demo" } }),
				}),
			);
			await screen.findByText(/we could not verify the outline key/iu);
			expect(screen.queryByText(verdict)).toBeNull();

			server.use(answer);
			fireEvent.click(screen.getByRole("button", { name: /retry/iu }));
			await screen.findByText(verdict);
			expect(screen.queryByText(/we could not verify the outline key/iu)).toBeNull();
		},
	);

	it("surfaces a rejected token as a destructive alert instead of a healthy-looking card", async () => {
		const collectionsRef = { current: [engineering] as unknown[] };
		useConnectedHandlers(collectionsRef);
		server.use(
			http.get("*/workspaces/demo/connections/outline/api-key", () =>
				HttpResponse.json({ accepted: false }),
			),
		);

		renderContainer();

		await screen.findByText(/outline no longer accepts this key/iu);
		expect(screen.queryByText(/outline accepts this key/iu)).toBeNull();
	});

	it("explains a refusal that the server recorded once, with the field that fixes it", async () => {
		useConnectedHandlers({ current: [engineering] });
		server.use(
			http.get("*/workspaces/demo/connections", () =>
				HttpResponse.json([
					{
						...activeOutlineConnection,
						problem: { type: "CREDENTIAL_REFUSED", action: "REPLACE_TOKEN" },
					},
				]),
			),
			http.get("*/workspaces/demo/connections/outline/api-key", () =>
				HttpResponse.json({ accepted: false }),
			),
		);

		const { queryClient } = renderContainer();

		await screen.findByText("Outline no longer accepts this API key");
		screen.getByText(/enter a new key under replace api key/iu);
		screen.getByLabelText("Replace API key");
		await waitFor(() =>
			expect(
				queryClient.getQueryData(
					getOutlineApiKeyStatusQueryKey({ path: { workspaceSlug: "demo" } }),
				),
			).toMatchObject({ accepted: false }),
		);
		await waitFor(() => expect(queryClient.isFetching()).toBe(0));
		expect(screen.getAllByText(/no longer accepts/iu)).toHaveLength(1);
	});

	it("replaces the key on the connection it has, without a disconnect", async () => {
		const collectionsRef = { current: [engineering] as unknown[] };
		useConnectedHandlers(collectionsRef);
		const replaced: unknown[] = [];
		let disconnects = 0;
		server.use(
			http.put("*/workspaces/demo/connections/7/token", async ({ request }) => {
				replaced.push(await request.json());
				const replacedToken = { ...healthyToken, last4: "c0de" };
				server.use(
					http.get("*/workspaces/demo/connections/outline/api-key", () =>
						HttpResponse.json(replacedToken),
					),
				);
				return new HttpResponse(null, { status: 204 });
			}),
			http.delete("*/workspaces/demo/connections/7", () => {
				disconnects += 1;
				return new HttpResponse(null, { status: 204 });
			}),
		);

		renderContainer();

		await userEvent.type(await screen.findByLabelText("Replace API key"), "ol_api_new");
		await userEvent.click(screen.getByRole("button", { name: "Replace key" }));

		await screen.findByText(/…c0de/u);
		expect(replaced).toStrictEqual([{ token: "ol_api_new" }]);
		expect(disconnects).toBe(0);
		expect(screen.getByLabelText<HTMLInputElement>("Replace API key").value).toBe("");
	});

	it("shows the answer about the new key when the first answer about the old one comes late", async () => {
		useConnectedHandlers({ current: [engineering] as unknown[] });
		const oldAnswer = deferred();
		server.use(
			http.get("*/workspaces/demo/connections/outline/api-key", async () => {
				await oldAnswer.promise;
				return HttpResponse.json(healthyToken);
			}),
			http.put("*/workspaces/demo/connections/7/token", () => {
				server.use(
					http.get("*/workspaces/demo/connections/outline/api-key", () =>
						HttpResponse.json({ ...healthyToken, last4: "c0de" }),
					),
				);
				return new HttpResponse(null, { status: 204 });
			}),
		);

		renderContainer();

		await userEvent.type(await screen.findByLabelText("Replace API key"), "ol_api_new");
		await userEvent.click(screen.getByRole("button", { name: "Replace key" }));

		await screen.findByText(/…c0de/u);
		oldAnswer.resolve();
		await waitFor(() =>
			expect(screen.getByLabelText<HTMLInputElement>("Replace API key").value).toBe(""),
		);
		screen.getByText(/…c0de/u);
	});

	it("keeps the key it has and says why when the server refuses the new one", async () => {
		const collectionsRef = { current: [engineering] as unknown[] };
		useConnectedHandlers(collectionsRef);
		server.use(
			http.put("*/workspaces/demo/connections/7/token", () =>
				HttpResponse.json(
					{
						title: "Unprocessable Content",
						status: 422,
						detail:
							"This key belongs to another Outline workspace. Use a key of the connected Outline workspace.",
					},
					{ status: 422 },
				),
			),
		);

		renderContainer();

		await userEvent.type(await screen.findByLabelText("Replace API key"), "ol_api_foreign");
		await userEvent.click(screen.getByRole("button", { name: "Replace key" }));

		await screen.findByText(
			"This key belongs to another Outline workspace. Use a key of the connected Outline workspace.",
		);
		screen.getByText(/…9f2c/u);
	});

	it("names the token and its last4 when Outline lets the key list itself", async () => {
		const collectionsRef = { current: [engineering] as unknown[] };
		useConnectedHandlers(collectionsRef);

		renderContainer();

		await screen.findByText(/outline accepts this key/iu);
		screen.getByText(/Hephaestus mirror/u);
		screen.getByText(/…9f2c/u);
	});
});

describe("Outline integration — a server at a new address", () => {
	it("says how to connect there while the old address does not answer, and what still holds it up", async () => {
		useConnectedHandlers({ current: [engineering] });
		const waiting =
			"Hephaestus is still removing its webhook from the previous Outline address. This can take up to an hour. Then connect again.";
		let asked: unknown;
		server.use(
			http.get("*/workspaces/demo/connections/outline/api-key", () =>
				HttpResponse.json({ title: "Bad Gateway", status: 502 }, { status: 502 }),
			),
			http.delete("*/workspaces/demo/connections/7", () => {
				server.use(
					serveCatalog({
						nextAction: "CONNECT",
						connectionId: 7,
						connectionState: "DISCONNECTED",
					}),
					http.get("*/workspaces/demo/connections", () => HttpResponse.json([])),
				);
				return new HttpResponse(null, { status: 204 });
			}),
			http.post("*/workspaces/demo/connections", async ({ request }) => {
				asked = await request.json();
				return HttpResponse.json(
					{ title: "Conflict", status: 409, detail: waiting },
					{ status: 409 },
				);
			}),
		);
		renderContainer();
		const user = userEvent.setup();

		await screen.findByText("We could not verify the Outline key");
		screen.getByText(
			/first ask your instance operator to approve it and to keep the old one approved/u,
		);
		await user.click(screen.getByRole("button", { name: "Disconnect Outline…" }));
		const dialog = within(await screen.findByRole("alertdialog"));
		await user.click(dialog.getByRole("button", { name: "Disconnect Outline" }));

		await user.type(await screen.findByLabelText("Server URL"), "https://new.example.com");
		expect(screen.queryByText(/If your Outline has a new address/u)).toBeNull();
		await user.type(screen.getByLabelText("API key"), "ol_api_new");
		await user.click(screen.getByRole("button", { name: "Connect Outline" }));

		await screen.findByText(waiting);
		expect(asked).toMatchObject({ kind: "OUTLINE", serverUrl: "https://new.example.com" });
	});
});

describe("Outline integration — with live push down, polling keeps a running sync honest", () => {
	beforeEach(() => {
		vi.useFakeTimers();
	});
	afterEach(() => {
		vi.useRealTimers();
	});

	// With the SSE stream down, polling is the freshness channel and must be fast: the 5s poll clears
	// a running job that has since settled. Polling doesn't halt at settle — it drops to the 60s idle
	// cadence — so this asserts the running state clears, not that refetching stops. Fake timers keep
	// it deterministic and off the wall clock.
	it("clears a settled job on the fast 5s poll while the live stream is down", async () => {
		const collectionsRef = { current: [engineering] as unknown[] };
		let statusReads = 0;
		useConnectedHandlers(collectionsRef);
		const SYNC_STATUS = "*/workspaces/demo/connections/7/sync";
		server.use(
			http.get(
				SYNC_STATUS,
				() => {
					statusReads += 1;
					return HttpResponse.json({ ...healthyStatus, activeJob: runningJob });
				},
				{ once: true },
			),
			http.get(SYNC_STATUS, () => {
				statusReads += 1;
				return HttpResponse.json({ ...healthyStatus, activeJob: undefined });
			}),
		);

		renderContainer({ livePushUnavailable: true });

		// Flush the mount fetches: the shared header's WorkspaceActiveJobProgress narrates the running reconcile.
		await act(async () => {
			await vi.advanceTimersByTimeAsync(50);
		});
		screen.getByText(/reconciliation running/iu);

		// No user interaction, no invalidation — only the 5s refetchInterval can clear this.
		await act(async () => {
			await vi.advanceTimersByTimeAsync(5000);
		});
		expect(screen.queryByText(/reconciliation running/iu)).toBeNull();
		expect(statusReads).toBeGreaterThanOrEqual(2);
	});
});

/**
 * The shared `WorkspaceSyncResourcesTable`, driven by the one hook. Rendered on its own here because it and
 * the management card name the same collection — the count and freshness are printed once, by
 * this one, so they cannot disagree.
 */
function LedgerContainer() {
	const outline = useOutlineIntegration("demo");
	return outline.hasConnection ? (
		<WorkspaceSyncResourcesTable {...outline.syncResourcesProps} />
	) : null;
}

function renderLedger() {
	const queryClient = new QueryClient({
		defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
	});
	return render(
		<QueryClientProvider client={queryClient}>
			<SyncLivenessProvider livePushUnavailable={false}>
				<LedgerContainer />
			</SyncLivenessProvider>
		</QueryClientProvider>,
	);
}

describe("Outline integration — per-collection sync ledger", () => {
	it("mounts the shared ledger for the Outline connection with its Documents column and freshness", async () => {
		const collectionsRef = { current: [engineering] as unknown[] };
		useConnectedHandlers(collectionsRef);

		renderLedger();

		// The class column is Outline's own, and the count comes from the sync API — not from the
		// collections list the management card reads.
		await screen.findByRole("columnheader", { name: "Documents" });
		expect(screen.queryByRole("columnheader", { name: "Issues" })).toBeNull();
		await screen.findByText("Engineering");
		screen.getByText("12");
		// The freshness column exists here and nowhere else on the page.
		screen.getByRole("columnheader", { name: "Last synced" });
	});
});

const COLLECTIONS_FAILURE = {
	403: "You cannot manage this workspace's Outline collections.",
	503: "Outline is temporarily unavailable.",
} as const;

/**
 * Serves the managed collections. Each GET answers with the status the test last chose, after any
 * hold. A DELETE waits for its own answer, and only a completed DELETE removes the row it names.
 */
function serveManagedCollections(
	rows: (typeof engineering)[],
	removalAnswers: Deferred<void>[] = [],
) {
	const served = {
		rows,
		status: 200 as 200 | 403 | 503,
		hold: undefined as Promise<void> | undefined,
		reads: 0,
		removals: [] as { workspaceSlug: string; collectionId: string }[],
	};
	server.use(
		http.get("*/workspaces/demo/outline/collections", async () => {
			served.reads += 1;
			await served.hold;
			const { status } = served;
			return status === 200
				? HttpResponse.json(served.rows)
				: HttpResponse.json(
						{ status, title: "Outline read failed", detail: COLLECTIONS_FAILURE[status] },
						{ status },
					);
		}),
		http.delete(
			"*/workspaces/:workspaceSlug/outline/collections/:collectionId",
			async ({ params }) => {
				const answer = removalAnswers[served.removals.length];
				const collectionId = String(params.collectionId);
				served.removals.push({ workspaceSlug: String(params.workspaceSlug), collectionId });
				await answer?.promise;
				served.rows = served.rows.filter((row) => row.collectionId !== collectionId);
				return new HttpResponse(null, { status: 204 });
			},
		),
	);
	return served;
}

/** Reads the managed collections again through their own key, as a finished sync run does. */
async function rereadCollections(queryClient: QueryClient) {
	await act(async () => {
		await queryClient.invalidateQueries({
			queryKey: listOutlineCollectionsQueryKey({ path: { workspaceSlug: "demo" } }),
		});
	});
}

async function openRemove(user: ReturnType<typeof userEvent.setup>, name: string) {
	await user.click(await screen.findByRole("button", { name: `Actions for ${name}` }));
	await user.click(await screen.findByRole("menuitem", { name: "Remove and erase…" }));
	return screen.findByRole("alertdialog", { name: `Remove “${name}” and erase its mirror?` });
}

describe("Outline integration — managed collections read and Remove", () => {
	const decisions = {
		...engineering,
		id: 2,
		collectionId: "col-arch",
		name: "Architecture Decisions",
		urlId: "adr-9kQ2p",
		documentCount: 4,
	};

	it("closes a refused collection's Remove and does not reopen it when the collections read again", async () => {
		useConnectedHandlers({ current: [engineering] });
		const collections = serveManagedCollections([engineering]);
		const { queryClient } = renderContainer();
		const user = userEvent.setup();
		const removal = await openRemove(user, "Engineering");
		expect(removal.textContent).toMatch(/all 12 mirrored documents/u);
		const readsBefore = collections.reads;

		collections.status = 403;
		await rereadCollections(queryClient);
		expect(collections.reads).toBe(readsBefore + 1);
		await screen.findByText("You do not have access to the mirrored collections");
		await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());
		expect(screen.queryByText("Engineering")).toBeNull();
		expect(screen.queryByRole("button", { name: "Retry" })).toBeNull();

		collections.status = 503;
		await rereadCollections(queryClient);
		await screen.findByText("We could not load the mirrored collections");
		expect(screen.queryByText("Engineering")).toBeNull();
		expect(screen.queryByText("The mirrored collections may be out of date")).toBeNull();
		expect(screen.queryByRole("alertdialog")).toBeNull();

		collections.status = 200;
		collections.rows = [{ ...engineering, documentCount: 40 }];
		await user.click(screen.getByRole("button", { name: "Retry" }));
		await screen.findByText("Engineering");
		expect(screen.queryByRole("alertdialog")).toBeNull();
		expect(collections.reads).toBe(readsBefore + 3);

		const reopened = await openRemove(user, "Engineering");
		expect(reopened.textContent).toMatch(/all 40 mirrored documents/u);
		expect(collections.removals).toStrictEqual([]);
	});

	it("keeps the listed collections and an open Remove through a failed refresh, then retries", async () => {
		useConnectedHandlers({ current: [engineering] });
		const collections = serveManagedCollections([engineering]);
		const { queryClient } = renderContainer();
		const user = userEvent.setup();
		const retry = deferred();
		try {
			await openRemove(user, "Engineering");
			const readsBefore = collections.reads;

			collections.status = 503;
			await rereadCollections(queryClient);
			expect(collections.reads).toBe(readsBefore + 1);
			await screen.findByText("The mirrored collections may be out of date");
			screen.getByText("Engineering");
			expect(screen.queryByText("We could not load the mirrored collections")).toBeNull();
			expect(screen.queryByText("No collections mirrored yet")).toBeNull();
			const kept = screen.getByRole("alertdialog", {
				name: "Remove “Engineering” and erase its mirror?",
			});
			expect(kept.textContent).toMatch(/all 12 mirrored documents/u);
			await user.click(within(kept).getByRole("button", { name: "Cancel" }));
			await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());

			collections.hold = retry.promise;
			await user.click(screen.getByRole("button", { name: "Retry" }));
			const retrying = await screen.findByRole("button", { name: "Retrying…" });
			expect(retrying.getAttribute("aria-disabled")).toBe("true");
			await waitFor(() => expect(collections.reads).toBe(readsBefore + 2));
			screen.getByText("Engineering");

			collections.status = 200;
			collections.rows = [{ ...engineering, documentCount: 30 }];
			retry.resolve();
			await waitFor(() =>
				expect(screen.queryByText("The mirrored collections may be out of date")).toBeNull(),
			);
			collections.hold = undefined;
			const reopened = await openRemove(user, "Engineering");
			expect(reopened.textContent).toMatch(/all 30 mirrored documents/u);

			collections.rows = [{ ...engineering, name: "Engineering Handbook", documentCount: 1 }];
			await rereadCollections(queryClient);
			const renamed = await screen.findByRole("alertdialog", {
				name: "Remove “Engineering Handbook” and erase its mirror?",
			});
			expect(renamed.textContent).toMatch(/its 1 mirrored document\s/u);
			expect(collections.reads).toBe(readsBefore + 3);
			expect(collections.removals).toStrictEqual([]);
		} finally {
			retry.resolve();
		}
	});

	it("leaves a Remove opened after a refusal to its own answer when the refused Remove completes", async () => {
		useConnectedHandlers({ current: [engineering, decisions] });
		const refusedRemoval = deferred();
		const collections = serveManagedCollections([engineering, decisions], [refusedRemoval]);
		const { queryClient } = renderContainer();
		const user = userEvent.setup();
		try {
			const refused = await openRemove(user, "Engineering");
			await user.click(within(refused).getByRole("button", { name: "Remove and erase" }));
			await waitFor(() =>
				expect(collections.removals).toStrictEqual([
					{ workspaceSlug: "demo", collectionId: "col-eng" },
				]),
			);
			await user.keyboard("{Escape}");
			const pending = screen.getByRole("alertdialog", {
				name: "Remove “Engineering” and erase its mirror?",
			});
			// Pending, not disabled: the action keeps the focus of the reader who pressed it.
			expect(
				within(pending).getByRole("button", { name: "Removing…" }).getAttribute("aria-disabled"),
			).toBe("true");
			const readsBefore = collections.reads;

			collections.status = 403;
			await rereadCollections(queryClient);
			await screen.findByText("You do not have access to the mirrored collections");
			await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());

			collections.status = 200;
			await rereadCollections(queryClient);
			await openRemove(user, "Architecture Decisions");

			refusedRemoval.resolve();
			await waitFor(() => expect(screen.queryByText("Engineering")).toBeNull());
			expect(collections.reads).toBe(readsBefore + 3);
			expect(toast.success).toHaveBeenCalledWith(
				"Collection removed and its mirrored documents erased",
			);
			const stillOpen = screen.getByRole("alertdialog", {
				name: "Remove “Architecture Decisions” and erase its mirror?",
			});
			expect(within(stillOpen).getByRole("button", { name: "Remove and erase" })).toHaveProperty(
				"disabled",
				false,
			);

			await user.click(within(stillOpen).getByRole("button", { name: "Cancel" }));
			await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());
			expect(collections.removals).toStrictEqual([
				{ workspaceSlug: "demo", collectionId: "col-eng" },
			]);
		} finally {
			refusedRemoval.resolve();
		}
	});
});

describe("Outline integration — collections plane is gated on the connection", () => {
	it("does not render the collections section while disconnected", async () => {
		server.use(http.get("*/workspaces/demo/connections", () => HttpResponse.json([])));

		renderContainer();
		await screen.findByRole("button", { name: /connect outline/iu });
		expect(screen.queryByText(/mirrored collections/iu)).toBeNull();
	});
});
