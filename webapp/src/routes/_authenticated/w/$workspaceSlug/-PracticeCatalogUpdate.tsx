import { useMutation, useQuery } from "@tanstack/react-query";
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
import { PracticeReleaseReview } from "@/areas/practices/admin/practices/PracticeReleaseReview";
import {
	WorkspaceReleaseDecision,
	type WorkspaceReleaseActions,
} from "@/areas/practices/admin/practices/WorkspaceReleaseDecision";
import { practiceCatalogStructureScope } from "@/areas/practices/hooks/practice-catalog-cache";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { problemDetailOf, problemStatusOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { inlinePasskey } from "@/runtime/auth/passkey-challenge";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";
import { useRefreshPractices } from "./admin/practices/-refresh-practices";

type Decision = { proposal: PracticeReleaseProposal } & (
	| { action: "accept"; previewTag: string; body: AcceptPracticeReleaseRequest }
	| { action: "decline" }
);

export function PracticeCatalogUpdate({
	workspaceSlug,
	practiceSlug,
}: {
	workspaceSlug: string;
	practiceSlug: string;
}) {
	const [revision, bump] = useState(0);
	const [includeDeclined, showAgain] = useState(false);
	const options = listPracticeReleasesOptions({
		path: { workspaceSlug },
		query: { includeDeclined },
		...inlinePasskey,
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
				...inlinePasskey,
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
			const { practiceSlug: changedSlug, etag } = change.proposal;
			const path = { workspaceSlug, slug: changedSlug };
			if (change.action === "accept") {
				await acceptPracticeRelease({
					path,
					...inlinePasskey,
					headers: { "If-Match": `"${change.previewTag}"` },
					body: change.body,
					throwOnError: true,
				});
			} else {
				await declinePracticeRelease({
					path,
					...inlinePasskey,
					query: { expectedVersionId: change.proposal.currentVersionId },
					headers: { "If-Match": `"${etag}"` },
					throwOnError: true,
				});
			}
		},
		onSuccess: async (_data, { action }) => {
			await refresh();
			toast.success(action === "accept" ? "Catalog changes saved" : "Practice update declined");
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
	const offer = query.data?.find((item) => item.practiceSlug === practiceSlug);
	if (query.isError) {
		return (
			<QueryErrorAlert
				error={query.error}
				title="We could not load catalog updates"
				pending={query.isFetching}
				onRetry={() => {
					void reload();
				}}
			/>
		);
	}
	if (offer === undefined) {
		return (
			<Section title="Catalog updates">
				<Button
					variant="outline"
					pending={query.isFetching}
					onClick={() => showAgain(!includeDeclined)}
				>
					{includeDeclined ? "Show pending updates" : "Look for declined updates"}
				</Button>
			</Section>
		);
	}
	const pending = decide.isPending
		? { action: decide.variables.action, practiceSlug, etag: offer.etag }
		: null;
	const decision: WorkspaceReleaseActions = {
		revision,
		preview,
		onPreview: (key, slug, body) => read.mutate({ key, slug, body }),
		onAccept: (proposal, { etag }, body) =>
			decide.mutate({ action: "accept", proposal, previewTag: etag, body }),
	};
	return (
		<PracticeReleaseReview
			key={offer.etag}
			proposal={offer}
			pending={pending}
			renderDecision={(choices, ready) => (
				<WorkspaceReleaseDecision
					offer={offer}
					choices={choices}
					ready={ready}
					disabled={pending !== null}
					pending={pending?.action ?? null}
					decision={decision}
					onDecline={() => decide.mutate({ action: "decline", proposal: offer })}
				/>
			)}
		/>
	);
}
