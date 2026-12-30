import { type QueryClient, queryOptions, skipToken, useQuery } from "@tanstack/react-query";

import {
	getPublicUsageQueryKey,
	getPublicUsagePolicyQueryKey,
} from "@/api/@tanstack/react-query.gen";
import { getPublicUsage, getPublicUsagePolicy } from "@/api/sdk.gen";
import environment from "@/environment";
import { problemStatusOf } from "@/lib/problem-detail";

// The document supplies the first answer. Navigation never spends a public read to refresh it.
const initial = { published: environment.publicUsage, started: 0, confirmed: 0 };
export const publication = queryOptions({
	// oxlint-disable-next-line hephaestus/no-manual-query-key -- Navigation has no API operation of its own.
	queryKey: ["public-usage-published"],
	queryFn: skipToken,
	initialData: initial,
	gcTime: Infinity,
});

export function usePublicUsagePublished(): boolean {
	return (
		useQuery({ ...publication, select: (answer) => answer.published }).data ?? initial.published
	);
}

// Order reads by start in this document. A later failure leaves an earlier read free to answer.
function beginRead(client: QueryClient, signal: AbortSignal) {
	const current = client.getQueryData(publication.queryKey) ?? initial;
	const started = current.started + 1;
	client.setQueryData(publication.queryKey, { ...current, started });
	return (published: boolean) => {
		const answer = client.getQueryData(publication.queryKey);
		if (signal.aborted || !answer || started <= answer.confirmed) {
			return false;
		}
		client.setQueryData(publication.queryKey, { ...answer, published, confirmed: started });
		return started === answer.started;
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
				throw error;
			}
		},
	});
}

// Reset the cached query directly. resetQueries also fetches active figures and spends a public read.
function withdrawFigures(client: QueryClient) {
	client.getQueryCache().find({ queryKey: getPublicUsageQueryKey() })?.reset();
}

export function publicUsagePolicyOptions() {
	return queryOptions({
		queryKey: getPublicUsagePolicyQueryKey(),
		queryFn: async ({ client, signal }) => {
			const confirm = beginRead(client, signal);
			const { data } = await getPublicUsagePolicy({ signal, throwOnError: true });
			const latest = confirm(data.allowed);
			if (latest && !data.allowed) {
				withdrawFigures(client);
			}
			return data;
		},
	});
}

export function publicUsageSaved(client: QueryClient, published: boolean) {
	client.setQueryData(publication.queryKey, (answer = initial) => ({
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
		withdrawFigures(client);
	}
}
