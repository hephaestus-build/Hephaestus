import { useMutation, useQuery } from "@tanstack/react-query";
import { createFileRoute, useNavigate } from "@tanstack/react-router";
import { useState } from "react";
import { z } from "zod";
import { AccountRef } from "@/domain/items/AccountRef";
import { ProviderLink } from "@/domain/items/ProviderLink";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { combineReadFailures } from "@/lib/panel-state";

import {
	adminListPersonDataProvidersOptions,
	adminGetPersonDataRequestOptions,
	adminPreviewPersonDataMutation,
	adminErasePersonDataMutation,
	adminDeliverPersonDataMutation,
} from "@/api/@tanstack/react-query.gen";
import type { ErasureRequest } from "@/api/types.gen";
import { useConfirmAccess } from "@/app/access/use-confirm-access";
import type { ExternalCopiesResolution } from "@/areas/accounts/privacy/admin/InstancePersonDataEraseDialog";
import {
	InstancePersonDataPage,
	type InstancePersonDataPageState,
	type PersonSelectionInput,
} from "@/areas/accounts/privacy/admin/InstancePersonDataPage";
import { ConfirmAccessDialog } from "@/components/patterns/access/ConfirmAccessDialog";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { type StepUpChallenge, stepUpChallengeOf } from "@/lib/problem-detail";
import { organizationAdminHead } from "@/modules/platform/navigation/shared/page-title";

/** The body that records the administrator's resolution of the listed external copies. A resolution is one of two. */
const ERASURE_REQUESTS = {
	none: { externalCopiesRemoved: false, externalCopiesUnconfirmed: false },
	removed: { externalCopiesRemoved: true, externalCopiesUnconfirmed: false },
	unconfirmed: { externalCopiesRemoved: false, externalCopiesUnconfirmed: true },
} satisfies Record<ExternalCopiesResolution, ErasureRequest>;

export const Route = createFileRoute("/_authenticated/admin/person-data")({
	head: organizationAdminHead(PAGE_LABELS["person-data"]),
	validateSearch: z.object({ requestId: z.uuid().optional().catch(undefined) }),
	component: PersonDataRoute,
});

function PersonDataRoute() {
	const { requestId } = Route.useSearch();
	const navigate = useNavigate({ from: Route.fullPath });
	const [selection, setSelection] = useState<PersonSelectionInput>({
		accountId: "",
		identities: [],
	});
	const [challenge, setChallenge] = useState<StepUpChallenge | undefined>();
	const confirmAccess = useConfirmAccess(challenge !== undefined);
	const onError = (error: unknown) => {
		const stepUp = stepUpChallengeOf(error);
		if (stepUp) {
			setChallenge(stepUp);
		}
	};
	const providers = useQuery(adminListPersonDataProvidersOptions());
	const request = useQuery({
		...adminGetPersonDataRequestOptions({
			path: { id: requestId ?? "00000000-0000-0000-0000-000000000000" },
		}),
		enabled: requestId !== undefined,
		refetchInterval: (query) => (query.state.data?.state === "ERASING" ? 5000 : false),
	});
	const preview = useMutation({
		...adminPreviewPersonDataMutation(),
		onError,
		onSuccess: (data) => {
			void navigate({ search: { requestId: data.id }, resetScroll: false });
		},
	});
	const erase = useMutation({
		...adminErasePersonDataMutation(),
		onError,
		// A refused Resume still saves the rebuilt selection, so the request then lists the copies that it found.
		onSettled: async () => {
			await request.refetch();
		},
	});
	// The admin gets back only the request with its delivery time, never the records.
	const deliver = useMutation({
		...adminDeliverPersonDataMutation(),
		onError,
		onSuccess: async () => {
			await request.refetch();
		},
	});
	// The form's native constraints guarantee positive integers and non-empty subjects here.
	const onPreview = () => {
		erase.reset();
		deliver.reset();
		preview.mutate({
			body: {
				accountId: selection.accountId === "" ? undefined : Number(selection.accountId),
				identities: selection.identities.map((identity) => ({
					serverId: Number(identity.serverId),
					subject: identity.subject,
					...(identity.providerTeamId === "" ? {} : { providerTeamId: identity.providerTeamId }),
				})),
			},
		});
	};
	const failure = combineReadFailures([providers, requestId === undefined ? undefined : request]);
	let pendingAction: "deliver" | "erase" | undefined;
	if (deliver.isPending) {
		pendingAction = "deliver";
	} else if (erase.isPending) {
		pendingAction = "erase";
	}
	const currentRequest = request.data;
	const loadError: unknown = providers.error ?? request.error ?? preview.error;
	let state: InstancePersonDataPageState;
	if (loadError !== null) {
		state = {
			status: "error",
			error: loadError,
			pending: failure?.pending ?? false,
			onRetry: () => {
				if (preview.isError) {
					preview.reset();
				}
				failure?.onRetry();
			},
		};
	} else if (
		providers.isPending ||
		preview.isPending ||
		(requestId !== undefined && request.isPending)
	) {
		state = { status: "loading" };
	} else if (currentRequest) {
		state = {
			status: "ready",
			request: currentRequest,
			pendingAction,
			actionError: erase.error ?? deliver.error ?? undefined,
			// Each action drops what the server answered to the other one.
			onDeliver: () => {
				erase.reset();
				deliver.mutate({ path: { id: currentRequest.id } });
			},
			onErase: (resolution) => {
				deliver.reset();
				erase.mutate({ path: { id: currentRequest.id }, body: ERASURE_REQUESTS[resolution] });
			},
		};
	} else {
		state = { status: "empty" };
	}
	return (
		<PageLayout>
			<PageHeader
				title={PAGE_LABELS["person-data"]}
				description="Answer access and erasure requests across every workspace."
			/>
			<InstancePersonDataPage
				AccountRef={AccountRef}
				ProviderLink={ProviderLink}
				key={`${requestId ?? "new"}:${request.data?.state ?? "empty"}`}
				providers={providers.data ?? []}
				selection={selection}
				onChange={setSelection}
				onPreview={onPreview}
				state={state}
			/>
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
