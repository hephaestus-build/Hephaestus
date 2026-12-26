import { keepPreviousData, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";
import { Inbox } from "lucide-react";
import { useState } from "react";
import { z } from "zod";
import { readRetry } from "@/components/common/panel-state";
import { toast } from "@/lib/toast";

import {
	adminListLlmModelsOptions,
	adminListProductFeedbackOptions,
	adminListProductFeedbackQueryKey,
	adminTriageProductFeedbackMutation,
	confirmProductFeedbackCleanupMutation,
	getProductFeedbackDestinationsOptions,
	getProductFeedbackDestinationsQueryKey,
	listProductFeedbackNeedsActionOptions,
	listProductFeedbackNeedsActionQueryKey,
	retryProductFeedbackFilingMutation,
	fileAllSavedProductFeedbackMutation,
	fileSavedProductFeedbackMutation,
	getEmailStatusOptions,
	updateProductFeedbackDestinationsMutation,
} from "@/api/@tanstack/react-query.gen";
import { ConfirmAccessDialog } from "@/areas/accounts/auth/ConfirmAccessDialog";
import {
	AdminFeedbackList,
	type AdminFeedbackListState,
	type FeedbackStatusFilter,
} from "@/areas/operations/admin/product-feedback/AdminFeedbackList";
import {
	AdminProductFeedbackDestinationsCard,
	type AdminProductFeedbackDestinationsState,
} from "@/areas/operations/admin/product-feedback/AdminProductFeedbackDestinationsCard";
import { AdminProductFeedbackMoveReports } from "@/areas/operations/admin/product-feedback/AdminProductFeedbackMoveReports";
import {
	AdminProductFeedbackNeedsActionList,
	type AdminProductFeedbackNeedsActionState,
} from "@/areas/operations/admin/product-feedback/AdminProductFeedbackNeedsActionList";
import { isSettling } from "@/areas/operations/product-feedback/sharing-copy";
import { FilterToggle } from "@/components/common/FilterToggle";
import { ResultCount } from "@/components/common/ResultCount";
import { PageHeader } from "@/components/layout/PageHeader";
import { PageLayout } from "@/components/layout/PageLayout";
import { Section } from "@/components/layout/Section";
import { useClampedPage } from "@/hooks/use-clamped-page";
import { useConfirmAccess } from "@/hooks/use-confirm-access";
import { filedUnder, pathString, usePendingMutationIds } from "@/hooks/use-pending-mutation-ids";
import { instanceAdminHead } from "@/lib/page-title";
import { problemDetailOf, type StepUpChallenge, stepUpChallengeOf } from "@/lib/problem-detail";
import { pageParam, useSearchState } from "@/lib/search-params";

const PAGE_SIZE = 20;
const SETTLING_REFRESH_MS = 10_000;
const TRIAGE_KEY = ["adminTriageProductFeedback"];
const RETRY_KEY = ["retryProductFeedbackFiling"];
const FILE_KEY = ["fileSavedProductFeedback"];
const CONFIRM_KEY = ["confirmProductFeedbackCleanup"];

const STATUS_OPTIONS: { value: FeedbackStatusFilter; label: string }[] = [
	{ value: "OPEN", label: "Needs you" },
	{ value: "IN_FLIGHT", label: "On its way" },
	{ value: "ON_GITHUB", label: "On GitHub" },
	{ value: "RESOLVED", label: "Closed" },
	{ value: "ALL", label: "All" },
];

export const Route = createFileRoute("/_authenticated/admin/feedback")({
	head: instanceAdminHead("Product feedback"),
	validateSearch: z.object({
		status: z
			.enum(["OPEN", "IN_FLIGHT", "ON_GITHUB", "RESOLVED", "ALL"])
			.optional()
			.catch(undefined),
		page: z.coerce.number().int().min(0).optional().catch(undefined),
	}),
	component: AdminProductFeedbackPage,
});

function AdminProductFeedbackPage() {
	const { status = "OPEN", page = 0 } = Route.useSearch();
	const setSearch = useSearchState();
	const queryClient = useQueryClient();
	const feedbackOptions = adminListProductFeedbackOptions({
		query: { status, page, size: PAGE_SIZE },
	});
	const feedbackQuery = useQuery({
		...feedbackOptions,
		placeholderData: keepPreviousData,
		refetchInterval: (query) =>
			query.state.data?.content.some((report) => isSettling(report.state)) === true
				? SETTLING_REFRESH_MS
				: false,
	});
	const triage = useMutation({
		...filedUnder(TRIAGE_KEY, adminTriageProductFeedbackMutation()),
		// Every status, not just the one showing: an item resolved here leaves "Open" and joins "Resolved".
		onSuccess: () => {
			void queryClient.invalidateQueries({ queryKey: adminListProductFeedbackQueryKey() });
		},
		onError: (error) =>
			toast.error("We could not update the feedback", { description: problemDetailOf(error) }),
	});
	const fileAll = useMutation({
		...fileAllSavedProductFeedbackMutation(),
		onSuccess: async ({ moved }) => {
			await Promise.all([
				queryClient.invalidateQueries({ queryKey: adminListProductFeedbackQueryKey() }),
				queryClient.invalidateQueries({ queryKey: getProductFeedbackDestinationsQueryKey() }),
			]);
			toast.success(moved === 1 ? "1 report sent to filing" : `${moved} reports sent to filing`);
		},
		onError: (error) => {
			const stepUp = stepUpChallengeOf(error);
			if (stepUp) {
				setChallenge(stepUp);
				return;
			}
			toast.error("We could not move the reports", { description: problemDetailOf(error) });
		},
	});
	const pendingIds = usePendingMutationIds(TRIAGE_KEY, (variables) =>
		pathString(variables, "feedbackId"),
	);
	const filingIds = usePendingMutationIds(FILE_KEY, (variables) =>
		pathString(variables, "feedbackId"),
	);
	const emailStatus = useQuery(getEmailStatusOptions());

	const destinationsQuery = useQuery(getProductFeedbackDestinationsOptions());
	const modelsQuery = useQuery(adminListLlmModelsOptions());
	// Changing a destination asks for a recent sign-in; the refusal opens that ask instead of a toast.
	const [challenge, setChallenge] = useState<StepUpChallenge>();
	const confirmAccess = useConfirmAccess(challenge !== undefined);
	const fileSaved = useMutation({
		...filedUnder(FILE_KEY, fileSavedProductFeedbackMutation()),
		// Awaited, so the button stays busy until the row is gone and a second click cannot follow.
		onSuccess: async () => {
			await Promise.all([
				queryClient.invalidateQueries({ queryKey: adminListProductFeedbackQueryKey() }),
				queryClient.invalidateQueries({ queryKey: getProductFeedbackDestinationsQueryKey() }),
			]);
			toast.success("Report sent to filing");
		},
		onError: (error) => {
			const stepUp = stepUpChallengeOf(error);
			if (stepUp) {
				setChallenge(stepUp);
				return;
			}
			toast.error("We could not file this report", { description: problemDetailOf(error) });
		},
	});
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

	const needsActionQuery = useQuery(listProductFeedbackNeedsActionOptions());
	const retryFiling = useMutation({
		...filedUnder(RETRY_KEY, retryProductFeedbackFilingMutation()),
		onSuccess: () => {
			toast.success("The report is filing again");
		},
		onError: (error) =>
			toast.error("We could not retry the report", { description: problemDetailOf(error) }),
		onSettled: () => {
			void queryClient.invalidateQueries({ queryKey: listProductFeedbackNeedsActionQueryKey() });
			void queryClient.invalidateQueries({ queryKey: getProductFeedbackDestinationsQueryKey() });
			void queryClient.invalidateQueries({ queryKey: adminListProductFeedbackQueryKey() });
		},
	});
	const confirmCleanup = useMutation({
		...filedUnder(CONFIRM_KEY, confirmProductFeedbackCleanupMutation()),
		onSuccess: () => {
			toast.success("Step confirmed");
		},
		onError: (error) =>
			toast.error("We could not confirm the step", { description: problemDetailOf(error) }),
		onSettled: () => {
			void queryClient.invalidateQueries({ queryKey: listProductFeedbackNeedsActionQueryKey() });
			void queryClient.invalidateQueries({ queryKey: getProductFeedbackDestinationsQueryKey() });
			void queryClient.invalidateQueries({ queryKey: adminListProductFeedbackQueryKey() });
		},
	});
	const retryingIds = usePendingMutationIds(RETRY_KEY, (variables) =>
		pathString(variables, "feedbackId"),
	);
	const confirmingIds = usePendingMutationIds(CONFIRM_KEY, (variables) =>
		pathString(variables, "cleanupId"),
	);
	let needsActionState: AdminProductFeedbackNeedsActionState;
	if (needsActionQuery.isPending) {
		needsActionState = { status: "loading" };
	} else if (needsActionQuery.isError) {
		needsActionState = {
			status: "error",
			error: needsActionQuery.error,
			...readRetry(needsActionQuery),
		};
	} else {
		needsActionState = {
			status: "ready",
			items: needsActionQuery.data.items,
			cleanups: needsActionQuery.data.cleanups,
		};
	}
	const onPageChange = (next: number) => {
		void setSearch((previous) => ({ ...previous, page: pageParam(next) }));
	};
	const isMissingPage = useClampedPage({
		page,
		query: feedbackQuery,
		queryKey: feedbackOptions.queryKey,
		onPageChange,
	});

	let state: AdminFeedbackListState;
	if (feedbackQuery.isError) {
		state = {
			status: "error",
			error: feedbackQuery.error,
			...readRetry(feedbackQuery),
		};
	} else if (feedbackQuery.isPending || isMissingPage) {
		state = { status: "loading" };
	} else {
		state = {
			status: "ready",
			items: feedbackQuery.data.content,
			filter: status,
			page,
			totalPages: feedbackQuery.data.totalPages,
			onPageChange,
		};
	}

	return (
		<PageLayout>
			<PageHeader
				icon={<Inbox />}
				title="Product feedback"
				description="Ideas, bug reports and comments from users, and where the instance files them."
			/>

			<AdminProductFeedbackDestinationsCard state={destinationsState} />

			<Section
				title="Needs action"
				description="Reports that failed to file on GitHub, and erased reports whose issues a maintainer must finish removing. If this instance can send email, the admin email announces each one."
			>
				<AdminProductFeedbackNeedsActionList
					state={needsActionState}
					pendingIds={new Set([...retryingIds, ...confirmingIds])}
					onRetryFiling={(item) => retryFiling.mutate({ path: { feedbackId: item.id } })}
					onConfirmCleanup={(cleanup) => confirmCleanup.mutate({ path: { cleanupId: cleanup.id } })}
				/>
			</Section>

			<Section
				title="Reports"
				description={
					emailStatus.data?.configured === false
						? "This instance cannot send email, so no one is told about new reports. The sidebar count is the only signal. Marking one resolved does not notify the sender."
						: "Marking one resolved does not notify the sender."
				}
			>
				<div className="flex flex-wrap items-center justify-between gap-3">
					<FilterToggle
						label="Show"
						options={STATUS_OPTIONS}
						value={status}
						onChange={(next) => {
							void setSearch((previous) => ({
								...previous,
								status: next === "OPEN" ? undefined : next,
								page: undefined,
							}));
						}}
					/>
					<ResultCount
						total={feedbackQuery.data?.totalElements}
						noun={["piece of feedback", "pieces of feedback"]}
						hasFilter={status !== "ALL"}
					/>
				</div>

				<AdminProductFeedbackMoveReports
					reportIds={
						state.status === "ready"
							? state.items.filter((item) => item.canFile).map((item) => item.id)
							: []
					}
					moving={fileAll.isPending}
					onMove={(reportIds) => fileAll.mutate({ body: { reportIds } })}
				/>

				<AdminFeedbackList
					state={state}
					pendingIds={pendingIds}
					filingIds={filingIds}
					onTriage={(item, resolved) =>
						triage.mutate({ path: { feedbackId: item.id }, body: { resolved } })
					}
					onFile={(item) => fileSaved.mutate({ path: { feedbackId: item.id } })}
				/>
			</Section>

			<ConfirmAccessDialog
				open={challenge !== undefined}
				onOpenChange={(open) => {
					if (!open) {
						setChallenge(undefined);
					}
				}}
				maxAgeSeconds={challenge?.maxAgeSeconds}
				providers={confirmAccess.providers}
				loading={confirmAccess.loading}
				error={confirmAccess.error}
				onRetry={confirmAccess.retry}
				retrying={confirmAccess.retrying}
				onSignIn={confirmAccess.signIn}
			/>
		</PageLayout>
	);
}
