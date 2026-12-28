import { useMutation, useQuery } from "@tanstack/react-query";
import { createFileRoute, Link } from "@tanstack/react-router";
import { BookOpenIcon } from "lucide-react";
import { useState } from "react";

import { getPracticeDefinitionOptionsOptions, listAdoptablePracticesOptions, listPracticeGroupsOptions } from "@/api/@tanstack/react-query.gen";
import { adoptPractice, createPractice, listAdminPracticePages, previewPracticeAdoption } from "@/api/sdk.gen";
import type { CreatePracticeRequest } from "@/api/types.gen";
import { WorkspacePracticeForm } from "@/areas/practices/admin/practices/WorkspacePracticeForm";
import { PageBack } from "@/components/patterns/details/PageBack";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { Item, ItemActions, ItemContent, ItemDescription, ItemGroup, ItemTitle } from "@/components/ui/item";
import { Skeleton } from "@/components/ui/skeleton";
import { isProblemType, problemDetailOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { InlineAdminPasskey } from "@/routes/-InlineAdminPasskey";
import { inlinePasskey } from "@/runtime/auth/passkey-challenge";

import { ImportPractice } from "./admin/practices/-ImportPractice";
import { useRefreshPractices } from "./admin/practices/-refresh-practices";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/practices_/new")({
	staticData: { workspaceAccess: { role: "ADMIN", instanceAdmin: true } },
	component: AddPracticeRoute,
});

function AddPracticeRoute() {
	const { workspaceSlug } = Route.useParams();
	const navigate = Route.useNavigate();
	const path = { workspaceSlug };
	const [mode, setMode] = useState<"catalog" | "write">("catalog");
	const refresh = useRefreshPractices(workspaceSlug);
	const catalog = useQuery({ ...listAdoptablePracticesOptions({ path, ...inlinePasskey }), enabled: mode === "catalog" });
	const options = useQuery({ ...getPracticeDefinitionOptionsOptions({ path, ...inlinePasskey }), enabled: mode === "write" });
	const groups = useQuery({ ...listPracticeGroupsOptions({ path, ...inlinePasskey }), enabled: mode === "write" });
	const open = async (slug: string, version?: string) => {
		await refresh();
		const { data } = await listAdminPracticePages({ path, ...inlinePasskey, throwOnError: true });
		const practice = data.find((each) => each.slug === slug);
		if (!practice) throw new Error("We could not find the saved practice.");
		await navigate({
			to: "/w/$workspaceSlug/practices/$practiceId/{-$practiceTab}",
			params: { workspaceSlug, practiceId: practice.id, practiceTab: version === undefined ? undefined : "versions" },
		});
	};
	const save = useMutation({
		mutationFn: async (request: CreatePracticeRequest) => {
			const { data } = await createPractice({ path, ...inlinePasskey, body: request, throwOnError: true });
			await navigate({
				to: "/w/$workspaceSlug/practices/$practiceId/{-$practiceTab}",
				params: { workspaceSlug, practiceId: data.id, practiceTab: "workflow" },
			});
		},
		onError: (error) => toast.error("We could not save the practice", { description: problemDetailOf(error) }),
	});
	const adopt = useMutation({
		mutationFn: async (slug: string) => {
			const target = { workspaceSlug, slug };
			const { response } = await previewPracticeAdoption({ path: target, ...inlinePasskey, throwOnError: true });
			const etag = response.headers.get("ETag");
			if (etag === null) throw new Error("We could not read this catalog practice.");
			await adoptPractice({ path: target, headers: { ...inlinePasskey.headers, "If-Match": etag }, throwOnError: true });
			await open(slug);
		},
		onError: (error) => toast.error("We could not add the practice", { description: problemDetailOf(error) }),
	});
	const failed = (mode === "catalog" ? [catalog] : [options, groups]).find((query) => query.isError);
	const retry = () => {
		if (mode === "catalog") void catalog.refetch();
		else { void options.refetch(); void groups.refetch(); }
	};
	return (
		<PageLayout width="focused">
			<PageHeader
				back={<PageBack parent={{ path: `/w/${encodeURIComponent(workspaceSlug)}/practices`, name: "Practices" }} />}
				title="Add practice"
				actions={<>
					<Button variant={mode === "catalog" ? "default" : "outline"} onClick={() => setMode("catalog")}>From the catalog</Button>
					<Button variant={mode === "write" ? "default" : "outline"} onClick={() => setMode("write")}>Write a practice</Button>
					<ImportPractice workspaceSlug={workspaceSlug} onSaved={open} />
				</>}
			/>
			{failed && (isProblemType(failed.error, "passkey-required")
				? <InlineAdminPasskey onVerified={retry} />
				: <QueryErrorAlert title="We could not load practices" error={failed.error} pending={failed.isFetching} onRetry={retry} />)}
			{!failed && mode === "catalog" && (catalog.data ? (
				<Section title="Practice catalog">
					{catalog.data.length === 0 ? <EmptyState icon={<BookOpenIcon />} title="No practices to add" /> : (
						<ItemGroup variant="outline" aria-label="Practice catalog">
							{catalog.data.flatMap((practice) => {
								const { slug, name } = practice;
								if (slug === undefined || name === undefined || practice.availability !== "AVAILABLE") return [];
								return (
								<Item key={practice.slug} variant="row" role="listitem">
									<ItemContent>
										<ItemTitle>{practice.name}</ItemTitle>
										<ItemDescription>{practice.kind}</ItemDescription>
									</ItemContent>
									<ItemActions><Button variant="outline" size="sm" disabled={adopt.isPending} aria-label={`Add ${name}`} onClick={() => adopt.mutate(slug)}>Add</Button></ItemActions>
								</Item>
								);
							})}
						</ItemGroup>
					)}
				</Section>
			) : <Skeleton className="h-32 w-full" />)}
			{!failed && mode === "write" && (options.data && groups.data ? (
				<WorkspacePracticeForm mode="create" workspaceSlug={workspaceSlug} groups={groups.data} definitionOptions={options.data}
					pending={save.isPending}
					onSubmit={(request) => save.mutateAsync(request)}
					cancel={<Button variant="ghost" render={<Link to="/w/$workspaceSlug/practices" params={{ workspaceSlug }} search={{ view: "workspace" }} />}>Cancel</Button>}
				/>
			) : <Skeleton className="h-32 w-full" />)}
		</PageLayout>
	);
}
