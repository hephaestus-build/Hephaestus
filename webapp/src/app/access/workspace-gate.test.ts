import { QueryClient } from "@tanstack/react-query";
import { HttpResponse, http } from "msw";
import { describe, expect, it, vi } from "vitest";

import { server } from "@/mocks/server";
import { serverUnreachable } from "@/runtime/auth/guard";

import { resolveWorkspaceMembership } from "./workspace-gate";

const client = () => new QueryClient({ defaultOptions: { queries: { retry: false } } });

const membership = (answer: () => Response) =>
	server.use(http.get("*/workspaces/:workspaceSlug/members/me", answer));

describe("resolveWorkspaceMembership", () => {
	it.each([400, 403, 404])("reads HTTP %i as no membership", async (status) => {
		membership(() => HttpResponse.json({ status }, { status }));
		await expect(resolveWorkspaceMembership(client(), "acme")).resolves.toBeNull();
	});

	it("passes on a server that cannot answer instead of reading it as no membership", async () => {
		vi.useFakeTimers({ shouldAdvanceTime: true });
		try {
			membership(() => HttpResponse.json({ status: 503 }, { status: 503 }));
			// The membership read asks twice more, with TanStack Query's backoff, before it gives up.
			await Promise.all([
				expect(resolveWorkspaceMembership(client(), "acme")).rejects.toSatisfy(serverUnreachable),
				vi.advanceTimersByTimeAsync(5000),
			]);
		} finally {
			vi.useRealTimers();
		}
	});
});
