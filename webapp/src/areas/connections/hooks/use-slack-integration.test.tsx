import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, renderHook, waitFor } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import type { ReactNode } from "react";
import { assert, describe, expect, it, onTestFinished, vi } from "vitest";

import type { IntegrationCatalogEntry } from "@/api/types.gen";
import { useSlackIntegration } from "@/areas/connections/hooks/use-slack-integration";
import { toast } from "@/lib/toast";
import { server } from "@/mocks/server";
import { deferred, nextFrame } from "@/test/async";

const missing = () => HttpResponse.json({}, { status: 404 });

const activeSlack = {
	kind: "SLACK",
	displayName: "Slack",
	nextAction: "SYNC",
	managedAtProvider: false,
	credentialsStored: true,
	connectionId: 7,
	connectionState: "ACTIVE",
} satisfies IntegrationCatalogEntry;

it("disconnects only the state of the connection that the page shows", async () => {
	const sent: (string | null)[] = [];
	server.use(
		http.get("*/workspaces/acme/connections/catalog", () =>
			HttpResponse.json([{ ...activeSlack, connectionEtag: '"5"' }]),
		),
		http.get("*/workspaces/acme/connections/7/sync", missing),
		http.get("*/workspaces/acme/connections/7/sync/*", missing),
		http.get("*/workspaces/acme/slack/*", missing),
		http.delete("*/workspaces/acme/connections/7", ({ request }) => {
			sent.push(request.headers.get("If-Match"));
			return new HttpResponse(null, { status: 204 });
		}),
	);
	const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
	const { result, unmount } = renderHook(() => useSlackIntegration("acme"), {
		wrapper: ({ children }: { children: ReactNode }) => (
			<QueryClientProvider client={client}>{children}</QueryClientProvider>
		),
	});
	try {
		await waitFor(() => expect(result.current.connectionSettingsProps.state).toBe("connected"));
		const settings = result.current.connectionSettingsProps;
		assert(settings.state === "connected");
		const target = settings.disconnectTarget;
		assert(target !== undefined);
		await act(async () => settings.onDisconnect(target));
		expect(sent).toStrictEqual(['"5"']);
	} finally {
		unmount();
		client.clear();
	}
});

const shownSlack: () => Response | Promise<Response> = () =>
	HttpResponse.json([{ ...activeSlack, connectionEtag: '"5"' }]);

/** Confirms once against `"5"`, which answers 412. The page offers no confirm until it has read the connection again. */
async function refuseOnce(readAfter: () => Response) {
	const sent: (string | null)[] = [];
	const readStarted = deferred();
	const readAnswer = deferred();
	const refused = vi.spyOn(toast, "error");
	const succeeded = vi.spyOn(toast, "success");
	let read = shownSlack;
	server.use(
		http.get("*/workspaces/acme/connections/catalog", async () => read()),
		http.get("*/workspaces/acme/connections/7/sync", missing),
		http.get("*/workspaces/acme/connections/7/sync/*", missing),
		http.get("*/workspaces/acme/slack/*", missing),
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
	const { result, unmount } = renderHook(() => useSlackIntegration("acme"), {
		wrapper: ({ children }: { children: ReactNode }) => (
			<QueryClientProvider client={client}>{children}</QueryClientProvider>
		),
	});
	onTestFinished(() => {
		unmount();
		client.clear();
		vi.restoreAllMocks();
	});
	const connected = () => {
		const settings = result.current.connectionSettingsProps;
		return settings.state === "connected" ? settings : undefined;
	};
	await waitFor(() => expect(connected()?.disconnectTarget).toBeDefined());
	const confirm = async () => {
		const settings = connected();
		assert(settings?.disconnectTarget !== undefined);
		const { disconnectTarget, onDisconnect } = settings;
		await act(async () => onDisconnect(disconnectTarget));
	};
	await confirm();
	await act(async () => {
		await readStarted.promise;
		await nextFrame();
	});
	expect(refused).toHaveBeenCalledOnce();
	expect(connected()?.disconnectPending).toBe(true);
	readAnswer.resolve();
	await waitFor(() => expect(connected()?.disconnectPending).not.toBe(true));
	expect(succeeded).not.toHaveBeenCalled();
	return { confirm, refused, result, sent };
}

describe("after the server refuses a disconnect of a changed connection", () => {
	it("sends the current version with the second confirm", async () => {
		const { confirm, sent } = await refuseOnce(
			() => HttpResponse.json([{ ...activeSlack, connectionEtag: '"6"' }]) as Response,
		);
		await confirm();
		await waitFor(() => expect(sent).toStrictEqual(['"5"', '"6"']));
	});

	it("offers no second disconnect when the connection has already ended", async () => {
		const { result } = await refuseOnce(() =>
			HttpResponse.json([
				{ ...activeSlack, nextAction: "CONNECT", connectionState: "DISCONNECTED" },
			]),
		);
		expect(result.current.connectionSettingsProps.state).toBe("disconnected");
	});

	it("adds no second error when the read fails too", async () => {
		const { refused, sent } = await refuseOnce(() => HttpResponse.json({}, { status: 503 }));
		expect(sent).toHaveLength(1);
		expect(refused).toHaveBeenCalledExactlyOnceWith("We could not disconnect Slack", {
			description: "The connection changed.",
		});
	});
});
