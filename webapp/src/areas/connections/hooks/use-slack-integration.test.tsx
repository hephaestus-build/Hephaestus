import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, renderHook, waitFor } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import type { ReactNode } from "react";
import { assert, expect, it } from "vitest";

import { useSlackIntegration } from "@/areas/connections/hooks/use-slack-integration";
import { server } from "@/mocks/server";

const missing = () => HttpResponse.json({}, { status: 404 });

it("disconnects only the state of the connection that the page shows", async () => {
	const sent: (string | null)[] = [];
	server.use(
		http.get("*/workspaces/acme/connections/catalog", () =>
			HttpResponse.json([
				{
					kind: "SLACK",
					displayName: "Slack",
					connected: true,
					connectable: true,
					appInstallation: false,
					credentialsStored: true,
					connectionId: 7,
					connectionState: "ACTIVE",
					connectionEtag: '"5"',
				},
			]),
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
