import { useMutation, useQueryClient } from "@tanstack/react-query";
import { useNavigate } from "@tanstack/react-router";
import { useEffect } from "react";

import {
	completeFirstLoginConsentMutation,
	getConsentStatusQueryKey,
} from "@/api/@tanstack/react-query.gen";
import { readRetry } from "@/lib/panel-state";
import { useAuth } from "@/runtime/auth/AuthContext";
import { safeReturnTo } from "@/runtime/auth/return-to";
import { rememberConsent } from "./consent-cache";
import { ConsentPage, type ConsentSubmission } from "./ConsentPage";
import { useConsentStatus } from "./use-consent-status";

// The setup wording ships in the bundle, so a bundle the server has moved past is replaced by a
// document load and by nothing the router can do.
function reload() {
	window.location.reload();
}

/** The notice that the account has to answer before anything else opens. */
export function ConsentContainer({ returnTo }: { returnTo: string | undefined }) {
	const navigate = useNavigate();
	const queryClient = useQueryClient();
	const { logout } = useAuth();
	const statusQuery = useConsentStatus();
	const { data, isError, error } = statusQuery;
	const mutation = useMutation({
		...completeFirstLoginConsentMutation(),
		onError: () => {
			// A notice may have changed while it was open. Refresh it without retrying a consent write.
			void queryClient.invalidateQueries({ queryKey: getConsentStatusQueryKey({}) });
		},
		onSuccess: (status) => {
			rememberConsent(queryClient, status);
		},
	});

	useEffect(() => {
		if (data?.completed === true) {
			rememberConsent(queryClient, data);
			void navigate({ href: safeReturnTo(returnTo), replace: true });
		}
	}, [data, navigate, queryClient, returnTo]);

	if (isError) {
		return (
			<ConsentPage
				state={{
					status: "error",
					error,
					...readRetry(statusQuery),
				}}
				onSignOut={() => {
					void logout();
				}}
				onReload={reload}
			/>
		);
	}
	if (!data) {
		return (
			<ConsentPage
				state={{ status: "loading" }}
				onSignOut={() => {
					void logout();
				}}
				onReload={reload}
			/>
		);
	}

	let submission: ConsentSubmission = { status: "idle" };
	if (mutation.isPending) {
		submission = { status: "saving" };
	} else if (mutation.isError && mutation.variables.body.noticeVersion === data.noticeVersion) {
		submission = { status: "error" };
	}
	return (
		<ConsentPage
			state={{
				status: "ready",
				notice: data,
				submission,
				onSubmit: (choice) => mutation.mutate({ body: choice }),
			}}
			onSignOut={() => {
				void logout();
			}}
			onReload={reload}
		/>
	);
}
