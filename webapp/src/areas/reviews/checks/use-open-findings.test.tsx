import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { renderHook, waitFor } from "@testing-library/react";
import { http, HttpResponse } from "msw";
import { expect, it } from "vitest";

import type { OpenFinding } from "@/api/types.gen";
import { reviewItem } from "@/mocks/fixtures/review-items";
import { server } from "@/mocks/server";
import { toWire } from "@/test/to-wire";

import { useOpenFindings } from "./use-open-findings";

const finding = (id: string, entries: string[]): OpenFinding => ({
	id,
	versionId: `version-${id}`,
	reviewId: "review-1",
	work: reviewItem,
	kind: "NEGATIVE",
	severity: "MAJOR",
	statement: "The lookup has no test",
	entries,
	explainsCheck: true,
	recordedAt: new Date("2026-12-30T10:00:00Z"),
});

const named = finding("named", ["testing"]);
const unnamed = finding("unnamed", []);

it.each([
	{ entry: "testing", asked: "testing", sent: [named], shown: [{ id: "named" }] },
	{ entry: null, asked: null, sent: [named, unnamed], shown: [{ id: "unnamed" }] },
])("reads the Findings about $entry", async ({ entry, asked, sent, shown }) => {
	const filters: (string | null)[] = [];
	server.use(
		http.get("*/workspaces/aet/reviews/findings", ({ request }) => {
			filters.push(new URL(request.url).searchParams.get("entry"));
			return HttpResponse.json({ content: toWire(sent) });
		}),
	);
	const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
	const { result } = renderHook(
		() => useOpenFindings({ workspaceSlug: "aet", entry, work: "MINE", days: 90 }),
		{
			wrapper: ({ children }) => (
				<QueryClientProvider client={client}>{children}</QueryClientProvider>
			),
		},
	);
	await waitFor(() => expect(result.current).toMatchObject({ rows: shown, hasMore: false }));
	expect(filters).toStrictEqual([asked]);
});
