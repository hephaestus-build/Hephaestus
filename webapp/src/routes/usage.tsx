import { useQuery } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";
import { useEffect } from "react";
import { readRetry } from "@/lib/panel-state";

import { getPublicUsageOptions } from "@/api/@tanstack/react-query.gen";
import { setPublicUsagePublished } from "@/areas/operations/hooks/use-public-usage-published";
import {
	PublicUsagePage,
	type PublicUsagePageState,
} from "@/areas/operations/public-usage/PublicUsagePage";
import { HOME_BACK_PARENT, PageBack } from "@/components/patterns/details/PageBack";
import { pageHead } from "@/lib/page-title";
import { problemStatusOf } from "@/lib/problem-detail";

export const Route = createFileRoute("/usage")({
	head: pageHead("Hephaestus in numbers"),
	component: PublicUsageRoute,
});

function PublicUsageRoute() {
	// A 404 means that the page is off, so the reader decides about another try.
	const usage = useQuery({ ...getPublicUsageOptions(), retry: false });
	let state: PublicUsagePageState = { status: "loading" };
	if (problemStatusOf(usage.error) === 404) {
		state = { status: "unavailable" };
	} else if (usage.data !== undefined) {
		state = { status: "ready", figures: usage.data.figures };
	} else if (usage.isError) {
		state = { status: "error", error: usage.error, ...readRetry(usage) };
	}
	// This visit's answer is newer than the page load: the footer link follows it.
	const { status } = state;
	useEffect(() => {
		if (status === "ready" || status === "unavailable") {
			setPublicUsagePublished(status === "ready");
		}
	}, [status]);
	return <PublicUsagePage back={<PageBack parent={HOME_BACK_PARENT} />} state={state} />;
}
