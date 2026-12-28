import { useQuery } from "@tanstack/react-query";
import { createFileRoute, redirect } from "@tanstack/react-router";

import {
	adminGetInstanceOverviewOptions,
	adminGetServerActivityOptions,
	getProvidersOptions,
} from "@/api/@tanstack/react-query.gen";
import { InstanceOverviewPage } from "@/areas/operations/admin/instance/InstanceOverviewPage";
import { ServerActivityPanel } from "@/areas/operations/admin/instance/ServerActivityPanel";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { instanceAdminHead } from "@/lib/page-title";
import { panelState } from "@/lib/panel-state";
import { offersAppInstallations } from "@/lib/provider/app-installations";
import { retainedRead } from "@/runtime/tanstack-query/retained-read";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

import { useServerReadiness } from "./-ServerReadiness";
import { useServerOperations } from "./-use-server-operations";

export const Route = createFileRoute("/_authenticated/admin/")({
	head: instanceAdminHead(PAGE_LABELS["instance-overview"]),
	beforeLoad: ({ location, search }) => {
		if (["silent-mode", "held-sends"].includes(location.hash)) {
			throw redirect({ to: "/admin/settings", search, hash: location.hash, replace: true });
		}
	},
	component: AdminOverviewRoute,
});

function AdminOverviewRoute() {
	const options = adminGetInstanceOverviewOptions();
	const query = useQuery(options);
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	const { data, state } = retainedRead(query);
	const readiness = useServerReadiness();
	const operations = useServerOperations();
	const activityOptions = adminGetServerActivityOptions();
	const activity = useQuery(activityOptions);
	useQueryReadRefusal(activityOptions.queryKey, activity.isError, activity.error);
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
			readiness={readiness}
			operations={operations}
			activity={
				<ServerActivityPanel
					state={panelState(activity, (record) => ({ status: "ready" as const, activity: record }))}
					days={operations.status === "ready" ? operations.operations.days : undefined}
					releases={data?.release?.history}
				/>
			}
			state={page ?? (state.status === "ready" ? { status: "loading" } : state)}
		/>
	);
}
