import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, renderHook, waitFor } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import type { ReactNode } from "react";
import { describe, expect, it } from "vitest";

import { useOwnCopyOnTheWork } from "@/hooks/use-own-copy-on-the-work";
import { server } from "@/mocks/server";

const posted = {
	copyState: "POSTED",
	revision: "rev-1",
	allowedCommands: ["WITHDRAW"],
	item: { id: "pr-42", kind: "PULL_REQUEST", label: "#42" },
	postedAt: "2026-12-01T10:00:00Z",
	copies: [],
	problems: [],
};

describe("useOwnCopyOnTheWork", () => {
	it("sends one confirmation for two activations before the first has rendered", async () => {
		const posts: unknown[] = [];
		server.use(
			http.get("*/workspaces/:workspaceSlug/practices/feedback/:feedbackId/card", () =>
				HttpResponse.json(posted),
			),
			http.post(
				"*/workspaces/:workspaceSlug/practices/feedback/:feedbackId/card/commands",
				async ({ request }) => {
					posts.push(await request.json());
					return HttpResponse.json(
						{
							state: "DONE",
							operationId: "00000000-0000-4000-8000-0000000000aa",
							command: "WITHDRAW",
							confirmedAt: "2026-12-01T12:00:00Z",
							settledAt: "2026-12-01T12:00:01Z",
						},
						{ status: 202 },
					);
				},
			),
			http.get(
				"*/workspaces/:workspaceSlug/practices/feedback/:feedbackId/card/commands/:operationId",
				() =>
					HttpResponse.json({
						state: "DONE",
						operationId: "00000000-0000-4000-8000-0000000000aa",
						command: "WITHDRAW",
						confirmedAt: "2026-12-01T12:00:00Z",
						settledAt: "2026-12-01T12:00:01Z",
					}),
			),
		);
		const client = new QueryClient({
			defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
		});
		const { result } = renderHook(() => useOwnCopyOnTheWork("acme", "feedback-1"), {
			wrapper: ({ children }: { children: ReactNode }) => (
				<QueryClientProvider client={client}>{children}</QueryClientProvider>
			),
		});
		await waitFor(() => expect(result.current?.state.status).toBe("ready"));

		act(() => {
			result.current?.onConfirm({ command: "WITHDRAW" }, "rev-1");
			result.current?.onConfirm({ command: "WITHDRAW" }, "rev-1");
		});

		await waitFor(() => expect(posts).toHaveLength(1));
		// A later confirmation, once the first has settled, is a new command.
		await waitFor(() => expect(result.current?.state.status).toBe("ready"));
		act(() => {
			result.current?.onConfirm({ command: "WITHDRAW" }, "rev-1");
		});
		await waitFor(() => expect(posts).toHaveLength(2));
	});
});
