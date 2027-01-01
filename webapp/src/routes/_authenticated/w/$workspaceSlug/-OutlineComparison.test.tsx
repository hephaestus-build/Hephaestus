import { QueryClientProvider } from "@tanstack/react-query";
import { render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { it, expect } from "vitest";
import { getOutlineComparisonQueryKey } from "@/api/@tanstack/react-query.gen";
import type { OutlineDocumentPage } from "@/api/types.gen";
import { WorkHistory } from "@/areas/context/queries/activity/WorkHistory";
import { WorkWorkspace } from "@/components/patterns/details/WorkLink";
import { ownDocument } from "@/integrations/outline/items/document/own-document";
import { server } from "@/mocks/server";
import { notes } from "@/stories/integrations/examples";
import { exampleReference } from "@/stories/integrations/test-data";
import { deferred } from "@/test/async";
import { ROUTE_RENDER_WAIT, testQueryClient } from "@/test/router-harness";
import { OutlineComparisonProvider } from "./-OutlineComparison";

it("compares only the requested revisions in History and hides cached text pending a fresh read", async () => {
	const request = { id: "9007199254740993" };
	const from = "759c676f-5773-42f3-aa70-5579e23a03ad";
	const to = "f9a61ce3-96d2-48ab-84ed-20edcd39bfa3";
	const author = exampleReference({
		provider: notes.origin.provider,
		sourceKey: notes.origin.sourceKey,
		id: "11",
		kind: "person",
		title: "Sam West",
	});
	const page = {
		work: {
			item: { id: request.id, kind: notes.kind, reference: notes },
			asOf: new Date("2026-10-19T13:40:00Z"),
			relations: [],
		},
		document: {
			text: "The bridge is open.",
			comments: [],
			revisions: [
				{ id: to, createdAt: new Date("2026-10-19T13:40:00Z"), author },
				{ id: from, createdAt: new Date("2026-10-19T13:02:00Z"), author },
			],
			history: [],
		},
	} satisfies OutlineDocumentPage;
	const access = deferred();
	const reads: URL[] = [];
	server.use(
		http.get(
			"*/workspaces/acme/work/outline/documents/:itemId/comparison",
			async ({ request: read }) => {
				reads.push(new URL(read.url));
				await access.promise;
				return HttpResponse.json({ status: 404 }, { status: 404 });
			},
		),
	);
	const key = getOutlineComparisonQueryKey({
		path: { workspaceSlug: "acme", itemId: request.id },
		query: { from, to },
	});
	const client = testQueryClient();
	client.setQueryData(key, { before: "Private draft", after: "Cached edit" });
	const native = ownDocument(page).detail(2);
	render(
		<QueryClientProvider client={client}>
			<WorkWorkspace value="acme">
				<OutlineComparisonProvider>
					<WorkHistory
						provider={notes.origin.provider}
						events={page.document.history}
						historyDetails={native.historyDetails}
					/>
				</OutlineComparisonProvider>
			</WorkWorkspace>
		</QueryClientProvider>,
	);

	const compare = await screen.findByRole(
		"button",
		{ name: "Compare with previous" },
		ROUTE_RENDER_WAIT,
	);
	expect(reads).toHaveLength(0);
	await userEvent.setup().click(compare);
	await waitFor(() => expect(reads).toHaveLength(1));
	const cached = screen.queryByText("Private draft");
	access.resolve();
	expect(cached).toBeNull();
	expect(reads[0]?.pathname).toContain(`/work/outline/documents/${request.id}/comparison`);
	expect(reads[0]?.searchParams.get("from")).toBe(from);
	expect(reads[0]?.searchParams.get("to")).toBe(to);
	await screen.findByText("We could not compare these revisions");
	await userEvent.setup().click(screen.getByRole("button", { name: "Retry" }));
	await waitFor(() => expect(reads).toHaveLength(2));

	screen.getByRole("heading", { name: "Revision history" });
	await waitFor(() => expect(client.getQueryData(key)).toBeUndefined());
});
