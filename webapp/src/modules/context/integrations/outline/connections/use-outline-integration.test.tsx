import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, renderHook, waitFor } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import type { ReactNode } from "react";
import { assert, describe, expect, it, onTestFinished, vi } from "vitest";
import { exampleWireReference } from "@/stories/integrations/test-data";

import type { ConnectionSummary } from "@/api/types.gen";
import type { Wire } from "@/lib/dates";
import { toast } from "@/lib/toast";
import { server } from "@/mocks/server";
import { deferred, nextFrame } from "@/test/async";

import { useOutlineIntegration } from "./use-outline-integration";

const missing = () => HttpResponse.json({}, { status: 404 });

function outlineReference(id: string) {
	return exampleWireReference({
		provider: "OUTLINE",
		kind: "tool",
		id,
		title: "Outline",
		host: "wiki.example.org",
	});
}
const catalogEntry = {
	kind: "OUTLINE",
	displayName: "Outline",
	reference: outlineReference("7"),
	credentialsStored: true,
	managedAtProvider: false,
	nextAction: "SYNC",
	connectionId: 7,
	connectionState: "ACTIVE",
	scope: { one: "collection", many: "collections" },
};
const disconnected = {
	reference: outlineReference("1"),
	kind: "OUTLINE",
	family: "DOCUMENTATION",
	state: "DISCONNECTED",
	displayName: "Outline",
	updatedAt: "2026-11-02T00:00:00Z",
	etag: '"3"',
} satisfies Omit<Wire<ConnectionSummary>, "id" | "createdAt">;

const active = {
	...disconnected,
	reference: outlineReference("7"),
	id: 7,
	state: "ACTIVE",
	createdAt: "2026-11-01T00:00:00Z",
} satisfies Wire<ConnectionSummary>;

it("lists the removals at a provider of the disconnected connection that the catalog names", async () => {
	server.use(
		http.get("*/workspaces/acme/connections", () =>
			HttpResponse.json([
				{ ...disconnected, id: 1, createdAt: "2026-10-01T00:00:00Z" },
				{
					...disconnected,
					id: 2,
					reference: outlineReference("2"),
					createdAt: "2026-10-20T00:00:00Z",
				},
			]),
		),
		http.get("*/workspaces/acme/connections/catalog", () =>
			HttpResponse.json([
				{
					kind: "OUTLINE",
					displayName: "Outline",
					nextAction: "CONNECT",
					managedAtProvider: false,
					credentialsStored: false,
					connectionId: 1,
					reference: outlineReference("1"),
					connectionState: "DISCONNECTED",
				},
			]),
		),
	);
	const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
	const { result, unmount } = renderHook(
		() => useOutlineIntegration("acme", { onSyncEnded: async () => undefined }),
		{
			wrapper: ({ children }: { children: ReactNode }) => (
				<QueryClientProvider client={client}>{children}</QueryClientProvider>
			),
		},
	);
	try {
		await waitFor(() => expect(result.current.isLoading).toBe(false));
		expect(result.current.hasConnection).toBe(false);
		expect(result.current.cleanupConnectionId).toBe(1);
	} finally {
		unmount();
		client.clear();
	}
});

it("disconnects only the state of the connection that the page shows", async () => {
	const sent: (string | null)[] = [];
	server.use(
		http.get("*/workspaces/acme/connections", () =>
			HttpResponse.json([{ ...active, id: 8, reference: outlineReference("8") }, active]),
		),
		http.get("*/workspaces/acme/connections/catalog", () => HttpResponse.json([catalogEntry])),
		http.get("*/workspaces/acme/connections/7/sync", missing),
		http.get("*/workspaces/acme/connections/7/sync/*", missing),
		http.get("*/workspaces/acme/connections/7/check", missing),
		http.get("*/workspaces/acme/connections/7/collections", () =>
			HttpResponse.json({ collections: [] }),
		),
		http.delete("*/workspaces/acme/connections/7", ({ request }) => {
			sent.push(request.headers.get("If-Match"));
			return new HttpResponse(null, { status: 204 });
		}),
	);
	const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
	const { result, unmount } = renderHook(
		() => useOutlineIntegration("acme", { onSyncEnded: async () => undefined }),
		{
			wrapper: ({ children }: { children: ReactNode }) => (
				<QueryClientProvider client={client}>{children}</QueryClientProvider>
			),
		},
	);
	try {
		await waitFor(() => expect(result.current.isConnectionActive).toBe(true));
		const { disconnectProps } = result.current;
		assert(disconnectProps !== undefined);
		act(() => {
			disconnectProps.onDisconnect(disconnectProps.target);
		});
		await waitFor(() => expect(sent).toStrictEqual(['"3"']));
	} finally {
		unmount();
		client.clear();
	}
});

const shownOutline: () => Response | Promise<Response> = () =>
	HttpResponse.json([{ ...active, etag: '"5"' }]);

/** Confirms once against `"5"`, which answers 412. The page offers no confirm until it has read the connection again. */
async function refuseOnce(readAfter: () => Response) {
	const sent: (string | null)[] = [];
	const readStarted = deferred();
	const readAnswer = deferred();
	const refused = vi.spyOn(toast, "error");
	const succeeded = vi.spyOn(toast, "success");
	let read = shownOutline;
	server.use(
		http.get("*/workspaces/acme/connections", async () => read()),
		http.get("*/workspaces/acme/connections/catalog", () => HttpResponse.json([catalogEntry])),
		http.get("*/workspaces/acme/connections/7/sync", missing),
		http.get("*/workspaces/acme/connections/7/sync/*", missing),
		http.get("*/workspaces/acme/connections/7/check", missing),
		http.get("*/workspaces/acme/connections/7/collections", () =>
			HttpResponse.json({ collections: [] }),
		),
		http.delete("*/workspaces/acme/connections/7", ({ request }) => {
			sent.push(request.headers.get("If-Match"));
			read = async () => {
				readStarted.resolve();
				await readAnswer.promise;
				return readAfter();
			};
			return HttpResponse.json({ detail: "The connection changed." }, { status: 412 });
		}),
	);
	const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
	const { result, unmount } = renderHook(
		() => useOutlineIntegration("acme", { onSyncEnded: async () => undefined }),
		{
			wrapper: ({ children }: { children: ReactNode }) => (
				<QueryClientProvider client={client}>{children}</QueryClientProvider>
			),
		},
	);
	onTestFinished(() => {
		unmount();
		client.clear();
		vi.restoreAllMocks();
	});
	await waitFor(() => expect(result.current.isConnectionActive).toBe(true));
	const confirm = async () => {
		const { disconnectProps } = result.current;
		assert(disconnectProps !== undefined);
		await act(async () => disconnectProps.onDisconnect(disconnectProps.target));
	};
	await confirm();
	await act(async () => {
		await readStarted.promise;
		await nextFrame();
	});
	expect(refused).toHaveBeenCalledOnce();
	expect(result.current.accessProps.disconnectPending).toBe(true);
	readAnswer.resolve();
	await waitFor(() => expect(result.current.accessProps.disconnectPending).not.toBe(true));
	expect(succeeded).not.toHaveBeenCalled();
	return { confirm, refused, result, sent };
}

describe("after the server refuses a disconnect of a changed connection", () => {
	it("sends the current version with the second confirm", async () => {
		const { confirm, sent } = await refuseOnce(
			() => HttpResponse.json([{ ...active, etag: '"6"' }]) as Response,
		);
		await confirm();
		await waitFor(() => expect(sent).toStrictEqual(['"5"', '"6"']));
	});

	it("offers no second disconnect when the connection has already ended", async () => {
		const { result } = await refuseOnce(() =>
			HttpResponse.json([{ ...active, state: "DISCONNECTED" }]),
		);
		expect(result.current.hasConnection).toBe(false);
		expect(result.current.disconnectProps).toBeUndefined();
	});

	it("adds no second error when the read fails too", async () => {
		const { refused, sent } = await refuseOnce(() => HttpResponse.json({}, { status: 503 }));
		expect(sent).toHaveLength(1);
		expect(refused).toHaveBeenCalledExactlyOnceWith("Couldn’t disconnect Outline", {
			description: "The connection changed.",
		});
	});
});
