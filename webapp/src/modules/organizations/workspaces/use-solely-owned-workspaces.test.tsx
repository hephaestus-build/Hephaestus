import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { renderHook, waitFor } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { expect, it } from "vitest";

import { workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";

import { useSolelyOwnedWorkspaces } from "./use-solely-owned-workspaces";

it("names the workspaces that only the reader owns, and which of them open their members", async () => {
	server.use(
		http.get("*/workspaces", () =>
			HttpResponse.json([
				workspaceListItem("aet", { onlyOwner: true }),
				workspaceListItem("closed", { id: 2, onlyOwner: true, status: "SUSPENDED" }),
				workspaceListItem("shared", { id: 3 }),
			]),
		),
	);
	const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } });
	const { result } = renderHook(() => useSolelyOwnedWorkspaces(), {
		wrapper: ({ children }) => (
			<QueryClientProvider client={queryClient}>{children}</QueryClientProvider>
		),
	});

	await waitFor(() =>
		expect(result.current).toStrictEqual({
			status: "ready",
			items: [
				{ slug: "aet", name: "aet", membersOpen: true },
				{ slug: "closed", name: "closed", membersOpen: false },
			],
		}),
	);
});
