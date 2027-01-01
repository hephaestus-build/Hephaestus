import { QueryClient, QueryClientProvider, useQuery } from "@tanstack/react-query";
import { act, renderHook, waitFor } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import type { ReactNode } from "react";
import { describe, expect, it } from "vitest";
import { exampleReference } from "@/stories/integrations/test-data";

import {
	getFeedbackCardQueryKey,
	getOwnPracticePageFeedbackOptions,
} from "@/api/@tanstack/react-query.gen";
import { useOwnCopyOnTheWork } from "@/areas/mentoring/hooks/use-own-copy-on-the-work";
import { server } from "@/mocks/server";

const item = {
	id: "pr-42",
	kind: "github.pull_request",
	reference: exampleReference({
		provider: "GITHUB",
		kind: "github.pull_request",
		id: "42",
		nativeLabel: "#42",
	}),
};
const posted = {
	copyState: "POSTED",
	item,
	postedAt: "2026-12-01T10:00:00Z",
	copies: [],
	problems: [],
};
const withdrawn = {
	copyState: "WITHDRAWN",
	item,
	words: { notes: [] },
	withdrawnAt: "2026-12-01T11:00:00Z",
	withdrawnBy: "PERSON",
};

const cardKey = getFeedbackCardQueryKey({
	path: { workspaceSlug: "acme", feedbackId: "feedback-1" },
});

const notFound = () => HttpResponse.json({ status: 404, title: "Not Found" }, { status: 404 });
const unavailable = () => HttpResponse.json({ status: 503, title: "Unavailable" }, { status: 503 });

/** What the wire answers, changed by a test as it goes. */
function serve() {
	const wire = { answer: () => HttpResponse.json(posted), copyState: "POSTED", pageReads: 0 };
	server.use(
		http.get("*/workspaces/:workspaceSlug/practices/feedback/:feedbackId/card", () =>
			wire.answer(),
		),
		http.get("*/workspaces/:workspaceSlug/practices/feedback/practice-page", () => {
			wire.pageReads += 1;
			return HttpResponse.json([
				{
					kind: "COPY_ONLY",
					id: "feedback-1",
					item,
					preparedAt: "2026-12-01T09:00:00Z",
					copy: { state: wire.copyState, deadline: null, removable: false },
				},
			]);
		}),
	);
	return wire;
}

function newClient() {
	return new QueryClient({ defaultOptions: { queries: { retry: false } } });
}

function wrapperOf(client: QueryClient) {
	return function Wrapper({ children }: { children: ReactNode }) {
		return <QueryClientProvider client={client}>{children}</QueryClientProvider>;
	};
}

function mount(client: QueryClient) {
	return renderHook(() => useOwnCopyOnTheWork("acme", "feedback-1"), {
		wrapper: wrapperOf(client),
	});
}

describe("useOwnCopyOnTheWork", () => {
	it("reads the copy afresh each time the reader opens it", async () => {
		const wire = serve();
		const client = newClient();
		const first = mount(client);
		await waitFor(() => expect(first.result.current?.status).toBe("ready"));
		first.unmount();
		wire.answer = () => HttpResponse.json(withdrawn);

		const second = mount(client);

		await waitFor(() =>
			expect(second.result.current).toMatchObject({ copy: { copyState: "WITHDRAWN" } }),
		);
	});

	it("gives nothing for the uniform 404, and an error for any other failure", async () => {
		const wire = serve();
		wire.answer = notFound;
		const missing = mount(newClient());
		await waitFor(() => expect(missing.result.current).toBeUndefined());

		wire.answer = unavailable;
		const failed = mount(newClient());
		await waitFor(() => expect(failed.result.current?.status).toBe("error"));
	});

	it("reads the page again when a card read shows that the copy moved on, and only then", async () => {
		const wire = serve();
		const client = newClient();
		const page = renderHook(
			() => useQuery(getOwnPracticePageFeedbackOptions({ path: { workspaceSlug: "acme" } })),
			{ wrapper: wrapperOf(client) },
		);
		const shows = async (state: string) =>
			waitFor(() => expect(page.result.current.data?.[0]?.copy?.state).toBe(state));
		await shows("POSTED");
		const { result } = mount(client);
		await waitFor(() => expect(result.current?.status).toBe("ready"));
		await waitFor(() => expect(client.isFetching()).toBe(0));
		expect(wire.pageReads).toBe(1);

		wire.answer = () => HttpResponse.json(withdrawn);
		wire.copyState = "WITHDRAWN";
		await act(async () => client.invalidateQueries({ queryKey: cardKey }));

		await shows("WITHDRAWN");
		expect(wire.pageReads).toBe(2);
	});
});
