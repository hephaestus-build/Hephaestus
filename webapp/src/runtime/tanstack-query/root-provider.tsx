import { QueryClient, QueryClientProvider } from "@tanstack/react-query";

import { QUERY_STALE_TIME_MS, retryQuery } from "./query-defaults";
import { createReadQueryCache } from "./read-failure";

const queryClient = new QueryClient({
	queryCache: createReadQueryCache(),
	defaultOptions: {
		queries: {
			// A disconnected read must settle as an error, rather than leave its skeleton paused.
			networkMode: "always",
			refetchOnReconnect: true,
			/**
			 * The default of 0 refetches on every mount, refocus and reconnect, which stacks with the
			 * event streams and poll intervals already keeping this app fresh and hits the same endpoint in
			 * bursts. 30s deduplicates those passive triggers without weakening a deliberate one:
			 * invalidation marks a query stale regardless of `staleTime`, so an event or mutation still
			 * refetches immediately.
			 *
			 * Not `Infinity`: an event can be missed while a stream reconnects, so `refetchOnWindowFocus` (default
			 * `true`) must stay armed as the catch-up-after-absence healer.
			 */
			staleTime: QUERY_STALE_TIME_MS,
			retry: retryQuery,
		},
		mutations: {
			// A write belongs to the action now; reconnect must not replay a paused action later.
			networkMode: "always",
		},
	},
});

export function getContext() {
	return {
		queryClient,
	};
}

export function Provider({ children }: { children: React.ReactNode }) {
	return <QueryClientProvider client={queryClient}>{children}</QueryClientProvider>;
}
