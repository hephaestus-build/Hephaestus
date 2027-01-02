import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";
import { Plus } from "lucide-react";
import { useLayoutEffect, useRef, useState } from "react";
import { SourceLabel } from "@/domain/items/SourceLabel";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { panelState, queryLoadState } from "@/lib/panel-state";
import { toast } from "@/lib/toast";

import {
	adminCountLoginProviderDependentAccountsOptions,
	adminCreateLoginProviderMutation,
	adminDeleteLoginProviderMutation,
	adminListLoginProvidersOptions,
	adminUpdateLoginProviderMutation,
} from "@/api/@tanstack/react-query.gen";
import type {
	CreateLoginProviderRequest,
	LoginProviderView,
	UpdateLoginProviderRequest,
} from "@/api/types.gen";
import { useConfirmAccess } from "@/app/access/use-confirm-access";
import { LoginProviderFormDialog } from "@/areas/accounts/signin/admin/LoginProviderFormDialog";
import {
	LoginProvidersTable,
	type ProviderConfirm,
} from "@/areas/accounts/signin/admin/LoginProvidersTable";
import { ConfirmAccessDialog } from "@/components/patterns/access/ConfirmAccessDialog";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Button } from "@/components/ui/button";
import {
	filedUnder,
	pathString,
	usePendingMutationIds,
} from "@/lib/hooks/use-pending-mutation-ids";
import {
	problemIsRetryable,
	isProblemType,
	problemDetailOf,
	type StepUpChallenge,
	stepUpChallengeOf,
} from "@/lib/problem-detail";
import { organizationAdminHead } from "@/modules/platform/navigation/shared/page-title";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export const Route = createFileRoute("/_authenticated/admin/login-providers")({
	head: organizationAdminHead(PAGE_LABELS["login-providers"]),
	component: AdminLoginProvidersPage,
});

const PROVIDER_TOGGLE_MUTATION_KEY = ["adminToggleLoginProvider"];
const PROVIDER_WRITE_MUTATION_KEY = ["adminWriteLoginProvider"];

/** Takes focus when a deleted provider takes its row. */
const HEADING_ID = "login-providers-heading";

const UPDATE_FAILED = "We could not update the sign-in provider. Try again.";

function countOptions(registrationId: string) {
	return adminCountLoginProviderDependentAccountsOptions({ path: { registrationId } });
}

/** A new object each time the form opens, so a save settles against the form that sent it. */
interface ProviderForm {
	open: boolean;
	editing: LoginProviderView | null;
}

function AdminLoginProvidersPage() {
	const queryClient = useQueryClient();
	const listOptions = adminListLoginProvidersOptions();
	const listQuery = useQuery(listOptions);
	useQueryReadRefusal(listOptions.queryKey, listQuery.isError, listQuery.error);
	// A refused read takes back the providers it listed, so an open edit of one goes with them. A
	// provider the admin is still adding is their own draft, and it stays.
	const refused = listQuery.isError && !problemIsRetryable(listQuery.error);
	const providers: LoginProviderView[] = refused ? [] : (listQuery.data ?? []);

	const [form, setForm] = useState<ProviderForm>({ open: false, editing: null });
	if (refused && form.open && form.editing !== null) {
		setForm({ ...form, open: false });
	}
	// The form on screen, read when a save is sent and when it settles. A mutation callback's own
	// closure can be older than both (ADR 0027). A layout effect updates it in the commit itself; a
	// passive one can run after a save has already settled against the previous form.
	const formOnScreen = useRef<ProviderForm | null>(null);
	useLayoutEffect(() => {
		formOnScreen.current = form.open ? form : null;
	}, [form]);
	const closeForm = (sentFrom: ProviderForm | null | undefined) => {
		setForm((current) => (current === sentFrom ? { ...current, open: false } : current));
	};

	const [confirming, setConfirming] = useState<ProviderConfirm | null>(null);
	// The delete succeeded exactly when the row leaves the list; close on that, so a *failed* delete
	// (row still present, mutation settled) keeps the dialog open to retry. A row the list no longer
	// holds, deleted or no longer readable, takes its dialog with it for good.
	const target = providers.find(
		(provider) => provider.registrationId === confirming?.registrationId,
	);
	if (confirming !== null && !target) {
		setConfirming(null);
	}
	// The provider of the last confirmation: a dialog that closes still shows its count.
	const [countedId, setCountedId] = useState("");
	const dependentAccounts = useQuery({
		...countOptions(countedId),
		enabled: target !== undefined && target.use !== "LINK_ONLY",
		staleTime: 0,
		gcTime: 0,
	});
	const handleConfirmingChange = (next: ProviderConfirm | null) => {
		if (next !== null) {
			// People sign in and link accounts meanwhile, so each confirmation counts again and never shows
			// the number of an earlier one.
			void queryClient.resetQueries({
				queryKey: countOptions(next.registrationId).queryKey,
				exact: true,
			});
			setCountedId(next.registrationId);
		}
		setConfirming(next);
	};

	const invalidate = async () => queryClient.invalidateQueries({ queryKey: listOptions.queryKey });

	const [challenge, setChallenge] = useState<StepUpChallenge | undefined>(undefined);
	const confirmAccess = useConfirmAccess(challenge !== undefined);

	/**
	 * A refusal that asks for a fresh sign-in is not a failure the operator can read and act on, so
	 * it opens the ask instead of a toast. The ask replaces the form that sent the change rather than
	 * stacking a second focus trap on top of it. It never replaces a form opened since: that refusal
	 * is a toast.
	 */
	const reportError = (error: unknown, fallback: string, sentFrom?: ProviderForm | null) => {
		const stepUp = stepUpChallengeOf(error);
		const onScreen = formOnScreen.current;
		if (stepUp !== undefined && (onScreen === null || onScreen === sentFrom)) {
			closeForm(sentFrom);
			setChallenge(stepUp);
			return;
		}
		toast.error(problemDetailOf(error, fallback));
	};

	// TanStack hands the `onMutate` result to the save's own callbacks, and keeps it as its `context`.
	const sentFromForm = () => formOnScreen.current;

	const createMutation = useMutation({
		...adminCreateLoginProviderMutation(),
		onMutate: sentFromForm,
		onSuccess: (_data, _variables, sentFrom) => {
			void invalidate();
			closeForm(sentFrom);
			toast.success("Sign-in provider added");
		},
		onError: (error, _variables, sentFrom) =>
			reportError(error, "We could not add the sign-in provider. Try again.", sentFrom),
	});

	const updateMutation = useMutation({
		...filedUnder(PROVIDER_WRITE_MUTATION_KEY, adminUpdateLoginProviderMutation()),
		onMutate: sentFromForm,
		onSuccess: (_data, _variables, sentFrom) => {
			void invalidate();
			closeForm(sentFrom);
			toast.success("Sign-in provider updated");
		},
		onError: (error, _variables, sentFrom) => reportError(error, UPDATE_FAILED, sentFrom),
	});

	// A row toggle belongs to no form, so its outcome never closes or holds one.
	const toggleMutation = useMutation({
		...filedUnder(PROVIDER_TOGGLE_MUTATION_KEY, adminUpdateLoginProviderMutation()),
		onSuccess: () => {
			void invalidate();
			toast.success("Sign-in provider updated");
		},
		onError: (error) => reportError(error, UPDATE_FAILED),
	});

	const deleteMutation = useMutation({
		...filedUnder(PROVIDER_WRITE_MUTATION_KEY, adminDeleteLoginProviderMutation()),
		onSuccess: () => {
			void invalidate();
			toast.success("Sign-in provider deleted");
		},
		onError: (error) => {
			// The provider is deleted; only the journal copy is late.
			if (isProblemType(error, "journal-pending")) {
				void invalidate();
				toast.info("Sign-in provider deleted. The recovery copy is pending.");
				return;
			}
			reportError(error, "We could not delete the sign-in provider. Try again.");
		},
	});

	const togglingIds = usePendingMutationIds(PROVIDER_TOGGLE_MUTATION_KEY, (variables) =>
		pathString(variables, "registrationId"),
	);
	const mutatingIds = usePendingMutationIds(PROVIDER_WRITE_MUTATION_KEY, (variables) =>
		pathString(variables, "registrationId"),
	);

	const openCreate = () => setForm({ open: true, editing: null });
	const openEdit = (provider: LoginProviderView) => setForm({ open: true, editing: provider });

	const handleCreate = (body: CreateLoginProviderRequest) => createMutation.mutate({ body });
	const handleUpdate = (registrationId: string, body: UpdateLoginProviderRequest) => {
		updateMutation.mutate({ path: { registrationId }, body });
	};
	const handleToggleEnabled = (provider: LoginProviderView, enabled: boolean) => {
		toggleMutation.mutate({ path: { registrationId: provider.registrationId }, body: { enabled } });
	};
	const handleDelete = (provider: LoginProviderView) => {
		deleteMutation.mutate({ path: { registrationId: provider.registrationId } });
	};

	return (
		<PageLayout>
			<PageHeader
				title={PAGE_LABELS["login-providers"]}
				headingId={HEADING_ID}
				description="Choose how people sign in. Slack and Outline only connect to existing accounts."
				actions={
					<Button onClick={openCreate}>
						<Plus className="size-4" aria-hidden />
						Add provider
					</Button>
				}
			/>

			<LoginProvidersTable
				SourceLabel={SourceLabel}
				providers={providers}
				state={queryLoadState(listQuery)}
				pending={{ changes: mutatingIds, toggles: togglingIds }}
				onEdit={openEdit}
				confirming={confirming}
				onConfirmingChange={handleConfirmingChange}
				dependentAccounts={panelState(dependentAccounts, ({ count }) => ({
					status: "ready" as const,
					count,
				}))}
				onToggleEnabled={handleToggleEnabled}
				onDelete={handleDelete}
				onAdd={openCreate}
				removedFocusId={HEADING_ID}
			/>

			<LoginProviderFormDialog
				open={form.open}
				onOpenChange={(open) => setForm({ ...form, open })}
				editing={form.editing}
				pending={
					(createMutation.isPending && createMutation.context === form) ||
					(updateMutation.isPending && updateMutation.context === form)
				}
				onCreate={handleCreate}
				onUpdate={handleUpdate}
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
