import { useQuery } from "@tanstack/react-query";
import { createFileRoute, Link, useNavigate } from "@tanstack/react-router";
import { useDeferredValue } from "react";
import { z } from "zod";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { retainedRead } from "@/runtime/tanstack-query/retained-read";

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
import { AdminWorkspacesTable } from "@/areas/workspaces/admin/workspaces/AdminWorkspacesTable";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { FilterToggle } from "@/components/patterns/results/FilterToggle";
import { FilterToolbar } from "@/components/patterns/results/FilterToolbar";
import { InlineLink } from "@/components/ui/inline-link";
import { SearchInput } from "@/components/ui/input-group";
import { Label } from "@/components/ui/label";
import { instanceAdminHead } from "@/lib/page-title";
import {
	APP_INSTALLATION_PROVIDER_LABEL,
	offersAppInstallations,
} from "@/lib/provider/app-installations";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export const Route = createFileRoute("/_authenticated/admin/workspaces/")({
	head: instanceAdminHead(PAGE_LABELS["instance-workspaces"]),
	validateSearch: z.object({
		q: z.string().max(200).optional().catch(undefined),
		health: z.enum(["refused", "no-budget"]).optional().catch(undefined),
	}),
	component: AdminWorkspacesPage,
});

function AdminWorkspacesPage() {
	const navigate = useNavigate({ from: Route.fullPath });
	const { q: search = "", health } = Route.useSearch();
	const deferredSearch = useDeferredValue(search);

	const listOptions = adminListWorkspacesOptions();
	const listQuery = useQuery(listOptions);
	useQueryReadRefusal(listOptions.queryKey, listQuery.isError, listQuery.error);
	const list = retainedRead(listQuery);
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
			unknownCost: verdict === "UNVERIFIABLE",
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
	const matches =
		health === "refused"
			? healthRead.data?.refusedWorkspaceIds
			: healthRead.data?.unchosenBudgetWorkspaceIds;
	const ids = new Set(matches);
	const all = (list.data ?? []).filter(
		(workspace) => health === undefined || ids.has(workspace.id),
	);
	const state =
		health !== undefined &&
		list.state.status === "ready" &&
		(healthRead.state.status !== "ready" || healthRead.state.refreshFailure !== undefined)
			? healthRead.state
			: list.state;

	const term = deferredSearch.trim().toLowerCase();
	const workspaces = term
		? all.filter((ws) =>
				[
					ws.displayName,
					ws.workspaceSlug,
					ws.accountLogin,
					ws.ownerLogin,
					ws.status,
					ws.providerType,
				]
					.filter(Boolean)
					.some((field) => field?.toLowerCase().includes(term) === true),
			)
		: all;

	return (
		<PageLayout>
			<PageHeader title={PAGE_LABELS["instance-workspaces"]} />

			{awaiting != null && awaiting > 0 ? (
				<InlineLink render={<Link to="/admin/workspaces/access" hash="github-installations" />}>
					{awaiting === 1
						? `1 ${APP_INSTALLATION_PROVIDER_LABEL} installation waits`
						: `${awaiting} ${APP_INSTALLATION_PROVIDER_LABEL} installations wait`}
				</InlineLink>
			) : null}

			<FilterToolbar
				hasFilter={search.length > 0 || health !== undefined}
				onReset={() => {
					void navigate({ search: {}, replace: true, resetScroll: false });
				}}
			>
				<Label htmlFor="admin-workspaces-search" className="sr-only">
					Search workspaces
				</Label>
				<SearchInput
					id="admin-workspaces-search"
					placeholder="Search workspaces…"
					value={search}
					onChange={(event) => {
						void navigate({
							search: (previous) => ({ ...previous, q: event.target.value || undefined }),
							replace: true,
							resetScroll: false,
						});
					}}
				/>
				<FilterToggle
					label="Show"
					value={health ?? "all"}
					options={[
						{ value: "all", label: "All" },
						{ value: "refused", label: "Refused connection" },
						{ value: "no-budget", label: "No budget" },
					]}
					onChange={(value) => {
						void navigate({
							search: (previous) => ({ ...previous, health: value === "all" ? undefined : value }),
							resetScroll: false,
						});
					}}
				/>
			</FilterToolbar>

			<AdminWorkspacesTable
				workspaces={workspaces}
				operationalStatus={healthRead.state.status === "error" ? null : healthRead.data?.workspaces}
				sharedBudgets={usage.state.status === "error" ? null : sharedBudgets}
				state={state}
				hasSearch={term.length > 0 || health !== undefined}
			/>
		</PageLayout>
	);
}
