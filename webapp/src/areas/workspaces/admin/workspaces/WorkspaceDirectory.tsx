import { Link } from "@tanstack/react-router";
import { useDeferredValue, type ReactNode } from "react";
import type { AdminWorkspaceView, AdminWorkspaceHealth } from "@/api/types.gen";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { FilterToolbar } from "@/components/patterns/results/FilterToolbar";
import { InlineLink } from "@/components/ui/inline-link";
import { SearchInput } from "@/components/ui/input-group";
import { Label } from "@/components/ui/label";
import {
	Select,
	SelectTrigger,
	SelectValue,
	SelectContent,
	requireSelection,
} from "@/components/ui/select";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { formatNumber } from "@/lib/numbers";
import { APP_INSTALLATION_PROVIDER_LABEL } from "@/lib/provider/app-installations";
import { AdminWorkspacesTable, type AdminWorkspacesTableProps } from "./AdminWorkspacesTable";
import { matchesReviewFilter, type REVIEW_FILTERS } from "./workspace-review-flow";

interface Filters {
	q?: string;
	health?: "refused" | "no-budget" | "no-owner" | "limit";
	reviews?: (typeof REVIEW_FILTERS)[number];
}
interface Props extends Pick<AdminWorkspacesTableProps, "state" | "sharedBudgets" | "operations"> {
	data?: AdminWorkspaceView[];
	healthData?: AdminWorkspaceHealth | null;
	awaiting?: number;
	filters: Filters;
	onChange: (filters: Filters, replace?: boolean) => void;
	notice?: ReactNode;
}
export function WorkspaceDirectory({
	data,
	healthData,
	sharedBudgets,
	state,
	operations: flows,
	awaiting,
	filters,
	onChange,
	notice,
}: Props) {
	const { q: search = "", health, reviews } = filters;
	const deferredSearch = useDeferredValue(search);
	const term = deferredSearch.trim().toLowerCase();
	const all = data ?? [];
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

	const refused = new Set(healthData?.refusedWorkspaceIds);
	const unchosen = new Set(healthData?.unchosenBudgetWorkspaceIds);
	const exhausted = new Set(
		sharedBudgets?.filter((row) => row.verdict === "EXHAUSTED").map((row) => row.workspaceSlug),
	);
	const byId = new Map(flows?.workspaces.map((flow) => [flow.workspaceId, flow]));
	const attention = [
		{
			value: "no-owner",
			label: "No owner",
			matches: (ws: AdminWorkspaceView) => !ws.hasOwner && ws.status !== "PURGED",
		},
		{
			value: "refused",
			label: "Refused connection",
			matches: (ws: AdminWorkspaceView) => refused.has(ws.id),
		},
		{
			value: "limit",
			label: "Shared limit reached",
			matches: (ws: AdminWorkspaceView) => exhausted.has(ws.workspaceSlug),
		},
		{
			value: "no-budget",
			label: "No budget",
			matches: (ws: AdminWorkspaceView) => unchosen.has(ws.id),
		},
	] as const;
	const activity = [
		{ value: "failed", label: "Failed in the last 6 hours" },
		{ value: "stuck", label: "On hold" },
		{ value: "model", label: "Model hold" },
		{ value: "unassigned", label: "No review model" },
		{ value: "budget", label: "Budget hold" },
		{ value: "silent", label: "No requests in 30 days" },
	] as const;
	function matchesActivity(ws: AdminWorkspaceView, value: NonNullable<Filters["reviews"]>) {
		const flow = byId.get(ws.id);
		return flows != null && flow != null && matchesReviewFilter(flow, flows.asOf, value);
	}
	const selected = attention.find((entry) => entry.value === health);
	const inState = selected ? matching.filter(selected.matches) : matching;
	const inActivity =
		reviews && flows ? matching.filter((ws) => matchesActivity(ws, reviews)) : matching;
	const workspaces = selected ? inActivity.filter(selected.matches) : inActivity;
	const healthItems = attention.flatMap(({ value, label, matches }) => {
		const count = inActivity.filter(matches).length;
		return count || health === value
			? [{ value, label: count ? `${label} (${formatNumber(count)})` : label }]
			: [];
	});
	const reviewItems = activity.flatMap(({ value, label }) => {
		const count = inState.filter((ws) => matchesActivity(ws, value)).length;
		return count || reviews === value
			? [{ value, label: count ? `${label} (${formatNumber(count)})` : label }]
			: [];
	});
	const hasFilter = search.length > 0 || health !== undefined || reviews !== undefined;

	return (
		<PageLayout>
			<PageHeader title={PAGE_LABELS["instance-workspaces"]} />

			{awaiting != null && awaiting > 0 ? (
				<InlineLink render={<Link to="/admin/workspaces/access" hash="github-installations" />}>
					{awaiting === 1
						? `1 ${APP_INSTALLATION_PROVIDER_LABEL} installation needs approval`
						: `${awaiting} ${APP_INSTALLATION_PROVIDER_LABEL} installations need approval`}
				</InlineLink>
			) : null}

			<FilterToolbar
				hasFilter={hasFilter}
				onReset={() => {
					onChange({}, true);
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
						onChange({ ...filters, q: value || undefined }, true);
					}}
				/>
				{healthItems.length > 0 && (
					<Select
						items={[{ value: "all" as const, label: "All workspaces" }, ...healthItems]}
						value={health ?? null}
						onValueChange={requireSelection((value) =>
							onChange({ ...filters, health: value === "all" ? undefined : value }),
						)}
					>
						<SelectTrigger aria-label="Needs attention">
							<SelectValue placeholder="Needs attention" />
						</SelectTrigger>
						<SelectContent aria-label="Needs attention" />
					</Select>
				)}
				{reviewItems.length > 0 && (
					<Select
						items={[{ value: "all" as const, label: "All reviews" }, ...reviewItems]}
						value={reviews ?? null}
						onValueChange={requireSelection((value) =>
							onChange({ ...filters, reviews: value === "all" ? undefined : value }),
						)}
					>
						<SelectTrigger aria-label="Reviews">
							<SelectValue placeholder="Reviews" />
						</SelectTrigger>
						<SelectContent aria-label="Reviews" />
					</Select>
				)}
			</FilterToolbar>

			{notice}
			<AdminWorkspacesTable
				workspaces={workspaces}
				showFailures={reviews === "failed"}
				operationalStatus={healthData === null ? null : healthData?.workspaces}
				sharedBudgets={sharedBudgets}
				state={state}
				operations={flows}
				hasSearch={hasFilter}
			/>
		</PageLayout>
	);
}
