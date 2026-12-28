import { useQuery } from "@tanstack/react-query";
import { createFileRoute, Link } from "@tanstack/react-router";
import { useDeferredValue } from "react";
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
import { AdminWorkspacesTable } from "@/areas/workspaces/admin/workspaces/AdminWorkspacesTable";
import {
	REVIEW_FILTERS,
	matchesReviewFilter,
} from "@/areas/workspaces/admin/workspaces/workspace-review-flow";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { FilterToggle } from "@/components/patterns/results/FilterToggle";
import { FilterToolbar } from "@/components/patterns/results/FilterToolbar";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { InlineLink } from "@/components/ui/inline-link";
import { SearchInput } from "@/components/ui/input-group";
import { Label } from "@/components/ui/label";
import { formatNumber } from "@/lib/numbers";
import { instanceAdminHead } from "@/lib/page-title";
import {
	APP_INSTALLATION_PROVIDER_LABEL,
	offersAppInstallations,
} from "@/lib/provider/app-installations";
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
	const { q: search = "", health, reviews } = Route.useSearch();
	const deferredSearch = useDeferredValue(search);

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

	const term = deferredSearch.trim().toLowerCase();
	const all = list.data ?? [];
	const matching = term
		? all.filter((ws) =>
				[
					ws.displayName,
					ws.workspaceSlug,
					ws.accountLogin,
					ws.ownerLogin,
					ws.status,
					ws.providerType,
				].some((field) => field?.toLowerCase().includes(term) === true),
			)
		: all;

	const flows = operations.data;
	const reviewIds =
		reviews && flows
			? new Set(
					flows.workspaces
						.filter((row) => matchesReviewFilter(row, flows.asOf, reviews))
						.map((row) => row.workspaceId),
				)
			: undefined;
	const candidates = reviewIds ? matching.filter((ws) => reviewIds.has(ws.id)) : matching;

	const refused = new Set(healthRead.data?.refusedWorkspaceIds);
	const unchosen = new Set(healthRead.data?.unchosenBudgetWorkspaceIds);
	const exhausted = new Set(
		sharedBudgets?.filter((row) => row.verdict === "EXHAUSTED").map((row) => row.workspaceSlug),
	);
	const groups = {
		limit: candidates.filter((ws) => exhausted.has(ws.workspaceSlug)),
		all: candidates,
		"no-owner": candidates.filter((ws) => !ws.hasOwner && ws.status !== "PURGED"),
		refused: candidates.filter((ws) => refused.has(ws.id)),
		"no-budget": candidates.filter((ws) => unchosen.has(ws.id)),
	};
	const workspaces = groups[health ?? "all"];
	function labelFor(key: keyof typeof groups, label: string) {
		if (
			!list.data ||
			(key === "limit" && !usage.data) ||
			(reviews && !flows) ||
			((key === "refused" || key === "no-budget") && !healthRead.data)
		) {
			return label;
		}
		return `${label} ${formatNumber(groups[key].length)}`;
	}
	const hasFilter = search.length > 0 || health !== undefined || reviews !== undefined;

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
				hasFilter={hasFilter}
				onReset={() => {
					void setSearch(
						(previous) => ({ ...previous, q: undefined, health: undefined, reviews: undefined }),
						{ replace: true },
					);
				}}
			>
				<Label htmlFor="admin-workspaces-search" className="sr-only">
					Search workspaces
				</Label>
				<SearchInput
					id="admin-workspaces-search"
					className="w-full sm:max-w-64"
					placeholder="Search workspaces…"
					value={search}
					onValueChange={(value) => {
						void setSearch((previous) => ({ ...previous, q: value || undefined }), {
							replace: true,
						});
					}}
				/>
				<FilterToggle
					label="Show"
					value={health ?? "all"}
					options={[
						{ value: "all", label: labelFor("all", "All") },
						{ value: "no-owner", label: labelFor("no-owner", "No owner") },
						{ value: "refused", label: labelFor("refused", "Refused connection") },
						{ value: "limit", label: labelFor("limit", "Shared limit reached") },
						{ value: "no-budget", label: labelFor("no-budget", "No budget") },
					]}
					onChange={(value) => {
						void setSearch((previous) => ({
							...previous,
							health: value === "all" ? undefined : value,
						}));
					}}
				/>
				<FilterToggle
					label="Review activity"
					value={reviews ?? "all"}
					options={[
						{ value: "all", label: "All reviews" },
						{ value: "failed", label: "Failed in the last 6 hours" },
						{ value: "stuck", label: "On hold" },
						{ value: "model", label: "Model hold" },
						{ value: "unassigned", label: "No review model" },
						{ value: "budget", label: "Budget hold" },
						{ value: "silent", label: "No requests in 30 days" },
					]}
					onChange={(value) => {
						void setSearch((previous) => ({
							...previous,
							reviews: value === "all" ? undefined : value,
						}));
					}}
				/>
			</FilterToolbar>

			{reviews === undefined && state.status === "ready" && flowFailure && (
				<QueryErrorAlert
					title={flows ? "Review activity may be out of date" : "We could not load review activity"}
					{...flowFailure}
				/>
			)}
			<AdminWorkspacesTable
				workspaces={workspaces}
				operationalStatus={healthRead.state.status === "error" ? null : healthRead.data?.workspaces}
				sharedBudgets={usage.state.status === "error" ? null : sharedBudgets}
				state={state}
				operations={operations.state.status === "error" ? null : flows}
				hasSearch={hasFilter}
			/>
		</PageLayout>
	);
}
