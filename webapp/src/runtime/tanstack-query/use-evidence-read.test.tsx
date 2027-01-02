import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { cleanup, render, screen, waitFor } from "@testing-library/react";
import { afterEach, expect, it, vi } from "vitest";

import { deferred } from "@/test/async";

import { useEvidenceRead } from "./use-evidence-read";

afterEach(cleanup);

const queryKey = ["answers", "review-1"];
const refusal = Object.assign(new Error("Not found"), { status: 404 });
const outage = Object.assign(new Error("Down"), { status: 503 });

/** A client that would serve a cached answer for ever, to show that the read does not rely on it. */
const keepsAll = () =>
	new QueryClient({ defaultOptions: { queries: { gcTime: Infinity, staleTime: Infinity } } });

function Answer({ read }: { read: () => Promise<string> }) {
	const state = useEvidenceRead({ queryKey, queryFn: read });
	return <p>{state.status === "ready" ? state.data : state.status}</p>;
}

function page(client: QueryClient, read: () => Promise<string>, key?: string) {
	return (
		<QueryClientProvider client={client}>
			<Answer key={key} read={read} />
		</QueryClientProvider>
	);
}

it("shows no earlier answer when the reader comes back and the server refuses", async () => {
	const client = keepsAll();
	const second = deferred<string>();
	const read = vi
		.fn<() => Promise<string>>()
		.mockResolvedValueOnce("A quote from the work")
		.mockReturnValueOnce(second.promise);
	const first = render(page(client, read));
	await screen.findByText("A quote from the work");
	first.unmount();
	// Nothing stays for a later page, also not for the 30 seconds in which the app calls a read fresh.
	await waitFor(() => expect(client.getQueryCache().getAll()).toHaveLength(0));

	render(page(client, read));
	screen.getByText("loading");
	second.reject(refusal);
	await screen.findByText("error");
	expect(screen.queryByText("A quote from the work")).toBeNull();
});

it("takes a refused answer out of the cache while its reader stays", async () => {
	const client = keepsAll();
	const read = vi
		.fn<() => Promise<string>>()
		.mockResolvedValueOnce("A quote from the work")
		.mockRejectedValueOnce(refusal);
	render(page(client, read));
	await screen.findByText("A quote from the work");
	await client.invalidateQueries({ queryKey });
	await screen.findByText("error");
	await waitFor(() => expect(client.getQueryData(queryKey)).toBeUndefined());
});

it("reads again when the part mounts again, although the cached answer looks fresh", async () => {
	const client = keepsAll();
	const read = vi
		.fn<() => Promise<string>>()
		.mockResolvedValueOnce("No answer yet")
		.mockResolvedValueOnce("The answer of the complete run");
	const view = render(page(client, read, "running"));
	await screen.findByText("No answer yet");

	view.rerender(page(client, read, "finished"));
	// The answer of the run before is in the cache. This mount has not read yet.
	expect(screen.queryByText("No answer yet")).toBeNull();
	await screen.findByText("The answer of the complete run");
	expect(read).toHaveBeenCalledTimes(2);
});

it("shows no earlier answer after a read that failed without a refusal", async () => {
	const client = keepsAll();
	const read = vi
		.fn<() => Promise<string>>()
		.mockResolvedValueOnce("A quote from the work")
		.mockRejectedValueOnce(outage);
	render(page(client, read));
	await screen.findByText("A quote from the work");
	await client.invalidateQueries({ queryKey });
	await screen.findByText("error");
	expect(screen.queryByText("A quote from the work")).toBeNull();
});
