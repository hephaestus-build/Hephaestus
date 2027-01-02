import { useQuery } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";
import { readRetry } from "@/lib/panel-state";

import {
	PublicUsagePage,
	type PublicUsagePageState,
} from "@/areas/operations/installation/public-usage/PublicUsagePage";
import { publicUsageOptions } from "@/areas/operations/installation/public-usage/use-public-usage-published";
import { HOME_BACK_PARENT, PageBack } from "@/components/patterns/details/PageBack";
import { problemStatusOf } from "@/lib/problem-detail";
import { pageHead } from "@/modules/platform/navigation/shared/page-title";

export const Route = createFileRoute("/usage")({
	head: pageHead("Statistics"),
	component: PublicUsageRoute,
});

function PublicUsageRoute() {
	// A 404 means that the page is off, so the reader decides about another try.
	const usage = useQuery(publicUsageOptions());
	let state: PublicUsagePageState = { status: "loading" };
	if (problemStatusOf(usage.error) === 404 || (usage.isPending && usage.fetchStatus === "idle")) {
		state = { status: "unavailable" };
	} else if (usage.data !== undefined) {
		state = { status: "ready", figures: usage.data.figures };
	} else if (usage.isError) {
		state = { status: "error", error: usage.error, ...readRetry(usage) };
	}
	return <PublicUsagePage back={<PageBack parent={HOME_BACK_PARENT} />} state={state} />;
}
