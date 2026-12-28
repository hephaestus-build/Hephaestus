import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute, redirect, Link } from "@tanstack/react-router";
import type { ReactNode } from "react";
import {
	getInstanceCatalogOptions,
	getInstanceCatalogQueryKey,
	getInstanceDefinitionOptionsOptions,
	getCatalogGroupQueryKey,
	getCatalogPracticeQueryKey,
} from "@/api/@tanstack/react-query.gen";
import { acknowledgeCatalogGroup, acknowledgeCatalogPractice } from "@/api/sdk.gen";
import type { CatalogGroup, CatalogPractice } from "@/api/types.gen";
import { CatalogReader } from "@/areas/practices/admin/catalog/CatalogReader";
import { PracticeTreeSkeleton } from "@/areas/practices/admin/practices/PracticeSkeletons";
import { ManageButton } from "@/components/patterns/page/ManagePage";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { instanceAdminHead } from "@/lib/page-title";
import { combineReadFailures } from "@/lib/panel-state";
import { problemStatusOf, problemDetailOf } from "@/lib/problem-detail";
import { useSearchState } from "@/lib/search-params";
import { toast } from "@/lib/toast";

export const Route = createFileRoute("/_authenticated/admin/catalog/")({
	head: instanceAdminHead(PAGE_LABELS["practice-catalog"]),
	component: ReadCatalog,
	beforeLoad: ({ search }) => {
		if (search.detail && search.detail.length > 0) {
			throw redirect({ to: "/admin/catalog/manage", search, replace: true });
		}
	},
});

function ReadCatalog() {
	const search = Route.useSearch();
	const setSearch = useSearchState();
	const client = useQueryClient();
	const catalog = useQuery(getInstanceCatalogOptions());
	const options = useQuery(getInstanceDefinitionOptionsOptions());
	const failure = combineReadFailures([catalog, options]);
	const keep = useMutation({
		mutationFn: async (entry: CatalogGroup | CatalogPractice) => {
			const path = { slug: entry.slug };
			const headers = { "If-Match": `"${entry.etag}"` };
			const { data } =
				"definition" in entry
					? await acknowledgeCatalogPractice({ path, headers, throwOnError: true })
					: await acknowledgeCatalogGroup({ path, headers, throwOnError: true });
			return data;
		},
		onSuccess: (updated) => {
			const path = { slug: updated.slug };
			if ("definition" in updated) {
				client.setQueryData(getCatalogPracticeQueryKey({ path }), updated);
			} else {
				client.setQueryData(getCatalogGroupQueryKey({ path }), updated);
			}
			toast.success("Saved version kept");
		},
		onError: (error, entry) => {
			if (problemStatusOf(error) === 412) {
				const path = { slug: entry.slug };
				void client.invalidateQueries({
					queryKey:
						"definition" in entry
							? getCatalogPracticeQueryKey({ path })
							: getCatalogGroupQueryKey({ path }),
				});
				toast.error("The catalog changed. Review the latest version before you decide.");
				return;
			}
			toast.error("We could not keep the saved version", { description: problemDetailOf(error) });
		},
		onSettled: async () => client.invalidateQueries({ queryKey: getInstanceCatalogQueryKey() }),
	});
	let body: ReactNode;
	if (failure) {
		body = (
			<QueryErrorAlert
				title="We could not load the practice catalog"
				error={failure.error}
				pending={failure.pending}
				onRetry={failure.onRetry}
			/>
		);
	} else if (catalog.data && options.data) {
		body = (
			<CatalogReader
				catalog={catalog.data}
				options={options.data}
				search={search}
				keeping={keep.isPending ? keep.variables : undefined}
				onKeep={(entry) => keep.mutate(entry)}
				onSearchChange={(next) => {
					void setSearch(
						(previous) => ({
							...previous,
							q: undefined,
							kind: undefined,
							status: undefined,
							review: undefined,
							...next,
						}),
						{ replace: true },
					);
				}}
			/>
		);
	} else {
		body = <PracticeTreeSkeleton groups={3} practicesPerGroup={3} />;
	}

	return (
		<PageLayout>
			<PageHeader
				title={PAGE_LABELS["practice-catalog"]}
				actions={<ManageButton render={<Link to="/admin/catalog/manage" search={search} />} />}
			/>
			{body}
		</PageLayout>
	);
}
