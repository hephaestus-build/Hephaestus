import { useInfiniteQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import { listOrganizationsInfiniteOptions } from "@/api/@tanstack/react-query.gen";
import {
	assignFirstAdmin,
	createOrganization,
	lookupFirstAdmin,
	pendingFirstAdmin,
} from "@/api/sdk.gen";
import type { OrganizationView, PendingFirstAdmin } from "@/api/types.gen";
import type { OrganizationsCardProps } from "@/areas/accounts/admin/instance/OrganizationsCard";
import {
	problemDetailOf,
	problemIsRetryable,
	problemStatusOf,
	stepUpChallengeOf,
	type StepUpChallenge,
} from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { infiniteListState, usePausedNextPage } from "@/runtime/tanstack-query/infinite-list";
import { offsetPageParams } from "@/runtime/tanstack-query/list-pages";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

type Editor =
	| { mode: "create" }
	| { mode: "checking"; organization: OrganizationView }
	| { mode: "assign"; organization: OrganizationView; server: PendingFirstAdmin };

export function useOrganizationSettings(
	challenge: (required: StepUpChallenge) => void,
): OrganizationsCardProps {
	const client = useQueryClient();
	const options = listOrganizationsInfiniteOptions({ query: { size: 50 } });
	const query = useInfiniteQuery({ ...options, ...offsetPageParams });
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	const paused = usePausedNextPage(options.queryKey, query.fetchStatus);
	const state = infiniteListState(
		query,
		(pages) => ({ organizations: pages.flatMap((page) => page.content) }),
		paused,
	);
	const [editor, setEditor] = useState<Editor>();
	const [pending, setPending] = useState(false);
	const [error, setError] = useState<string>();
	if (state.status === "error" && !problemIsRetryable(state.error) && editor) {
		setEditor(undefined);
		setError(undefined);
	}

	function close() {
		setEditor(undefined);
		setError(undefined);
	}
	async function check(organization: OrganizationView) {
		const request = { mode: "checking", organization } satisfies Editor;
		setEditor(request);
		try {
			const { data: server } = await pendingFirstAdmin({
				path: { id: organization.id },
				throwOnError: true,
			});
			setEditor((current) =>
				current === request ? { mode: "assign", organization, server } : current,
			);
		} catch (error_) {
			close();
			const required = stepUpChallengeOf(error_);
			if (required) {
				challenge(required);
			} else {
				toast.error(
					problemStatusOf(error_) === 404
						? "There is no pending first administrator for this organization."
						: problemDetailOf(error_, "We could not load the sign-in method."),
				);
			}
		}
	}

	// Keep the client secret out of the mutation cache, including on refusal.
	async function save(write: () => Promise<unknown>) {
		setPending(true);
		setError(undefined);
		try {
			await write();
			close();
			toast.success(
				editor?.mode === "create" ? "Organization created." : "First administrator changed.",
			);
			void client.invalidateQueries({ queryKey: options.queryKey });
		} catch (error_) {
			const required = stepUpChallengeOf(error_);
			if (required) {
				challenge(required);
			} else {
				setError(problemDetailOf(error_, "We could not save the organization. Try again."));
			}
		}
		setPending(false);
	}
	return {
		state,
		onAdd: () => {
			setError(undefined);
			setEditor({ mode: "create" });
		},
		onChangeFirst: (organization) => {
			void check(organization);
		},
		checkingId: editor?.mode === "checking" ? editor.organization.id : undefined,
		enrollment:
			editor && editor.mode !== "checking"
				? {
						pending,
						error,
						onCancel: close,
						onLookup: async (server, username) => {
							const { data } = await lookupFirstAdmin({
								query: { ...server, username },
								throwOnError: true,
							});
							return data;
						},
						action:
							editor.mode === "create"
								? {
										mode: "create",
										onCreate: (body) => {
											void save(async () => createOrganization({ body, throwOnError: true }));
										},
									}
								: {
										...editor,
										onAssign: (subject) => {
											void save(async () =>
												assignFirstAdmin({
													path: { id: editor.organization.id },
													body: { subject },
													throwOnError: true,
												}),
											);
										},
									},
					}
				: undefined,
	};
}
