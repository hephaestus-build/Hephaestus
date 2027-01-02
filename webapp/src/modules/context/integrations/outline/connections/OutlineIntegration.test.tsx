import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http, type PathParams } from "msw";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { toast } from "@/lib/toast";
import { exampleReference } from "@/stories/integrations/test-data";

import type { ConnectionCollection, IntegrationCatalogEntry, Tool } from "@/api/types.gen";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Skeleton } from "@/components/ui/skeleton";
import type { Wire } from "@/lib/dates";
import { server } from "@/mocks/server";
import { credentialStatus } from "@/modules/context/connections/connection-cache";
import { WorkspaceToolsContext } from "@/modules/context/connections/workspace-tools";
import { connectionCollectionsKey } from "@/modules/context/integrations/outline/connections/use-connection-collections";
import { useOutlineIntegration } from "@/modules/context/integrations/outline/connections/use-outline-integration";
import { type Deferred, deferred } from "@/test/async";

import { WorkspaceConnectionDisconnect } from "@/modules/context/connections/WorkspaceConnectionDisconnect";
import { WorkspaceConnectionEntries } from "@/modules/context/connections/WorkspaceConnectionEntries";
import { WorkspaceConnectionStateNotice } from "@/modules/context/connections/WorkspaceConnectionStateNotice";
import { WorkspaceSyncStatusHeader } from "@/modules/context/connections/WorkspaceSyncStatusHeader";
import { AddCollectionDialog } from "./AddCollectionDialog";
import { OUTLINE_HEADING_ID, WorkspaceOutlineAccess } from "./WorkspaceOutlineAccess";

vi.mock("@/lib/toast", () => ({
	toast: { success: vi.fn(), info: vi.fn(), error: vi.fn() },
}));

function renderContainer(onConnected?: (connectionId: number) => void) {
	const queryClient = new QueryClient({
		defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
	});
	const { unmount } = render(
		<QueryClientProvider client={queryClient}>
			<WorkspaceToolsContext value={{ tools: outlineTools, state: { status: "ready" } }}>
				<OutlineIntegrationTestContainer onConnected={onConnected} />
			</WorkspaceToolsContext>
		</QueryClientProvider>,
	);
	return { queryClient, unmount };
}

function OutlineIntegrationTestContainer({
	onConnected,
}: {
	onConnected?: (connectionId: number) => void;
}) {
	// A page with a connection names it. Without one it adds.
	const outline = useOutlineIntegration("demo", {
		onConnected,
		onSyncEnded: async () => undefined,
	});
	const { collections } = outline;
	if (outline.isLoading) {
		return <Skeleton className="h-48 w-full" />;
	}
	if (outline.connectionsError) {
		return (
			<QueryErrorAlert
				error={outline.connectionsError}
				title="Couldn’t load the Outline connection"
				{...outline.connectionsRetry}
			/>
		);
	}
	return (
		<>
			{outline.hasConnection && (
				<WorkspaceConnectionStateNotice problem={outline.problem} entry={outline.entry} />
			)}
			{outline.hasConnection && (
				<WorkspaceSyncStatusHeader label="Outline" {...outline.syncStatusHeaderProps} />
			)}
			<WorkspaceOutlineAccess
				{...outline.accessProps}
				mustReplace={outline.problem?.action === "REPLACE_TOKEN"}
			/>
			{outline.disconnectProps && (
				<WorkspaceConnectionDisconnect
					{...outline.disconnectProps}
					kind="OUTLINE"
					focusAfterId={OUTLINE_HEADING_ID}
				/>
			)}
			{collections && (
				<>
					<WorkspaceConnectionEntries
						tool="Outline"
						noun={{ one: "collection", many: "collections" }}
						state={collections.state}
						entries={collections.collections}
						add={
							<button type="button" onClick={() => collections.onAddOpenChange(true)}>
								Add collections
							</button>
						}
						pendingId={collections.pendingId}
						onPause={collections.onPause}
						onResume={collections.onResume}
						ending={
							collections.endingId === undefined
								? undefined
								: { nativeId: collections.endingId, state: collections.ending }
						}
						onEndingChange={collections.onEndingChange}
						onEnd={collections.onEnd}
					/>
					<AddCollectionDialog
						candidates={collections.available}
						open={collections.addOpen}
						onOpenChange={collections.onAddOpenChange}
						onInclude={collections.onInclude}
					/>
				</>
			)}
		</>
	);
}

const outlineRef = exampleReference({
	provider: "OUTLINE",
	kind: "tool",
	id: "7",
	title: "Outline",
	host: "wiki.acme.dev",
});
const activeOutlineConnection = {
	reference: outlineRef,
	id: 7,
	kind: "OUTLINE",
	state: "ACTIVE",
	family: "DOCUMENTATION",
	displayName: "Acme Wiki",
	etag: '"1"',
};

const engineering = {
	collectionId: "1",
	nativeId: "col-eng",
	name: "Engineering",
	state: "reading",
	version: "1",
	can: ["pause", "end"],
	updatedAt: "2026-07-01T00:00:00Z",
} satisfies Wire<ConnectionCollection>;
const decisions = {
	...engineering,
	collectionId: "2",
	nativeId: "col-arch",
	name: "Architecture Decisions",
} satisfies Wire<ConnectionCollection>;

const ENDING = {
	removes: ["outline.document"],
	keeps: ["The collection and its documents stay in Outline."],
};
/** The tool's words for its work, as the workspace's tools give them. */
const outlineTools = [
	{
		key: "OUTLINE",
		name: "Outline",
		connected: true,
		activities: [],
		placeKinds: [],
		types: [
			{
				kind: "outline.document",
				name: { one: "document", many: "documents" },
				events: [],
				statuses: [],
			},
		],
	},
] satisfies Tool[];

/**
 * The same collection as the sync API reports it: one Documents class with its own watermark. This is
 * the only place the document count and freshness are rendered — the management row prints neither, so
 * the two surfaces cannot show different numbers for one fact.
 */
const healthyStatus = {
	connectionId: 7,
	connectionState: "ACTIVE",
	kind: "OUTLINE",
	reference: outlineRef,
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
				reference: outlineRef,
				scope: { one: "collection", many: "collections" },
				displayName: "Outline",
				severalConnections: false,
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
		http.get("*/workspaces/demo/connections/7/check", () => HttpResponse.json(healthyToken)),
		http.get("*/workspaces/demo/connections/7/collections", () =>
			HttpResponse.json({ collections: collectionsRef.current }),
		),
	);
}

beforeEach(() => {
	vi.clearAllMocks();
	// This instance has enabled Outline, so the section offers its connect form.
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
			expect(toast.error).toHaveBeenCalledWith("Couldn’t connect Outline", {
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
					reference: outlineRef,
					health: "HEALTHY",
					webhookRegistered: true,
					resourceCounts: { total: 0, errored: 0 },
				}),
			),
			http.get("*/workspaces/demo/connections/7/check", () => HttpResponse.json(healthyToken)),
			http.get("*/workspaces/demo/connections/7/collections", () =>
				HttpResponse.json({ collections: [] }),
			),
		);

		renderContainer();

		await screen.findByLabelText("API key");
		expect(screen.queryByLabelText(/allow-list/iu)).toBeNull();
		expect(screen.queryByLabelText(/collections/iu)).toBeNull();

		const guide = screen.getByRole("button", { name: /which permissions/iu });
		fireEvent.click(guide);
		await screen.findByText(/collection members and group members/iu);
		await screen.findByText(/turn on reviews after you connect/iu);
		fireEvent.click(guide);
		expect(guide.getAttribute("aria-expanded")).toBe("false");
		expect(connectBody).toBeUndefined();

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

		// The invalidated connections query refetches, and the section then manages the stored key.
		await screen.findByRole("heading", { name: "API key" });
		await screen.findByRole("button", { name: /sync now/iu });
		expect(toast.success).toHaveBeenCalledWith("Outline connected");
	});
});

describe("Outline integration — add collections", () => {
	it("includes the selected collection and shows it on the list", async () => {
		const collectionsRef = { current: [engineering] as unknown[] };
		let body: unknown;
		useConnectedHandlers(collectionsRef);
		server.use(
			http.get("*/workspaces/demo/connections/7/collections/available", () =>
				HttpResponse.json({
					collections: [{ nativeId: "col-arch", name: "Architecture Decisions" }],
				}),
			),
			http.post("*/workspaces/demo/connections/7/collections", async ({ request }) => {
				body = await request.json();
				collectionsRef.current = [engineering, { ...decisions, state: "importing" }];
				return HttpResponse.json({
					results: [{ nativeId: "col-arch", collection: { ...decisions, state: "importing" } }],
				});
			}),
		);

		renderContainer();
		fireEvent.click(await screen.findByRole("button", { name: "Add collections" }));
		const dialog = await screen.findByRole("dialog");
		fireEvent.click(
			await within(dialog).findByRole("option", { name: /architecture decisions/iu }),
		);
		fireEvent.click(within(dialog).getByRole("button", { name: "Add 1 collection" }));

		await waitFor(() => expect(body).toStrictEqual({ collections: [{ nativeId: "col-arch" }] }));
		await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
		await screen.findByText("Importing");
		screen.getByRole("button", { name: "Pause Architecture Decisions" });
	});

	it("keeps a refused collection selected under the reason of the server", async () => {
		useConnectedHandlers({ current: [engineering] });
		server.use(
			http.get("*/workspaces/demo/connections/7/collections/available", () =>
				HttpResponse.json({
					collections: [{ nativeId: "col-arch", name: "Architecture Decisions" }],
				}),
			),
			http.post("*/workspaces/demo/connections/7/collections", () =>
				HttpResponse.json({
					results: [{ nativeId: "col-arch", refusal: "The API key cannot read this collection." }],
				}),
			),
		);

		renderContainer();
		fireEvent.click(await screen.findByRole("button", { name: "Add collections" }));
		const dialog = await screen.findByRole("dialog");
		const option = await within(dialog).findByRole("option", { name: /architecture decisions/iu });
		fireEvent.click(option);
		fireEvent.click(within(dialog).getByRole("button", { name: "Add 1 collection" }));

		await within(dialog).findByText(
			"Architecture Decisions: The API key cannot read this collection.",
		);
		expect(option.getAttribute("aria-selected")).toBe("true");
	});
});

describe("Outline integration — pause and resume", () => {
	it("pauses a collection, shows the state that the list then reads, and resumes", async () => {
		const collectionsRef = { current: [engineering] as unknown[] };
		const patches: unknown[] = [];
		const answers = new Map([
			[true, { ...engineering, state: "paused", can: ["resume", "end"] }],
			[false, engineering],
		]);
		useConnectedHandlers(collectionsRef);
		server.use(
			http.patch<PathParams, { paused: boolean }>(
				"*/workspaces/demo/connections/7/collections/:nativeId",
				async ({ request, params }) => {
					const { paused } = await request.json();
					patches.push({ nativeId: params.nativeId, paused });
					// The answer moves only the toast, so only a real read of the list moves the row.
					const next = answers.get(paused);
					collectionsRef.current = [next];
					return HttpResponse.json(next);
				},
			),
		);

		renderContainer();
		await screen.findByText("Active");

		fireEvent.click(screen.getByRole("button", { name: "Pause Engineering" }));
		await waitFor(() => expect(patches).toContainEqual({ nativeId: "col-eng", paused: true }));
		await screen.findByText("Paused");
		expect(toast.success).toHaveBeenCalledWith("Collection paused");

		fireEvent.click(await screen.findByRole("button", { name: "Resume Engineering" }));
		await waitFor(() => expect(patches).toContainEqual({ nativeId: "col-eng", paused: false }));
		await screen.findByText("Active");
		expect(toast.success).toHaveBeenCalledWith("Collection resumed");
	});
});

describe("Outline integration — remove with confirm", () => {
	it("says what the removal erases in the tool's words, removes with the version, and reads the list again", async () => {
		const collectionsRef = { current: [engineering] as unknown[] };
		let removed: { nativeId: string; version: string | null } | undefined;
		useConnectedHandlers(collectionsRef);
		server.use(
			http.get("*/workspaces/demo/connections/7/collections/col-eng", () =>
				HttpResponse.json({ collection: { ...engineering, version: "4" }, ending: ENDING }),
			),
			http.delete(
				"*/workspaces/demo/connections/7/collections/:nativeId",
				({ params, request }) => {
					removed = {
						nativeId: String(params.nativeId),
						version: new URL(request.url).searchParams.get("version"),
					};
					collectionsRef.current = [];
					return new HttpResponse(null, { status: 204 });
				},
			),
		);

		renderContainer();
		fireEvent.click(await screen.findByRole("button", { name: "Remove… Engineering" }));

		const dialog = await screen.findByRole("alertdialog", { name: "Remove Engineering?" });
		await within(dialog).findByText("Documents");
		within(dialog).getByText("The collection and its documents stay in Outline.");
		expect(removed).toBeUndefined();

		fireEvent.click(within(dialog).getByRole("button", { name: "Remove" }));

		await waitFor(() => expect(removed).toStrictEqual({ nativeId: "col-eng", version: "4" }));
		await screen.findByText("No collections yet");
		expect(toast.success).toHaveBeenCalledWith("Collection removed");
	});

	it("keeps Remove disabled while the list of data to delete cannot be shown", async () => {
		useConnectedHandlers({ current: [engineering] });
		server.use(
			http.get("*/workspaces/demo/connections/7/collections/col-eng", () =>
				HttpResponse.json({
					collection: engineering,
					ending: { ...ENDING, removes: ["outline.document", "outline.sketch"] },
				}),
			),
		);

		renderContainer();
		fireEvent.click(await screen.findByRole("button", { name: "Remove… Engineering" }));

		const dialog = await screen.findByRole("alertdialog", { name: "Remove Engineering?" });
		await within(dialog).findByText("Couldn’t load the list of data to delete");
		expect(within(dialog).getByRole("button", { name: "Remove" })).toHaveProperty("disabled", true);
	});

	it("reads the collection again and keeps the dialog when the collection changed", async () => {
		useConnectedHandlers({ current: [engineering] });
		const versions: (string | null)[] = [];
		let version = 1;
		server.use(
			http.get("*/workspaces/demo/connections/7/collections/col-eng", () =>
				HttpResponse.json({
					collection: { ...engineering, version: String(version) },
					ending: ENDING,
				}),
			),
			http.delete(
				"*/workspaces/demo/connections/7/collections/col-eng",
				({ request }) => {
					versions.push(new URL(request.url).searchParams.get("version"));
					version = 2;
					return HttpResponse.json({ status: 409, title: "Conflict" }, { status: 409 });
				},
				{ once: true },
			),
			http.delete("*/workspaces/demo/connections/7/collections/col-eng", ({ request }) => {
				versions.push(new URL(request.url).searchParams.get("version"));
				return new HttpResponse(null, { status: 204 });
			}),
		);

		renderContainer();
		fireEvent.click(await screen.findByRole("button", { name: "Remove… Engineering" }));
		const dialog = await screen.findByRole("alertdialog", { name: "Remove Engineering?" });
		await within(dialog).findByText("Documents");
		fireEvent.click(within(dialog).getByRole("button", { name: "Remove" }));

		await waitFor(() =>
			expect(toast.error).toHaveBeenCalledWith(
				"This collection changed. Review the updated list before removing it.",
			),
		);
		screen.getByRole("alertdialog", { name: "Remove Engineering?" });
		await waitFor(() =>
			expect(within(dialog).getByRole("button", { name: "Remove" })).toHaveProperty(
				"disabled",
				false,
			),
		);
		fireEvent.click(within(dialog).getByRole("button", { name: "Remove" }));
		await waitFor(() => expect(versions).toStrictEqual(["1", "2"]));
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
			http.get("*/workspaces/demo/connections/7/check", () =>
				HttpResponse.json(
					{ title: "Bad Gateway", status: 502, detail: "Outline did not respond" },
					{ status: 502 },
				),
			),
		);

		renderContainer();

		await screen.findByText(/couldn’t check the outline api key/iu);
		screen.getByRole("button", { name: /retry/iu });
	});

	it.each([
		{ accepted: true, verdict: /outline accepts this key/iu },
		{ accepted: false, verdict: /outline no longer accepts this key/iu },
	])(
		"withdraws the last answer about the key ($accepted) while a new check fails",
		async ({ accepted, verdict }) => {
			useConnectedHandlers({ current: [engineering] });
			const token = "*/workspaces/demo/connections/7/check";
			const answer = http.get(token, () => HttpResponse.json({ accepted }));
			const outage = http.get(token, () =>
				HttpResponse.json({ title: "Bad Gateway", status: 502 }, { status: 502 }),
			);
			server.use(answer);
			renderContainer();
			await screen.findByText(verdict);

			server.use(outage);
			fireEvent.click(screen.getByRole("button", { name: "Check connection" }));
			await screen.findByText(/couldn’t check the outline api key/iu);
			expect(screen.queryByText(verdict)).toBeNull();

			server.use(answer);
			fireEvent.click(screen.getByRole("button", { name: /retry/iu }));
			await screen.findByText(verdict);
			expect(screen.queryByText(/couldn’t check the outline api key/iu)).toBeNull();
		},
	);

	it("surfaces a rejected token as a destructive alert instead of a healthy-looking key", async () => {
		const collectionsRef = { current: [engineering] as unknown[] };
		useConnectedHandlers(collectionsRef);
		server.use(
			http.get("*/workspaces/demo/connections/7/check", () =>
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
			http.get("*/workspaces/demo/connections/7/check", () =>
				HttpResponse.json({ accepted: false }),
			),
		);

		const { queryClient } = renderContainer();

		await screen.findByText("Outline no longer accepts this API key");
		screen.getByText(/enter a new key under api key/iu);
		screen.getByLabelText("New API key");
		await waitFor(() =>
			expect(
				queryClient.getQueryData(
					credentialStatus({ workspaceSlug: "demo", connectionId: 7 }).queryKey,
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
					http.get("*/workspaces/demo/connections/7/check", () => HttpResponse.json(replacedToken)),
				);
				return new HttpResponse(null, { status: 204 });
			}),
			http.delete("*/workspaces/demo/connections/7", () => {
				disconnects += 1;
				return new HttpResponse(null, { status: 204 });
			}),
		);

		renderContainer();

		await userEvent.click(await screen.findByRole("button", { name: "Replace key" }));
		await userEvent.type(screen.getByLabelText("New API key"), "ol_api_new");
		await userEvent.click(screen.getByRole("button", { name: "Replace key" }));

		await screen.findByText(/…c0de/u);
		expect(replaced).toStrictEqual([{ token: "ol_api_new" }]);
		expect(disconnects).toBe(0);
		// The form leaves with the key that it stored.
		expect(screen.queryByLabelText("New API key")).toBeNull();
	});

	it("shows the answer about the new key when the first answer about the old one comes late", async () => {
		useConnectedHandlers({ current: [engineering] as unknown[] });
		const oldAnswer = deferred();
		server.use(
			http.get("*/workspaces/demo/connections/7/check", async () => {
				await oldAnswer.promise;
				return HttpResponse.json(healthyToken);
			}),
			http.put("*/workspaces/demo/connections/7/token", () => {
				server.use(
					http.get("*/workspaces/demo/connections/7/check", () =>
						HttpResponse.json({ ...healthyToken, last4: "c0de" }),
					),
				);
				return new HttpResponse(null, { status: 204 });
			}),
		);

		renderContainer();

		await userEvent.click(await screen.findByRole("button", { name: "Replace key" }));
		await userEvent.type(screen.getByLabelText("New API key"), "ol_api_new");
		await userEvent.click(screen.getByRole("button", { name: "Replace key" }));

		await screen.findByText(/…c0de/u);
		oldAnswer.resolve();
		await waitFor(() => expect(screen.queryByLabelText("New API key")).toBeNull());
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

		await userEvent.click(await screen.findByRole("button", { name: "Replace key" }));
		await userEvent.type(screen.getByLabelText("New API key"), "ol_api_foreign");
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
			http.get("*/workspaces/demo/connections/7/check", () =>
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

		await screen.findByText("Couldn’t check the Outline API key");
		await user.click(screen.getByRole("button", { name: "Does your Outline have a new address?" }));
		screen.getByText(
			/first ask your instance operator to approve the new address and to keep the old one approved/iu,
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

const COLLECTIONS_FAILURE = {
	403: "You cannot manage this workspace's Outline collections.",
	503: "Outline is temporarily unavailable.",
} as const;

/**
 * Serves the collections of the connection. Each GET of the list answers with the status the test
 * last chose, after any hold. A DELETE waits for its own answer, and only a completed DELETE removes
 * the row it names.
 */
function serveCollections(rows: (typeof engineering)[], removalAnswers: Deferred<void>[] = []) {
	const served = {
		rows,
		status: 200 as 200 | 403 | 503,
		hold: undefined as Promise<void> | undefined,
		reads: 0,
		removals: [] as string[],
	};
	server.use(
		http.get("*/workspaces/demo/connections/7/collections", async () => {
			served.reads += 1;
			await served.hold;
			const { status } = served;
			return status === 200
				? HttpResponse.json({ collections: served.rows })
				: HttpResponse.json(
						{ status, title: "Outline read failed", detail: COLLECTIONS_FAILURE[status] },
						{ status },
					);
		}),
		http.get("*/workspaces/demo/connections/7/collections/:nativeId", ({ params }) =>
			HttpResponse.json({
				collection: served.rows.find((row) => row.nativeId === params.nativeId),
				ending: ENDING,
			}),
		),
		http.delete("*/workspaces/demo/connections/7/collections/:nativeId", async ({ params }) => {
			const answer = removalAnswers[served.removals.length];
			const nativeId = String(params.nativeId);
			served.removals.push(nativeId);
			await answer?.promise;
			served.rows = served.rows.filter((row) => row.nativeId !== nativeId);
			return new HttpResponse(null, { status: 204 });
		}),
	);
	return served;
}

/** Reads the list again through its own key, as a finished sync run does. */
async function rereadCollections(queryClient: QueryClient) {
	await act(async () => {
		await queryClient.invalidateQueries({
			queryKey: connectionCollectionsKey({ workspaceSlug: "demo", connectionId: 7 }),
		});
	});
}

async function openRemove(user: ReturnType<typeof userEvent.setup>, name: string) {
	await user.click(await screen.findByRole("button", { name: `Remove… ${name}` }));
	const dialog = await screen.findByRole("alertdialog", { name: `Remove ${name}?` });
	await within(dialog).findByText("Documents");
	return dialog;
}

describe("Outline integration — the list of collections and Remove", () => {
	it("closes Remove when the list is refused and does not open it again when the list returns", async () => {
		useConnectedHandlers({ current: [engineering] });
		const collections = serveCollections([engineering]);
		const { queryClient } = renderContainer();
		const user = userEvent.setup();
		await openRemove(user, "Engineering");
		const readsBefore = collections.reads;

		collections.status = 403;
		await rereadCollections(queryClient);
		expect(collections.reads).toBe(readsBefore + 1);
		await screen.findByText(COLLECTIONS_FAILURE[403], { exact: false });
		await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());
		expect(screen.queryByText("Engineering")).toBeNull();

		collections.status = 200;
		await rereadCollections(queryClient);
		await screen.findByRole("button", { name: "Remove… Engineering" });
		expect(screen.queryByRole("alertdialog")).toBeNull();
		expect(collections.removals).toStrictEqual([]);
	});

	it("keeps the list and an open Remove through a failed refresh, then retries", async () => {
		useConnectedHandlers({ current: [engineering] });
		const collections = serveCollections([engineering]);
		const { queryClient } = renderContainer();
		const user = userEvent.setup();
		const retry = deferred();
		try {
			const kept = await openRemove(user, "Engineering");
			const readsBefore = collections.reads;

			collections.status = 503;
			await rereadCollections(queryClient);
			expect(collections.reads).toBe(readsBefore + 1);
			await screen.findByText("Couldn’t refresh collections");
			expect(screen.queryByText("Couldn’t load the collections")).toBeNull();
			expect(screen.queryByText("No collections yet")).toBeNull();
			screen.getByRole("alertdialog", { name: "Remove Engineering?" });
			await user.click(within(kept).getByRole("button", { name: "Cancel" }));
			await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());

			collections.hold = retry.promise;
			await user.click(screen.getByRole("button", { name: "Retry" }));
			const retrying = await screen.findByRole("button", { name: "Retrying…" });
			expect(retrying.getAttribute("aria-disabled")).toBe("true");
			await waitFor(() => expect(collections.reads).toBe(readsBefore + 2));
			screen.getByRole("button", { name: "Remove… Engineering" });

			collections.status = 200;
			retry.resolve();
			await waitFor(() => expect(screen.queryByText("Couldn’t refresh collections")).toBeNull());
			expect(collections.removals).toStrictEqual([]);
		} finally {
			retry.resolve();
		}
	});

	it("leaves a Remove that opened later to its own answer when an earlier removal completes", async () => {
		useConnectedHandlers({ current: [engineering, decisions] });
		const firstRemoval = deferred();
		const collections = serveCollections([engineering, decisions], [firstRemoval]);
		const { queryClient } = renderContainer();
		const user = userEvent.setup();
		try {
			const first = await openRemove(user, "Engineering");
			await user.click(within(first).getByRole("button", { name: "Remove" }));
			await waitFor(() => expect(collections.removals).toStrictEqual(["col-eng"]));
			await user.keyboard("{Escape}");
			const pending = screen.getByRole("alertdialog", { name: "Remove Engineering?" });
			// Pending, not disabled: the action keeps the focus of the reader who pressed it.
			expect(
				within(pending).getByRole("button", { name: "Removing…" }).getAttribute("aria-disabled"),
			).toBe("true");

			collections.status = 403;
			await rereadCollections(queryClient);
			await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());

			collections.status = 200;
			await rereadCollections(queryClient);
			await openRemove(user, "Architecture Decisions");

			firstRemoval.resolve();
			await waitFor(() => expect(screen.queryByText("Engineering")).toBeNull());
			expect(toast.success).toHaveBeenCalledWith("Collection removed");
			const stillOpen = screen.getByRole("alertdialog", {
				name: "Remove Architecture Decisions?",
			});
			await waitFor(() =>
				expect(within(stillOpen).getByRole("button", { name: "Remove" })).toHaveProperty(
					"disabled",
					false,
				),
			);
			await user.click(within(stillOpen).getByRole("button", { name: "Cancel" }));
			await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());
			expect(collections.removals).toStrictEqual(["col-eng"]);
		} finally {
			firstRemoval.resolve();
		}
	});
});

/** One Outline connection, and the offer of one more beside it. The POST answers as given. */
function offerOneMore(answer: () => Response) {
	server.use(
		http.get("*/workspaces/demo/connections/catalog", () =>
			HttpResponse.json([
				{
					kind: "OUTLINE",
					reference: outlineRef,
					displayName: "Outline",
					severalConnections: true,
					managedAtProvider: false,
					credentialsStored: true,
					nextAction: "SYNC",
					connectionId: 7,
					connectionState: "ACTIVE",
				},
				{
					kind: "OUTLINE",
					reference: outlineRef,
					displayName: "Outline",
					severalConnections: true,
					managedAtProvider: false,
					credentialsStored: false,
					nextAction: "CONNECT",
				},
			] satisfies Wire<IntegrationCatalogEntry>[]),
		),
		http.get("*/workspaces/demo/connections", () => HttpResponse.json([activeOutlineConnection])),
		http.post("*/workspaces/demo/connections", answer),
	);
}

async function connectWithKey() {
	const added: number[] = [];
	const user = userEvent.setup();
	renderContainer((id) => {
		added.push(id);
	});
	await user.type(await screen.findByLabelText("Server URL"), "https://handbook.acme.dev");
	await user.type(screen.getByLabelText("API key"), "ol_api_second");
	await user.click(screen.getByRole("button", { name: /connect outline/iu }));
	return added;
}

describe("Outline integration — two connections", () => {
	it("changes a collection of the open connection only", async () => {
		useConnectedHandlers({ current: [engineering] });
		const touched: string[] = [];
		server.use(
			http.get("*/workspaces/demo/connections", () =>
				HttpResponse.json([activeOutlineConnection, { ...activeOutlineConnection, id: 8 }]),
			),
			http.get("*/workspaces/demo/connections/8/collections", () => {
				touched.push("read 8");
				return HttpResponse.json({ collections: [] });
			}),
			http.patch(
				"*/workspaces/demo/connections/:connectionId/collections/:nativeId",
				({ params }) => {
					touched.push(`patch ${String(params.connectionId)}`);
					return HttpResponse.json({ ...engineering, state: "paused", can: ["resume", "end"] });
				},
			),
		);

		renderContainer();
		fireEvent.click(await screen.findByRole("button", { name: "Pause Engineering" }));

		await waitFor(() => expect(toast.success).toHaveBeenCalledWith("Collection paused"));
		expect(touched).toStrictEqual(["patch 7"]);
	});

	it("connects one more beside an active connection and names the new one", async () => {
		offerOneMore(() =>
			HttpResponse.json({ connection: { ...activeOutlineConnection, id: 8 } }, { status: 201 }),
		);

		const added = await connectWithKey();

		await waitFor(() => expect(added).toStrictEqual([8]));
		expect(toast.success).toHaveBeenCalledWith("Outline connected");
	});

	it("says that the key changed for a workspace of Outline that is connected, and opens that connection", async () => {
		offerOneMore(() => HttpResponse.json({ connection: activeOutlineConnection }));

		const added = await connectWithKey();

		await waitFor(() => expect(added).toStrictEqual([7]));
		expect(toast.success).toHaveBeenCalledWith(
			"This Outline workspace was already connected. It now uses the new key.",
		);
	});

	it("shows why the server refuses an Outline workspace that is connected at another address", async () => {
		const reason = "This Outline workspace is connected at another address.";
		offerOneMore(() =>
			HttpResponse.json({ status: 409, title: "Conflict", detail: reason }, { status: 409 }),
		);

		const added = await connectWithKey();

		await screen.findByText(reason);
		expect(added).toStrictEqual([]);
	});
});

describe("Outline integration — collections plane is gated on the connection", () => {
	it("does not render the collections section while disconnected", async () => {
		server.use(http.get("*/workspaces/demo/connections", () => HttpResponse.json([])));

		renderContainer();
		await screen.findByRole("button", { name: /connect outline/iu });
		expect(screen.queryByRole("heading", { name: "Collections" })).toBeNull();
	});
});
