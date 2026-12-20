import { useQuery } from "@tanstack/react-query";
import { createFileRoute, retainSearchParams } from "@tanstack/react-router";
import { MessageSquarePlus } from "lucide-react";
import { readRetry } from "@/components/common/panel-state";

import { listMyProductFeedbackOptions } from "@/api/@tanstack/react-query.gen";
import { useMyProductFeedbackActions } from "@/areas/operations/hooks/use-my-product-feedback";
import {
	MyProductFeedbackList,
	type MyProductFeedbackListState,
} from "@/areas/operations/product-feedback/MyProductFeedbackList";
import {
	isSettling,
	type ProductFeedbackAction,
} from "@/areas/operations/product-feedback/sharing-copy";
import { HOME_BACK_PARENT, PageBack } from "@/components/layout/PageBack";
import { PageHeader } from "@/components/layout/PageHeader";
import { PageLayout } from "@/components/layout/PageLayout";
import { pageHead } from "@/lib/page-title";
import type { Route as RootRoute } from "@/routes/__root";

const SETTLING_REFRESH_MS = 10_000;

export const Route = createFileRoute("/_authenticated/product-feedback")({
	search: {
		middlewares: [retainSearchParams<typeof RootRoute.types.fullSearchSchema>(["chromeWorkspace"])],
	},
	head: pageHead("Your reports"),
	component: YourProductFeedbackPage,
});

function YourProductFeedbackPage() {
	// A report that can still change on its own is read again, so a hold ends on screen too.
	const reportsQuery = useQuery({
		...listMyProductFeedbackOptions(),
		refetchInterval: (query) =>
			query.state.data?.some((report) => isSettling(report.state)) === true
				? SETTLING_REFRESH_MS
				: false,
	});
	const actions = useMyProductFeedbackActions();

	let state: MyProductFeedbackListState;
	if (reportsQuery.isPending) {
		state = { status: "loading" };
	} else if (reportsQuery.isError) {
		state = {
			status: "error",
			error: reportsQuery.error,
			...readRetry(reportsQuery),
		};
	} else {
		state = { status: "ready", reports: reportsQuery.data };
	}
	const pending: Record<string, ProductFeedbackAction> = {};
	for (const report of reportsQuery.data ?? []) {
		const action = actions.pendingFor(report.id);
		if (action !== undefined) {
			pending[report.id] = action;
		}
	}

	return (
		<PageLayout>
			<PageHeader
				back={<PageBack parent={HOME_BACK_PARENT} />}
				icon={<MessageSquarePlus />}
				title="Your reports"
				description="What you sent, and where each report is now."
			/>
			<MyProductFeedbackList
				state={state}
				pending={pending}
				onKeepPrivate={(report) => actions.keepPrivate(report.id)}
				onEdit={async (report, draft) => actions.edit(report.id, draft)}
				onMakePrivate={(report) => actions.makePrivate(report.id)}
				onAllowPublicChange={(report, allowPublic) => actions.allowPublic(report.id, allowPublic)}
			/>
		</PageLayout>
	);
}
