import { useQuery } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";

import { z } from "zod";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { retainedRead, retainedReadFailure } from "@/runtime/tanstack-query/retained-read";

import {
	adminGetLlmUsageReportOptions,
	adminGetWorkspaceHealthOptions,
	adminListWorkspacesOptions,
	getProvidersOptions,
	listGitHubInstallationsOptions,
} from "@/api/@tanstack/react-query.gen";
import {
	currentMonthUtc,
	purseCap,
	unchosenState,
} from "@/areas/ai-models/admin/usage/usage-utils";
import { REVIEW_FILTERS } from "@/areas/workspaces/admin/workspaces/workspace-review-flow";
import { WorkspaceDirectory } from "@/areas/workspaces/admin/workspaces/WorkspaceDirectory";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { instanceAdminHead } from "@/lib/page-title";
import { offersAppInstallations } from "@/lib/provider/app-installations";
import { useSearchState } from "@/lib/search-params";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

import { useServerOperationsQuery } from "./-use-server-operations";

export const Route = createFileRoute("/_authenticated/admin/workspaces/")({
	head: instanceAdminHead(PAGE_LABELS["instance-workspaces"]),
	validateSearch: z.object({
		q: z.string().max(200).optional().catch(undefined),
		health: z.enum(["refused", "no-budget", "no-owner", "limit"]).optional().catch(undefined),
		reviews: z.enum(REVIEW_FILTERS).optional().catch(undefined),
	}),
	component: AdminWorkspacesPage,
});

function AdminWorkspacesPage() {
	const setSearch = useSearchState();
	const filters = Route.useSearch();
	const { health, reviews } = filters;

	const listOptions = adminListWorkspacesOptions();
	const listQuery = useQuery(listOptions);
	useQueryReadRefusal(listOptions.queryKey, listQuery.isError, listQuery.error);
	const list = retainedRead(listQuery);
	const operations = retainedRead(useServerOperationsQuery());
	const flowFailure = retainedReadFailure(operations.state);
	const healthOptions = adminGetWorkspaceHealthOptions();
	const healthQuery = useQuery(healthOptions);
	useQueryReadRefusal(healthOptions.queryKey, healthQuery.isError, healthQuery.error);
	const healthRead = retainedRead(healthQuery);
	const usageOptions = adminGetLlmUsageReportOptions({ query: { month: currentMonthUtc() } });
	const usageQuery = useQuery(usageOptions);
	useQueryReadRefusal(usageOptions.queryKey, usageQuery.isError, usageQuery.error);
	const usage = retainedRead(usageQuery);
	const sharedBudgets = usage.data?.workspaces.map((row) => {
		const { spendUsd, capUsd, choice, verdict } = purseCap(row, "SHARED");
		return {
			workspaceSlug: row.workspaceSlug,
			spendUsd,
			capUsd,
			unchosen: unchosenState(choice) !== null,
			verdict,
		};
	});
	const providersOptions = getProvidersOptions();
	const providers = useQuery(providersOptions);
	useQueryReadRefusal(providersOptions.queryKey, providers.isError, providers.error);
	const showsInstallations = offersAppInstallations(retainedRead(providers).data);
	const installations = useQuery({
		...listGitHubInstallationsOptions(),
		enabled: showsInstallations,
	});
	const awaiting =
		!showsInstallations || installations.isError
			? undefined
			: installations.data?.filter((item) => item.waitsFor === "APPROVAL").length;
	const states = [list.state];
	if (health === "refused" || health === "no-budget") {
		states.push(healthRead.state);
	}
	if (health === "limit") {
		states.push(usage.state);
	}
	if (reviews !== undefined) {
		states.push(operations.state);
	}
	const state =
		states.find((entry) => entry.status === "error") ??
		states.find((entry) => entry.status === "loading") ??
		states.find((entry) => retainedReadFailure(entry) !== undefined) ??
		list.state;

	const flows = operations.data;
	return (
		<WorkspaceDirectory
			data={list.data}
			healthData={healthRead.state.status === "error" ? null : healthRead.data}
			state={state}
			operations={operations.state.status === "error" ? null : flows}
			awaiting={awaiting}
			sharedBudgets={usage.state.status === "error" ? null : sharedBudgets}
			filters={filters}
			onChange={(next, replace) => {
				void setSearch(() => ({ ...next }), { replace });
			}}
			notice={
				reviews === undefined &&
				state.status === "ready" &&
				flowFailure && (
					<QueryErrorAlert
						title={
							flows ? "Review activity may be out of date" : "We could not load review activity"
						}
						{...flowFailure}
					/>
				)
			}
		/>
	);
}
