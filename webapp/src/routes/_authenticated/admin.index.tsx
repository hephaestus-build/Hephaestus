import { useQuery } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";

import {
	adminGetInstanceOverviewOptions,
	getProvidersOptions,
} from "@/api/@tanstack/react-query.gen";
import { InstanceOverviewPage } from "@/areas/operations/admin/instance/InstanceOverviewPage";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { instanceAdminHead } from "@/lib/page-title";
import { offersAppInstallations } from "@/lib/provider/app-installations";
import { retainedRead } from "@/runtime/tanstack-query/retained-read";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

import { AdminSilentMode } from "./-AdminSilentMode";
import { useServerReadiness } from "./-ServerReadiness";

export const Route = createFileRoute("/_authenticated/admin/")({
	head: instanceAdminHead(PAGE_LABELS["instance-overview"]),
	component: AdminOverviewRoute,
});

function AdminOverviewRoute() {
	const options = adminGetInstanceOverviewOptions();
	const query = useQuery(options);
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	const { data, state } = retainedRead(query);
	const { cards, release, configuration } = useServerReadiness();
	const providersOptions = getProvidersOptions();
	const providers = useQuery(providersOptions);
	useQueryReadRefusal(providersOptions.queryKey, providers.isError, providers.error);
	const providerData = retainedRead(providers).data;

	const page =
		data === undefined
			? undefined
			: {
					status: "ready" as const,
					overview: {
						...data,
						release,
						configuration,
						installationsAwaitingApproval:
							providerData === undefined || offersAppInstallations(providerData)
								? data.installationsAwaitingApproval
								: 0,
					},
					refreshFailed: query.isError,
					pending: query.isFetching,
					onRetry: () => {
						void query.refetch({ cancelRefetch: false });
					},
				};
	return (
		<InstanceOverviewPage
			silentMode={<AdminSilentMode />}
			readiness={cards}
			state={page ?? (state.status === "ready" ? { status: "loading" } : state)}
		/>
	);
}
