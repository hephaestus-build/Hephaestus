import { useMutation, useQuery } from "@tanstack/react-query";
import { useState } from "react";

import {
	adminDeliverPersonDataMutation,
	adminErasePersonDataMutation,
	adminGetPersonDataRequestOptions,
	adminListPersonDataProvidersOptions,
	adminPreviewPersonDataMutation,
} from "@/api/@tanstack/react-query.gen";
import type { ErasureRequest } from "@/api/types.gen";
import { combineReadFailures } from "@/lib/panel-state";
import { type StepUpChallenge, stepUpChallengeOf } from "@/lib/problem-detail";
import { RecentSignInContainer } from "@/modules/accounts/signin/RecentSignInContainer";
import type { ExternalCopiesResolution } from "./InstancePersonDataEraseDialog";
import {
	InstancePersonDataPage,
	type InstancePersonDataPageState,
	type PersonLabels,
	type PersonSelectionInput,
} from "./InstancePersonDataPage";

/** The body that records the administrator's resolution of the listed external copies. A resolution is one of two. */
const ERASURE_REQUESTS = {
	none: { externalCopiesRemoved: false, externalCopiesUnconfirmed: false },
	removed: { externalCopiesRemoved: true, externalCopiesUnconfirmed: false },
	unconfirmed: { externalCopiesRemoved: false, externalCopiesUnconfirmed: true },
} satisfies Record<ExternalCopiesResolution, ErasureRequest>;

interface PersonDataContainerProps extends PersonLabels {
	/** The request that the address names. */
	requestId: string | undefined;
	onRequestOpen: (id: string) => void;
}

/** Finds a person's data across every workspace, and delivers or erases it. */
export function PersonDataContainer({
	AccountRef,
	ProviderLink,
	requestId,
	onRequestOpen,
}: PersonDataContainerProps) {
	const [selection, setSelection] = useState<PersonSelectionInput>({
		accountId: "",
		identities: [],
	});
	const [challenge, setChallenge] = useState<StepUpChallenge | undefined>();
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
		onSuccess: (data) => onRequestOpen(data.id),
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
		<>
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
			<RecentSignInContainer challenge={challenge} onClose={() => setChallenge(undefined)} />
		</>
	);
}
