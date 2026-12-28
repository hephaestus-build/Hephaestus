import { useMutation, useQuery } from "@tanstack/react-query";
import { createFileRoute, Link, redirect } from "@tanstack/react-router";

import {
	getPracticeDefinitionOptionsOptions,
	listAdoptablePracticesOptions,
	listPracticeGroupsOptions,
} from "@/api/@tanstack/react-query.gen";
import { createPractice, listAdminPracticePages } from "@/api/sdk.gen";
import type { CreatePracticeRequest } from "@/api/types.gen";
import { parseAdoptablePractices } from "@/areas/practices/admin/practices/catalog-adoption";
import {
	PRACTICE_SETUP_LEVEL_LABELS,
	practiceSetupSearchSchema,
} from "@/areas/practices/admin/practices/practice-search";
import { WorkspaceAvailablePracticeList } from "@/areas/practices/admin/practices/WorkspaceAvailablePracticeList";
import { WorkspacePracticeForm } from "@/areas/practices/admin/practices/WorkspacePracticeForm";
import { parseDetailStack } from "@/components/patterns/details/drawer/detail-stack";
import { DetailDrawerStack } from "@/components/patterns/details/drawer/DetailDrawerStack";
import { levelPathAt } from "@/components/patterns/details/drawer/level-path";
import { useDetailStack } from "@/components/patterns/details/drawer/use-detail-stack";
import { PageBack } from "@/components/patterns/details/PageBack";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import { isProblemType, problemDetailOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { hasMinimumWorkspaceRole } from "@/lib/workspace-roles";
import { InlineAdminPasskey } from "@/routes/-InlineAdminPasskey";
import { resolveWorkspaceMembership } from "@/runtime/auth/guard";
import { inlinePasskey } from "@/runtime/auth/passkey-challenge";

import { PracticeCatalogPreview } from "./-PracticeCatalogPreview";
import { ImportPractice } from "./admin/practices/-ImportPractice";
import { useRefreshPractices } from "./admin/practices/-refresh-practices";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/practices_/new")({
	staticData: { workspaceAccess: { role: "ADMIN", instanceAdmin: true } },
	validateSearch: practiceSetupSearchSchema,
	beforeLoad: async ({ context, params }) => {
		if (context.administrationWorkspace === undefined) {
			const membership = await resolveWorkspaceMembership(
				context.queryClient,
				params.workspaceSlug,
			);
			if (!hasMinimumWorkspaceRole(membership?.role, "ADMIN")) {
				throw redirect({
					to: "/w/$workspaceSlug/practices",
					params,
					search: { view: "workspace" },
					replace: true,
				});
			}
		}
	},
	component: AddPracticeRoute,
});

function AddPracticeRoute() {
	const { workspaceSlug } = Route.useParams();
	const navigate = Route.useNavigate();
	const { detail, write } = Route.useSearch();
	const stack = parseDetailStack(detail, ["catalog-group", "catalog-practice", "practice"]);
	const levels = useDetailStack();
	const pathAt = levelPathAt(stack, {
		pageLabel: "Add practice",
		labelOf: (entry) => PRACTICE_SETUP_LEVEL_LABELS[entry.kind],
	});
	const path = { workspaceSlug };
	const changeMode = (next: true | undefined) => {
		void navigate({ search: { write: next }, replace: true, resetScroll: false });
	};
	const refresh = useRefreshPractices(workspaceSlug);
	const catalog = useQuery({
		...listAdoptablePracticesOptions({ path, ...inlinePasskey }),
		select: parseAdoptablePractices,
		enabled: write !== true,
	});
	const options = useQuery({
		...getPracticeDefinitionOptionsOptions({ path, ...inlinePasskey }),
		enabled: write === true,
	});
	const groups = useQuery({
		...listPracticeGroupsOptions({ path, ...inlinePasskey }),
	});
	const open = async (slug: string, version?: string) => {
		await refresh();
		const { data } = await listAdminPracticePages({ path, ...inlinePasskey, throwOnError: true });
		const practice = data.find((each) => each.slug === slug);
		if (!practice) {
			throw new Error("We could not find the saved practice.");
		}
		await navigate({
			to: "/w/$workspaceSlug/practices/$practiceId/{-$practiceTab}",
			params: {
				workspaceSlug,
				practiceId: practice.id,
				practiceTab: version === undefined ? undefined : "versions",
			},
		});
	};
	const save = useMutation({
		mutationFn: async (request: CreatePracticeRequest) => {
			const { data } = await createPractice({
				path,
				...inlinePasskey,
				body: request,
				throwOnError: true,
			});
			await navigate({
				to: "/w/$workspaceSlug/practices/$practiceId/{-$practiceTab}",
				params: { workspaceSlug, practiceId: data.id, practiceTab: "workflow" },
			});
		},
		onError: (error) =>
			toast.error("We could not save the practice", { description: problemDetailOf(error) }),
	});
	const failed = (write === true ? [options, groups] : [catalog, groups]).find(
		(query) => query.isError,
	);
	const retry = () => {
		if (write === true) {
			void options.refetch();
		} else {
			void catalog.refetch();
			void groups.refetch();
		}
	};
	return (
		<PageLayout width="focused">
			<PageHeader
				back={
					<PageBack
						parent={{
							path: `/w/${encodeURIComponent(workspaceSlug)}/practices`,
							name: "Practices",
						}}
					/>
				}
				title="Add practice"
				actions={
					<>
						<Button
							variant={write === true ? "outline" : "default"}
							onClick={() => changeMode(undefined)}
						>
							From the catalog
						</Button>
						<Button
							variant={write === true ? "default" : "outline"}
							onClick={() => changeMode(true)}
						>
							Write a practice
						</Button>
						<ImportPractice workspaceSlug={workspaceSlug} onSaved={open} />
					</>
				}
			/>
			{failed &&
				(isProblemType(failed.error, "passkey-required") ? (
					<InlineAdminPasskey onVerified={retry} />
				) : (
					<QueryErrorAlert
						title="We could not load practices"
						error={failed.error}
						pending={failed.isFetching}
						onRetry={retry}
					/>
				))}
			{!failed &&
				write !== true &&
				(catalog.data && groups.data ? (
					<Section title="Practice catalog">
						<WorkspaceAvailablePracticeList
							practices={catalog.data}
							existingGroupSlugs={new Set(groups.data.map(({ slug }) => slug))}
						/>
					</Section>
				) : (
					<Skeleton className="h-32 w-full" />
				))}
			<DetailDrawerStack stack={stack} onClose={levels.close}>
				{(entry, level) => (
					<PracticeCatalogPreview
						key={`${entry.kind}:${entry.id}`}
						workspaceSlug={workspaceSlug}
						entry={entry}
						nested={level.nested}
						path={pathAt(level)}
						onOpen={open}
						onGroupSaved={async () => {
							await refresh();
							await Promise.all([catalog.refetch(), groups.refetch()]);
							levels.close(level.depth);
						}}
						onPracticePreview={(slug) => levels.open({ kind: "catalog-practice", id: slug })}
					/>
				)}
			</DetailDrawerStack>
			{!failed &&
				write === true &&
				(options.data && groups.data ? (
					<WorkspacePracticeForm
						mode="create"
						workspaceSlug={workspaceSlug}
						groups={groups.data}
						definitionOptions={options.data}
						pending={save.isPending}
						onSubmit={async (request) => save.mutateAsync(request)}
						cancel={
							<Button
								variant="ghost"
								render={
									<Link
										to="/w/$workspaceSlug/practices"
										params={{ workspaceSlug }}
										search={{ view: "workspace" }}
									/>
								}
							>
								Cancel
							</Button>
						}
					/>
				) : (
					<Skeleton className="h-32 w-full" />
				))}
		</PageLayout>
	);
}
