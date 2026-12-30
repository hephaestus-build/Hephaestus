import { useQuery } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";
import { readRetry } from "@/lib/panel-state";

import {
	publicUsageOptions,
	usePublicUsagePublished,
} from "@/areas/operations/hooks/use-public-usage-published";
import {
	PublicUsagePage,
	type PublicUsagePageState,
} from "@/areas/operations/public-usage/PublicUsagePage";
import { HOME_BACK_PARENT, PageBack } from "@/components/patterns/details/PageBack";
import { pageHead } from "@/lib/page-title";
import { problemStatusOf } from "@/lib/problem-detail";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export const Route = createFileRoute("/usage")({
	head: pageHead("Statistics"),
	component: PublicUsageRoute,
});

function PublicUsageRoute() {
	// A 404 means that the page is off, so the reader decides about another try.
	const options = publicUsageOptions();
	const usage = useQuery(options);
	useQueryReadRefusal(options.queryKey, usage.isError, usage.error);
	const published = usePublicUsagePublished();
	let state: PublicUsagePageState = { status: "loading" };
	if (
		problemStatusOf(usage.error) === 404 ||
		(usage.isPending && usage.fetchStatus === "idle") ||
		(!published && usage.isSuccess)
	) {
		state = { status: "unavailable" };
	} else if (published && usage.data !== undefined) {
		state = { status: "ready", figures: usage.data.figures };
	} else if (usage.isError) {
		state = { status: "error", error: usage.error, ...readRetry(usage) };
	}
	return <PublicUsagePage back={<PageBack parent={HOME_BACK_PARENT} />} state={state} />;
}
