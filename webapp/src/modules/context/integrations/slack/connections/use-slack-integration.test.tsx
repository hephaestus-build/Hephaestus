import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, renderHook, waitFor } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import type { ReactNode } from "react";
import { assert, beforeEach, describe, expect, it, onTestFinished, vi } from "vitest";
import { exampleReference } from "@/stories/integrations/test-data";

import type { IntegrationCatalogEntry } from "@/api/types.gen";
import { toast } from "@/lib/toast";
import { server } from "@/mocks/server";
import { useSlackIntegration } from "@/modules/context/integrations/slack/connections/use-slack-integration";
import { deferred, nextFrame } from "@/test/async";

const missing = () => HttpResponse.json({}, { status: 404 });

const activeSlack = {
	kind: "SLACK",
	reference: exampleReference({ provider: "SLACK", kind: "tool", id: "7", title: "Slack" }),
	scope: { one: "channel", many: "channels" },
	displayName: "Slack",
	severalConnections: false,
	nextAction: "SYNC",
	managedAtProvider: false,
	credentialsStored: true,
	connectionId: 7,
	connectionState: "ACTIVE",
} satisfies IntegrationCatalogEntry;

beforeEach(() => {
	server.use(
		http.get("*/workspaces/acme/connections/7/check", () =>
			HttpResponse.json({ accepted: true, missingPermissions: [] }),
		),
	);
});

function mountSlack(connectionId?: number) {
	const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
	const { result, unmount } = renderHook(
		() => useSlackIntegration("acme", { connectionId, onSyncEnded: async () => undefined }),
		{
			wrapper: ({ children }: { children: ReactNode }) => (
				<QueryClientProvider client={client}>{children}</QueryClientProvider>
			),
		},
	);
	onTestFinished(() => {
		unmount();
		client.clear();
	});
	return { result };
}

it("checks the connected team again and shows missing permissions from the new answer", async () => {
	server.use(
		http.get("*/workspaces/acme/connections/catalog", () => HttpResponse.json([activeSlack])),
		http.get("*/workspaces/acme/connections/7/sync", missing),
		http.get("*/workspaces/acme/connections/7/sync/*", missing),
		http.get("*/workspaces/acme/slack/*", missing),
		http.get("*/workspaces/acme/connections/7/channels", missing),
		http.get("*/workspaces/acme/connections/7/opt-outs", missing),
		http.get("*/workspaces/acme/tools", missing),
	);
	const { result } = mountSlack();
	function permissions() {
		const settings = result.current.connectionSettingsProps;
		assert(settings.state === "connected");
		assert(settings.scopeCheck.status === "ready");
		return settings.scopeCheck;
	}
	await waitFor(() => expect(permissions().missingScopes).toStrictEqual([]));
	server.use(
		http.get("*/workspaces/acme/connections/7/check", () =>
			HttpResponse.json({ accepted: true, missingPermissions: ["files:read"] }),
		),
	);
	act(() => permissions().onRetry());
	await waitFor(() => expect(permissions().missingScopes).toStrictEqual(["files:read"]));
});

it("disconnects only the state of the connection that the page shows", async () => {
	const sent: (string | null)[] = [];
	server.use(
		http.get("*/workspaces/acme/connections/catalog", () =>
			HttpResponse.json([{ ...activeSlack, connectionEtag: '"5"' }]),
		),
		http.get("*/workspaces/acme/connections/7/sync", missing),
		http.get("*/workspaces/acme/connections/7/sync/*", missing),
		http.get("*/workspaces/acme/slack/*", missing),
		http.get("*/workspaces/acme/connections/7/channels", missing),
		http.get("*/workspaces/acme/connections/7/opt-outs", missing),
		http.get("*/workspaces/acme/tools", missing),
		http.delete("*/workspaces/acme/connections/7", ({ request }) => {
			sent.push(request.headers.get("If-Match"));
			return new HttpResponse(null, { status: 204 });
		}),
	);
	const { result } = mountSlack();
	await waitFor(() => expect(result.current.connectionSettingsProps.state).toBe("connected"));
	const settings = result.current.connectionSettingsProps;
	assert(settings.state === "connected");
	const target = settings.disconnectTarget;
	assert(target !== undefined);
	await act(async () => settings.onDisconnect(target));
	expect(sent).toStrictEqual(['"5"']);
});

it("offers to connect Slack when the active connection has no stored token", async () => {
	server.use(
		http.get("*/workspaces/acme/connections/catalog", () =>
			HttpResponse.json([{ ...activeSlack, credentialsStored: false }]),
		),
		http.get("*/workspaces/acme/connections/7/sync", missing),
		http.get("*/workspaces/acme/connections/7/sync/*", missing),
	);
	const { result } = mountSlack();
	await waitFor(() => expect(result.current.connectionSettingsProps.state).toBe("disconnected"));
	expect(result.current.channels.enabled).toBe(false);
});

it("pauses and resumes the channel that the admin chose", async () => {
	const sent: unknown[] = [];
	server.use(
		http.get("*/workspaces/acme/connections/catalog", () => HttpResponse.json([activeSlack])),
		http.get("*/workspaces/acme/connections/7/sync", missing),
		http.get("*/workspaces/acme/connections/7/sync/*", missing),
		http.get("*/workspaces/acme/connections/7/channels", missing),
		http.get("*/workspaces/acme/connections/7/opt-outs", missing),
		http.get("*/workspaces/acme/tools", missing),
		http.get("*/workspaces/acme/slack/*", missing),
		http.patch(
			"*/workspaces/acme/connections/7/channels/:nativeId",
			async ({ params, request }) => {
				sent.push([params.nativeId, await request.json()]);
				return HttpResponse.json({ nativeId: params.nativeId, consent: "paused" });
			},
		),
	);
	const { result } = mountSlack();
	await waitFor(() => expect(result.current.channels.enabled).toBe(true));
	act(() => result.current.channels.onPause({ nativeId: "C1" }));
	await waitFor(() => expect(sent).toHaveLength(1));
	act(() => result.current.channels.onResume({ nativeId: "C2" }));
	await waitFor(() =>
		expect(sent).toStrictEqual([
			["C1", { consent: "paused" }],
			["C2", { consent: "active" }],
		]),
	);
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
		http.get("*/workspaces/acme/connections/7/channels", missing),
		http.get("*/workspaces/acme/connections/7/opt-outs", missing),
		http.get("*/workspaces/acme/tools", missing),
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
	const { result } = mountSlack();
	onTestFinished(() => {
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
		expect(refused).toHaveBeenCalledExactlyOnceWith("Couldn’t disconnect Slack", {
			description: "The connection changed.",
		});
	});
});

it("keeps a removed Slack workspace separate from its replacement", async () => {
	const ended = {
		...activeSlack,
		connectionId: 9,
		connectionState: "DISCONNECTED",
		connectionEtag: '"2"',
		credentialsStored: false,
		nextAction: "CONNECT",
		eraseAfter: "2027-01-02T00:00:00Z",
		reference: exampleReference({
			provider: "SLACK",
			kind: "tool",
			id: "9",
			title: "Old Slack workspace",
		}),
	};
	server.use(
		http.get("*/workspaces/acme/connections/catalog", () =>
			HttpResponse.json([activeSlack, ended]),
		),
	);
	const { result } = mountSlack(9);
	await waitFor(() => expect(result.current.cleanupConnectionId).toBe(9));
	expect(result.current.hasConnection).toBe(false);
	const settings = result.current.connectionSettingsProps;
	assert(settings.state === "disconnected");
	expect(settings.erasure?.target?.connectionId).toBe(9);
	expect(result.current.channels.channels).toStrictEqual([]);
});
