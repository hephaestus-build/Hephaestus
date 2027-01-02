import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { renderHook, waitFor } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import type { ReactNode } from "react";
import { expect, it } from "vitest";

import { server } from "@/mocks/server";
import { bundledGuidance } from "@/stories/practice-guidance-story-mock-data";

import { usePracticeGuidance } from "./use-practice-guidance";

it("reads the guidance of the open practice only", async () => {
	const asked: unknown[] = [];
	server.use(
		http.get("*/workspaces/acme/practices/:practiceSlug/guidance", ({ params }) => {
			asked.push(params.practiceSlug);
			return HttpResponse.json({ ...bundledGuidance, practiceSlug: params.practiceSlug });
		}),
	);
	const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
	const { result, rerender } = renderHook(
		({ open }: { open?: string }) => usePracticeGuidance("acme", open),
		{
			initialProps: {},
			wrapper: ({ children }: { children: ReactNode }) => (
				<QueryClientProvider client={client}>{children}</QueryClientProvider>
			),
		},
	);
	expect(result.current.status).toBe("loading");

	rerender({ open: "write-tests" });

	await waitFor(() =>
		expect(result.current).toMatchObject({ status: "ready", practiceSlug: "write-tests" }),
	);
	expect(asked).toStrictEqual(["write-tests"]);
});
