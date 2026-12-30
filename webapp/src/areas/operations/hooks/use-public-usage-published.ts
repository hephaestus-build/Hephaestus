import {
	type QueryClient,
	queryOptions,
	skipToken,
	useQuery,
	useQueryClient,
} from "@tanstack/react-query";

import {
	getPublicUsageQueryKey,
	getPublicUsagePolicyQueryKey,
} from "@/api/@tanstack/react-query.gen";
import { getPublicUsage, getPublicUsagePolicy } from "@/api/sdk.gen";
import environment from "@/environment";
import { problemIsRetryable, problemStatusOf } from "@/lib/problem-detail";

// The document supplies the first answer. Navigation never spends a public read to refresh it.
const empty = { published: false, started: 0, confirmed: 0 };
export const publication = queryOptions<typeof empty>({
	// oxlint-disable-next-line hephaestus/no-manual-query-key -- Navigation has no API operation of its own.
	queryKey: ["public-usage-published"],
	queryFn: skipToken,
	gcTime: Infinity,
});

export function usePublicUsagePublished(): boolean {
	const client = useQueryClient();
	// A restore empties the entry. Only its first creation may use the document setting.
	if (!client.getQueryState(publication.queryKey)) {
		client.setQueryData(publication.queryKey, { ...empty, published: environment.publicUsage });
	}
	return useQuery({ ...publication, select: (answer) => answer.published }).data ?? false;
}

// Order reads by start in this document. A later failure leaves an earlier read free to answer.
function beginRead(client: QueryClient, signal: AbortSignal) {
	const current = client.getQueryData(publication.queryKey) ?? empty;
	const started = current.started + 1;
	client.setQueryData(publication.queryKey, { ...current, started });
	return (published: boolean) => {
		const answer = client.getQueryData(publication.queryKey);
		if (signal.aborted || !answer || started <= answer.confirmed) {
			return;
		}
		client.setQueryData(publication.queryKey, { ...answer, published, confirmed: started });
		return { newerRead: answer.started > started };
	};
}

export function publicUsageOptions() {
	return queryOptions({
		queryKey: getPublicUsageQueryKey(),
		retry: false,
		queryFn: async ({ client, signal }) => {
			const confirm = beginRead(client, signal);
			try {
				const { data } = await getPublicUsage({ signal, throwOnError: true });
				confirm(true);
				return data;
			} catch (error) {
				if (problemStatusOf(error) === 404) {
					confirm(false);
				}
				// Another refresh can replace the refusal before React sees it.
				if (!signal.aborted && !problemIsRetryable(error)) {
					withdrawFigures(client, "keep");
				}
				throw error;
			}
		},
	});
}

// Reset the cached query directly. resetQueries also fetches active figures and spends a public read.
function withdrawFigures(client: QueryClient, pendingRead: "keep" | "cancel") {
	const figures = client.getQueryCache().find({ queryKey: getPublicUsageQueryKey() });
	if (pendingRead === "keep" && figures?.state.fetchStatus === "fetching") {
		// A manual update also replaces the snapshot that cancellation would restore.
		figures.setData(undefined, { manual: true, updatedAt: 0 });
	} else {
		figures?.reset();
	}
}

export function publicUsagePolicyOptions() {
	return queryOptions({
		queryKey: getPublicUsagePolicyQueryKey(),
		queryFn: async ({ client, signal }) => {
			const confirm = beginRead(client, signal);
			const { data } = await getPublicUsagePolicy({ signal, throwOnError: true });
			const accepted = confirm(data.allowed);
			if (accepted && !data.allowed) {
				withdrawFigures(client, accepted.newerRead ? "keep" : "cancel");
			}
			return data;
		},
	});
}

export function publicUsageSaved(client: QueryClient, published: boolean) {
	client.setQueryData(publication.queryKey, (answer = empty) => ({
		...answer,
		published,
		confirmed: answer.started,
	}));
	void client.cancelQueries({ queryKey: getPublicUsagePolicyQueryKey() });
	const figures = { queryKey: getPublicUsageQueryKey() };
	if (published) {
		void client.cancelQueries(figures);
		void client.invalidateQueries(figures);
	} else {
		withdrawFigures(client, "cancel");
	}
}
