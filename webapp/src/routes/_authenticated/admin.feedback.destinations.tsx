import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";
import { useState } from "react";

import {
	adminListLlmModelsOptions,
	getProductFeedbackDestinationsOptions,
	getProductFeedbackDestinationsQueryKey,
	updateProductFeedbackDestinationsMutation,
} from "@/api/@tanstack/react-query.gen";
import {
	AdminProductFeedbackDestinationsCard,
	type AdminProductFeedbackDestinationsState,
} from "@/areas/operations/admin/product-feedback/AdminProductFeedbackDestinationsCard";
import { ConfirmAccessDialog } from "@/components/patterns/access/ConfirmAccessDialog";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { useConfirmAccess } from "@/hooks/use-confirm-access";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { instanceAdminHead } from "@/lib/page-title";
import { readRetry } from "@/lib/panel-state";
import { problemDetailOf, stepUpChallengeOf, type StepUpChallenge } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";

export const Route = createFileRoute("/_authenticated/admin/feedback/destinations")({
	head: instanceAdminHead(PAGE_LABELS["feedback-destinations"]),
	component: FeedbackDestinationsRoute,
});

function FeedbackDestinationsRoute() {
	const queryClient = useQueryClient();
	const destinationsQuery = useQuery(getProductFeedbackDestinationsOptions());
	const modelsQuery = useQuery(adminListLlmModelsOptions());
	const [challenge, setChallenge] = useState<StepUpChallenge>();
	const confirmAccess = useConfirmAccess(challenge !== undefined);
	const saveDestinations = useMutation({
		...updateProductFeedbackDestinationsMutation(),
		onSuccess: (saved) => {
			queryClient.setQueryData(getProductFeedbackDestinationsQueryKey(), saved);
			toast.success("Destinations saved");
		},
		onError: (error) => {
			const stepUp = stepUpChallengeOf(error);
			if (stepUp) {
				setChallenge(stepUp);
				return;
			}
			toast.error("We could not save the destinations", { description: problemDetailOf(error) });
		},
	});
	let destinationsState: AdminProductFeedbackDestinationsState;
	if (destinationsQuery.isPending) {
		destinationsState = { status: "loading" };
	} else if (destinationsQuery.isError) {
		destinationsState = {
			status: "error",
			error: destinationsQuery.error,
			...readRetry(destinationsQuery),
		};
	} else {
		const savedModel = destinationsQuery.data.llmModelId;
		destinationsState = {
			status: "ready",
			destinations: destinationsQuery.data,
			// The saved model stays selectable after it was turned off, so a save does not drop it silently.
			models: (modelsQuery.data ?? []).filter((model) => model.enabled || model.id === savedModel),
			pending: saveDestinations.isPending,
			onSave: (body) => saveDestinations.mutate({ body }),
		};
	}

	return (
		<PageLayout>
			<PageHeader title={PAGE_LABELS["feedback-destinations"]} />
			<AdminProductFeedbackDestinationsCard state={destinationsState} />
			<ConfirmAccessDialog
				open={challenge !== undefined}
				onOpenChange={(open) => {
					if (!open) {
						setChallenge(undefined);
					}
				}}
				maxAgeSeconds={challenge?.maxAgeSeconds}
				{...confirmAccess}
			/>
		</PageLayout>
	);
}
