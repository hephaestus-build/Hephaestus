import { QueryClientProvider } from "@tanstack/react-query";
import { act, renderHook, waitFor } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import type { ReactNode } from "react";
import { assert, expect, it } from "vitest";
import { useModelBindings } from "@/modules/ai/models/assignments/use-model-bindings";

import { listPracticesQueryKey } from "@/api/@tanstack/react-query.gen";
import { server } from "@/mocks/server";
import { holdReadRetry } from "@/test/read-retry";
import { testQueryClient } from "@/test/router-harness";

import { useWorkspaceSetup } from "./-use-workspace-setup";

function unavailable() {
	return HttpResponse.json({ status: 503 }, { status: 503 });
}

it("keeps the setup summary in error until all reads Retry started finish", async () => {
	server.use(
		...[
			"",
			"/connections",
			"/connections/catalog",
			"/setup",
			"/onboarding/settings",
			"/practices/feedback-modes",
			"/practices/reviews",
		].map((path) => http.get(`*/workspaces/acme${path}`, unavailable)),
	);
	const practices = holdReadRetry("*/workspaces/acme/practices", () => HttpResponse.json([]));
	const bindings = holdReadRetry("*/workspaces/acme/model-assignments", unavailable);
	const client = testQueryClient();
	const { result } = renderHook(() => useWorkspaceSetup("acme", useModelBindings("acme")), {
		wrapper: ({ children }: { children: ReactNode }) => (
			<QueryClientProvider client={client}>{children}</QueryClientProvider>
		),
	});
	await waitFor(() => expect(result.current.status).toBe("error"));
	const failure = result.current;
	assert(failure.status === "error");
	try {
		act(failure.onRetry);
		await waitFor(() => expect(bindings.readCount()).toBe(2));
		practices.finish();
		const key = listPracticesQueryKey({ path: { workspaceSlug: "acme" } });
		await waitFor(() => expect(client.getQueryState(key)?.status).toBe("success"));
		await waitFor(() => expect(result.current).toMatchObject({ status: "error", pending: true }));
	} finally {
		practices.finish();
		bindings.finish();
	}
	await waitFor(() => expect(result.current.status).toBe("ready"));
});
