import { type QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, describe, expect, it } from "vitest";
import { exampleWireReference } from "@/stories/integrations/test-data";

import type { ProviderResourceCleanup } from "@/api/types.gen";
import type { Wire } from "@/lib/dates";

import { currentUser } from "@/mocks/fixtures/auth";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { WorkspaceProviderResourceCleanups } from "@/routes/_authenticated/-provider-resource-cleanup";
import { QUERY_STALE_TIME_MS } from "@/runtime/tanstack-query/query-defaults";
import {
	ROUTE_RENDER_WAIT,
	renderRouteAt,
	testQueryClient,
	loadRouteCode,
} from "@/test/router-harness";

beforeAll(async () => loadRouteCode("/admin/provider-resource-cleanup"), ROUTE_RENDER_WAIT.timeout);

const cleanup: Wire<ProviderResourceCleanup> = {
	id: "39bcf165-6694-4669-bb6e-5eeb144233b8",
	identityHash: "a".repeat(64),
	kind: "OUTLINE",
	origin: "https://outline.example.test",
	resourceType: "SUBSCRIPTION",
	parentId: "",
	resourceId: "old-subscription",
	state: "CONFIRMATION_REQUIRED",
	replacementInUse: false,
	createdAt: "2026-11-13T00:00:00Z",
	owners: [],
	release: "AVAILABLE",
};
const page = (content: Wire<ProviderResourceCleanup>[]) => ({
	content,
	page: 0,
	size: 25,
	totalElements: content.length,
	totalPages: content.length === 0 ? 0 : 1,
});

function confirmation() {
	const dialog = screen.getByRole("checkbox").closest<HTMLElement>('[role="dialog"]');
	if (!dialog) {
		throw new Error("The confirmation is not open");
	}
	return dialog;
}

async function confirm() {
	const user = userEvent.setup();
	await user.click(
		await screen.findByRole("button", { name: "Confirm removal" }, ROUTE_RENDER_WAIT),
	);
	// The removal can be listed in the level of a connection, which is a dialog itself.
	const dialog = confirmation();
	expect(
		within(dialog).getByRole<HTMLButtonElement>("button", { name: "Release block" }).disabled,
	).toBe(true);
	await user.click(within(dialog).getByRole("checkbox"));
	await user.click(within(dialog).getByRole("button", { name: "Release block" }));
}

beforeEach(() => {
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([])),
		http.get("*/admin/settings/silent-mode", () =>
			HttpResponse.json({ engaged: false, etag: '"0"' }),
		),
	);
});

describe("provider resource cleanup routes", () => {
	it("releases an orphan by its exact identity and reloads the instance list", async () => {
		let visible = [cleanup];
		let body: unknown;
		let target: unknown;
		server.use(
			http.get("*/admin/provider-resource-cleanup", () => HttpResponse.json(page(visible))),
			http.post(
				"*/admin/provider-resource-cleanup/:cleanupId/release",
				async ({ params, request }) => {
					target = params.cleanupId;
					body = await request.json();
					visible = [];
					return new HttpResponse(null, { status: 204 });
				},
			),
		);
		renderRouteAt("/admin/provider-resource-cleanup");
		await confirm();
		await screen.findByText("Nothing waits for cleanup.");
		expect(target).toBe(cleanup.id);
		expect(body).toStrictEqual({ confirmedGone: true, identityHash: cleanup.identityHash });
		expect(screen.queryByRole("dialog")).toBeNull();
	});

	it("goes back to the last page with entries when a release empties the page", async () => {
		const held = {
			...cleanup,
			id: "0f5a0a4e-6f0c-4c1b-9b1e-0d6f6a7f3a11",
			resourceId: "still-held",
		};
		let pages = [[held], [cleanup]];
		server.use(
			http.get("*/admin/provider-resource-cleanup", ({ request }) => {
				const index = Number(new URL(request.url).searchParams.get("page"));
				return HttpResponse.json({
					...page(pages.slice(index, index + 1).flat()),
					totalPages: pages.length,
				});
			}),
			http.post("*/admin/provider-resource-cleanup/:cleanupId/release", () => {
				pages = [[held]];
				return new HttpResponse(null, { status: 204 });
			}),
		);
		const shown: string[] = [];
		const observer = new MutationObserver((changes) => {
			for (const { addedNodes } of changes) {
				shown.push(...Array.from(addedNodes, (node) => String(node.textContent)));
			}
		});
		// The app keeps a read fresh for a while, so page 1 has to be read again although it is cached.
		renderRouteAt(
			"/admin/provider-resource-cleanup",
			testQueryClient({ staleTime: QUERY_STALE_TIME_MS }),
		);
		await screen.findByText("still-held", { exact: false }, ROUTE_RENDER_WAIT);
		await userEvent.click(screen.getByRole("button", { name: "Next" }));
		await screen.findByText("old-subscription", { exact: false });
		observer.observe(document.body, { childList: true, subtree: true });

		await confirm();

		await screen.findByText("still-held", { exact: false });
		await waitFor(() => expect(screen.queryByText(/Page \d of/u)).toBeNull());
		observer.disconnect();
		expect(shown.filter((text) => text.includes("Nothing waits for cleanup."))).toStrictEqual([]);
	});

	it.each([
		{
			list: "instance",
			path: "*/admin/provider-resource-cleanup",
			open: (client: QueryClient) => renderRouteAt("/admin/provider-resource-cleanup", client),
		},
		{
			list: "connection",
			path: "*/workspaces/own/connections/7/provider-resource-cleanup",
			open: (client: QueryClient) =>
				render(
					<QueryClientProvider client={client}>
						<WorkspaceProviderResourceCleanups workspaceSlug="own" connectionId={7} />
					</QueryClientProvider>,
				),
		},
	])(
		"opens page 2 of the $list list when it exists again after a release",
		async ({ path, open }) => {
			const entry = (id: string, resourceId: string) => ({ ...cleanup, id, resourceId });
			const held = entry("0f5a0a4e-6f0c-4c1b-9b1e-0d6f6a7f3a11", "still-held");
			let pages = [[held], [cleanup]];
			server.use(
				http.get(path, ({ request }) => {
					const index = Number(new URL(request.url).searchParams.get("page"));
					return HttpResponse.json({
						...page(pages.slice(index, index + 1).flat()),
						totalPages: pages.length,
					});
				}),
				http.post(`${path}/:cleanupId/release`, () => {
					pages = [[held]];
					return new HttpResponse(null, { status: 204 });
				}),
			);
			const client = testQueryClient({ staleTime: QUERY_STALE_TIME_MS });
			open(client);
			await screen.findByText("still-held", { exact: false }, ROUTE_RENDER_WAIT);
			await userEvent.click(screen.getByRole("button", { name: "Next" }));
			await screen.findByText("old-subscription", { exact: false });
			await confirm();
			await screen.findByText("still-held", { exact: false });

			pages = [[held], [entry("7d0b3c52-51b5-4f0e-8a55-2f3f3f0c9e21", "new-subscription")]];
			await client.refetchQueries({ type: "active" });
			await userEvent.click(await screen.findByRole("button", { name: "Next" }));

			await screen.findByText("new-subscription", { exact: false });
		},
	);

	it("binds a workspace release to the connection that displayed the removal", async () => {
		let visible = [cleanup];
		let submitted: unknown;
		server.use(
			http.get("*/workspaces/own/connections/7/provider-resource-cleanup", () =>
				HttpResponse.json(page(visible)),
			),
			http.post(
				"*/workspaces/:workspaceSlug/connections/:connectionId/provider-resource-cleanup/:cleanupId/release",
				async ({ params, request }) => {
					submitted = {
						workspaceSlug: params.workspaceSlug,
						connectionId: params.connectionId,
						cleanupId: params.cleanupId,
						body: await request.json(),
					};
					visible = [];
					return new HttpResponse(null, { status: 204 });
				},
			),
		);
		render(
			<QueryClientProvider client={testQueryClient()}>
				<WorkspaceProviderResourceCleanups workspaceSlug="own" connectionId={7} />
			</QueryClientProvider>,
		);
		await confirm();
		// Nothing waits any more, so the connection shows no part for it.
		await waitFor(() => expect(screen.queryByText("Provider resource cleanup")).toBeNull());
		expect(screen.queryByText("Nothing waits for cleanup.")).toBeNull();
		expect(submitted).toStrictEqual({
			workspaceSlug: "own",
			connectionId: "7",
			cleanupId: cleanup.id,
			body: { confirmedGone: true, identityHash: cleanup.identityHash },
		});
	});

	it("offers no release that the server withholds, also to an instance admin", async () => {
		server.use(
			http.get("*/user", () => HttpResponse.json({ ...currentUser, appRole: "APP_ADMIN" })),
			http.get("*/workspaces/own/connections/7/provider-resource-cleanup", () =>
				HttpResponse.json(page([{ ...cleanup, release: "INSTANCE_ADMIN_ONLY" }])),
			),
		);
		render(
			<QueryClientProvider client={testQueryClient()}>
				<WorkspaceProviderResourceCleanups workspaceSlug="own" connectionId={7} />
			</QueryClientProvider>,
		);
		await screen.findByText("old-subscription", { exact: false });
		expect(screen.queryByRole("button", { name: "Confirm removal" })).toBeNull();
	});

	it("keeps a refused release open and does not report success", async () => {
		server.use(
			http.get("*/admin/provider-resource-cleanup", () => HttpResponse.json(page([cleanup]))),
			http.post("*/admin/provider-resource-cleanup/:cleanupId/release", () =>
				HttpResponse.json({ status: 409, detail: "The identity changed." }, { status: 409 }),
			),
		);
		renderRouteAt("/admin/provider-resource-cleanup");
		await confirm();
		await screen.findByText("Couldn’t release this block");
		expect(screen.getByRole("dialog")).not.toBeNull();
		expect(screen.queryByText("Nothing waits for cleanup.")).toBeNull();
	});

	it("follows an old connection's removal link and releases it while a replacement is active", async () => {
		const listed = workspaceListItem("own");
		const previous = exampleWireReference({
			provider: "OUTLINE",
			kind: "tool",
			id: "7",
			title: "Old wiki",
		});
		const replacement = exampleWireReference({
			provider: "OUTLINE",
			kind: "tool",
			id: "8",
			title: "New wiki",
		});
		let visible = [{ ...cleanup, owners: [{ connectionId: 7, workspaceSlug: "own" }] }];
		let releasedConnection: unknown;
		server.use(
			http.get("*/admin/provider-resource-cleanup", () =>
				HttpResponse.json(page(visible.map((held) => ({ ...held, release: "AT_CONNECTION" })))),
			),
			http.get("*/workspaces", () => HttpResponse.json([listed])),
			http.get("*/workspaces/own", () =>
				HttpResponse.json({
					...listed,
					hasScmIdentity: false,
					ownActivitySources: [],
					hasRoster: false,
				}),
			),
			http.get("*/workspaces/own/members/me", () => HttpResponse.json(ownMembership("ADMIN"))),
			http.get("*/workspaces/own/connections", () =>
				HttpResponse.json([
					{ id: 7, kind: "OUTLINE", state: "DISCONNECTED", reference: previous },
					{ id: 8, kind: "OUTLINE", state: "ACTIVE", reference: replacement },
				]),
			),
			http.get("*/workspaces/own/connections/catalog", () =>
				HttpResponse.json([
					{
						reference: replacement,
						connectionId: 8,
						connectionState: "ACTIVE",
						kind: "OUTLINE",
						displayName: "New wiki",
						nextAction: "SYNC",
						credentialsStored: true,
						managedAtProvider: false,
					},
				]),
			),
			http.get("*/workspaces/own/connections/8/sync", () =>
				HttpResponse.json({
					connectionId: 8,
					reference: replacement,
					connectionState: "ACTIVE",
					kind: "OUTLINE",
					health: "HEALTHY",
					resourceCounts: { total: 0, errored: 0, pending: 0, stale: 0 },
					backfillSupported: true,
					freshness: "NEVER",
				}),
			),
			http.get("*/workspaces/own/connections/8/sync/jobs", () =>
				HttpResponse.json({ content: [], totalPages: 0 }),
			),
			http.get("*/workspaces/own/connections/:connectionId/token", () =>
				HttpResponse.json({ valid: true }),
			),
			http.get("*/workspaces/own/connections/7/collections", () =>
				HttpResponse.json({ collections: [] }),
			),
			http.get("*/workspaces/own/connections/7/provider-resource-cleanup", () =>
				HttpResponse.json(page(visible)),
			),
			http.post(
				"*/workspaces/own/connections/:connectionId/provider-resource-cleanup/:cleanupId/release",
				({ params }) => {
					releasedConnection = params.connectionId;
					visible = [];
					return new HttpResponse(null, { status: 204 });
				},
			),
		);
		renderRouteAt("/admin/provider-resource-cleanup");
		await userEvent.click(
			await screen.findByRole(
				"link",
				{ name: "Open connection for own, connection 7" },
				ROUTE_RENDER_WAIT,
			),
		);
		await screen.findByText("Connection unavailable", undefined, ROUTE_RENDER_WAIT);
		await confirm();
		// Nothing waits any more, so the level shows no part for it.
		await waitFor(() => expect(screen.queryByText("Provider resource cleanup")).toBeNull());
		expect(releasedConnection).toBe("7");
	});

	it("links a surviving owner to connection administration instead of the orphan release", async () => {
		server.use(
			http.get("*/admin/provider-resource-cleanup", () =>
				HttpResponse.json(
					page([
						{
							...cleanup,
							owners: [{ connectionId: 7, workspaceSlug: "own" }],
							release: "AT_CONNECTION",
						},
					]),
				),
			),
		);
		renderRouteAt("/admin/provider-resource-cleanup");
		const link = await screen.findByRole(
			"link",
			{ name: "Open connection for own, connection 7" },
			ROUTE_RENDER_WAIT,
		);
		const target = new URL(String(link.getAttribute("href")), window.location.origin);
		expect(target.pathname).toBe("/w/own/admin/integrations");
		expect(target.searchParams.get("detail")).toBe("connection:7");
		expect(screen.queryByRole("button", { name: "Confirm removal" })).toBeNull();
		screen.getByText(
			"Confirm that removal is complete, then release the block in connection administration.",
		);
		expect(screen.queryByText(/An instance admin can release/u)).toBeNull();
	});
});
