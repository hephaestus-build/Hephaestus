import { useMutation, useQuery } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";
import { useState } from "react";
import { listPracticeReleasesOptions } from "@/api/@tanstack/react-query.gen";
import {
	acceptPracticeRelease,
	declinePracticeRelease,
	previewPracticeRelease,
} from "@/api/sdk.gen";
import type {
	AcceptPracticeReleaseRequest,
	PracticeReleaseProposal,
	PreviewPracticeReleaseRequest,
} from "@/api/types.gen";
import { WorkspaceCatalogUpdatesPage } from "@/areas/learning/catalog/adoption/admin/WorkspaceCatalogUpdatesPage";
import type { WorkspaceReleaseActions } from "@/areas/learning/catalog/adoption/admin/WorkspaceReleaseDecision";
import { practiceCatalogStructureScope } from "@/areas/learning/hooks/practice-catalog-cache";
import { panelState } from "@/lib/panel-state";
import { problemDetailOf, problemStatusOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { workspaceAdminHead } from "@/modules/platform/navigation/shared/page-title";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";
import { useRefreshPractices } from "./-refresh-practices";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/practices/releases")({
	remountDeps: ({ params }) => params.workspaceSlug,
	head: workspaceAdminHead("Catalog updates"),
	component: CatalogUpdatesRoute,
});

type Decision = { proposal: PracticeReleaseProposal } & (
	| { action: "accept"; previewTag: string; body: AcceptPracticeReleaseRequest }
	| { action: "decline" }
);

function CatalogUpdatesRoute() {
	const { workspaceSlug } = Route.useParams();
	const [revision, bump] = useState(0);
	const [includeDeclined, showAgain] = useState(false);
	const options = listPracticeReleasesOptions({
		path: { workspaceSlug },
		query: { includeDeclined },
	});
	const query = useQuery(options);
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	const refresh = useRefreshPractices(workspaceSlug);
	const scope = practiceCatalogStructureScope(workspaceSlug);
	const read = useMutation({
		gcTime: 0,
		mutationFn: async ({
			slug,
			body,
		}: {
			slug: string;
			body: PreviewPracticeReleaseRequest;
			key: string;
		}) => {
			const { data } = await previewPracticeRelease({
				path: { workspaceSlug, slug },
				body,
				throwOnError: true,
			});
			return data;
		},
	});
	const reload = async () => {
		read.reset();
		await refresh();
		bump((n) => n + 1);
	};
	const refreshIfChanged = async (error: unknown) => {
		const status = problemStatusOf(error);
		if (status === 412 || status === 409) {
			await reload();
		}
	};
	const decide = useMutation({
		scope,
		mutationFn: async (change: Decision) => {
			const { practiceSlug, etag } = change.proposal;
			const path = { workspaceSlug, slug: practiceSlug };
			if (change.action === "accept") {
				await acceptPracticeRelease({
					path,
					headers: { "If-Match": `"${change.previewTag}"` },
					body: change.body,
					throwOnError: true,
				});
			} else {
				await declinePracticeRelease({
					path,
					query: { expectedVersionId: change.proposal.currentVersionId },
					headers: { "If-Match": `"${etag}"` },
					throwOnError: true,
				});
			}
		},
		onSuccess: async (_data, { action }) => {
			await refresh();
			toast.success(action === "accept" ? "Practice update accepted" : "Practice update declined");
		},
		onError: async (error, { action }) => {
			await refreshIfChanged(error);
			toast.error(`We could not ${action} the update`, { description: problemDetailOf(error) });
		},
	});
	let preview: WorkspaceReleaseActions["preview"];
	if (!read.isIdle) {
		const request = read.variables;
		preview = { key: request.key, state: { status: "loading" } };
		if (read.isSuccess) {
			const offer = query.data?.find((item) => item.practiceSlug === request.slug);
			const proposal = read.data;
			if (
				offer &&
				(proposal.offeredDigest !== offer.offeredDigest ||
					proposal.currentVersionId !== offer.currentVersionId)
			) {
				preview.state = {
					status: "error",
					error: "The practice or catalog update changed. Review the latest version.",
					pending: query.isFetching,
					onRetry: () => {
						void reload();
					},
				};
			} else {
				preview.state = { status: "ready", proposal };
			}
		}
		if (read.isError) {
			const status = problemStatusOf(read.error);
			preview.state = {
				status: "error",
				error: read.error,
				pending: query.isFetching,
				onRetry: () => {
					if (status === 412 || status === 409) {
						void reload();
					} else {
						read.mutate(request);
					}
				},
			};
		}
	}
	const pending = decide.isPending
		? {
				action: decide.variables.action,
				practiceSlug: decide.variables.proposal.practiceSlug,
				etag: decide.variables.proposal.etag,
			}
		: null;
	return (
		<WorkspaceCatalogUpdatesPage
			workspaceSlug={workspaceSlug}
			state={panelState(query, (proposals) => ({ status: "ready" as const, proposals }))}
			pending={pending}
			includeDeclined={includeDeclined}
			onShowAgain={showAgain}
			decision={{
				revision,
				preview,
				onPreview: (key, slug, body) => read.mutate({ key, slug, body }),
				onAccept: (proposal, { etag }, body) =>
					decide.mutate({ action: "accept", proposal, previewTag: etag, body }),
			}}
			onDecline={(proposal) => decide.mutate({ action: "decline", proposal })}
		/>
	);
}
