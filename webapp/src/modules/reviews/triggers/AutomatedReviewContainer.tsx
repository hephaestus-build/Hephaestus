import { useMutation, useQuery, useQueryClient, type UseQueryResult } from "@tanstack/react-query";
import type { ReactNode } from "react";

import {
	createReviewScheduleMutation,
	deleteReviewScheduleMutation,
	listReviewSchedulesOptions,
	listReviewSchedulesQueryKey,
	previewReviewScopeMutation,
	setReviewScheduleEnabledMutation,
	updateReviewScheduleMutation,
} from "@/api/@tanstack/react-query.gen";
import type { ReviewSchedule, UpdateReviewSettingsRequest, Workspace } from "@/api/types.gen";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { combineReadFailures, queryLoadState } from "@/lib/panel-state";
import { problemDetailOf, problemStatusOf } from "@/lib/problem-detail";
import { hasText } from "@/lib/text";
import { toast } from "@/lib/toast";
import { reviewBatchesOptions, reviewSettingsOptions } from "./review-settings-cache";
import { ReviewSettingsSkeleton } from "./ReviewSettingsSkeleton";
import { usePracticeReviewSettingsMutation } from "./use-practice-review-settings";
import {
	WorkspacePracticeReviewSchedule,
	type WorkspacePracticeReviewScheduleProps,
} from "./WorkspacePracticeReviewSchedule";
import type {
	PeopleScopeOptions,
	RepositoryScopeOptions,
} from "./WorkspacePracticeReviewScopeSettings";
import {
	WorkspacePracticeReviewSettings,
	type WorkspacePracticeReviewSettingsProps,
} from "./WorkspacePracticeReviewSettings";

/** A schedule's version, as the strong entity tag the server compares an If-Match against. */
const scheduleTag = (schedule: ReviewSchedule) => `"${schedule.version}"`;

interface AutomatedReviewContainerProps {
	workspaceSlug: string;
	/** The workspace, whose switches decide whether reviews run at all. */
	workspace: UseQueryResult<Workspace, unknown>;
	onWorkspaceChange: WorkspacePracticeReviewSettingsProps["workspace"]["onUpdate"];
	workspaceChangePending: boolean;
	model: WorkspacePracticeReviewSettingsProps["model"];
	repositories: RepositoryScopeOptions;
	people: PeopleScopeOptions;
	/** Runs when a change of the review settings is settled. */
	onSettingsSettled: () => void;
}

export function AutomatedReviewContainer({
	workspaceSlug,
	workspace,
	onWorkspaceChange,
	workspaceChangePending,
	model,
	repositories,
	people,
	onSettingsSettled,
}: AutomatedReviewContainerProps) {
	const queryClient = useQueryClient();
	const reviewSettingsQuery = useQuery(reviewSettingsOptions(workspaceSlug));
	const schedulesQuery = useQuery(listReviewSchedulesOptions({ path: { workspaceSlug } }));
	const scheduledBatchesQuery = useQuery(reviewBatchesOptions(workspaceSlug, "SCHEDULE"));
	const scopePreview = useMutation(previewReviewScopeMutation());

	const updateReviewSettings = usePracticeReviewSettingsMutation(
		workspaceSlug,
		{
			success: "Review settings updated",
			error: "We could not update review settings",
			changedElsewhere: "Review settings changed elsewhere",
		},
		onSettingsSettled,
	);
	// The server computes schedule timing; invalidate the list rather than predict the next run.
	const invalidateSchedules = async () =>
		queryClient.invalidateQueries({
			queryKey: listReviewSchedulesQueryKey({ path: { workspaceSlug } }),
		});
	const scheduleFailed = (verb: string) => (error: unknown) => {
		void invalidateSchedules();
		toast.error(`We could not ${verb} this recurring check`, {
			description: problemDetailOf(error),
		});
	};
	const createSchedule = useMutation({
		...createReviewScheduleMutation(),
		onSuccess: () => {
			void invalidateSchedules();
			toast.success("Recurring check started");
		},
		onError: scheduleFailed("start"),
	});
	const replaceSchedule = useMutation({
		...updateReviewScheduleMutation(),
		onSuccess: () => {
			void invalidateSchedules();
		},
		onError: scheduleFailed("update"),
	});
	const enableSchedule = useMutation({
		...setReviewScheduleEnabledMutation(),
		onSuccess: (schedule) => {
			void invalidateSchedules();
			toast.success(schedule.enabled ? "Recurring check resumed" : "Recurring check paused");
		},
		onError: scheduleFailed("change"),
	});
	const deleteSchedule = useMutation({
		...deleteReviewScheduleMutation(),
		onSuccess: () => {
			void invalidateSchedules();
			toast.success("Recurring check deleted");
		},
		onError: (error) => {
			if (problemStatusOf(error) === 409) {
				toast.error("This recurring check has already run", {
					description: "Its earlier runs keep it in place. Pause it instead.",
				});
				return;
			}
			scheduleFailed("delete")(error);
		},
	});

	const failure = combineReadFailures([reviewSettingsQuery, workspace]);

	let reviewSettings: ReactNode;
	if (failure !== undefined) {
		reviewSettings = <QueryErrorAlert title="We could not load the review settings" {...failure} />;
	} else if (!reviewSettingsQuery.data || !workspace.data) {
		reviewSettings = <ReviewSettingsSkeleton />;
	} else {
		reviewSettings = (
			<WorkspacePracticeReviewSettings
				workspaceSlug={workspaceSlug}
				model={model}
				workspace={{
					enabled: workspace.data.practicesEnabled,
					offForOrganization: reviewSettingsQuery.data.offForOrganization,
					startsFromActivity: workspace.data.practiceReviewEventEnabled,
					startsOnRequest: workspace.data.practiceReviewRequestEnabled,
					pending: workspaceChangePending,
					onUpdate: onWorkspaceChange,
				}}
				policy={{
					settings: reviewSettingsQuery.data,
					pending: updateReviewSettings.isPending,
					onUpdate: async (settings: UpdateReviewSettingsRequest, sourceEtag?: string) => {
						await updateReviewSettings.mutateAsync({
							path: { workspaceSlug },
							body: settings,
							headers: hasText(sourceEtag) ? { "If-Match": sourceEtag } : undefined,
						});
					},
				}}
				scope={{
					preview: async (scope) =>
						scopePreview.mutateAsync({ path: { workspaceSlug }, body: scope }),
					repositories,
					people,
				}}
			/>
		);
	}

	let pendingSchedule: WorkspacePracticeReviewScheduleProps["pending"];
	if (createSchedule.isPending) {
		pendingSchedule = "create";
	} else if (replaceSchedule.isPending) {
		pendingSchedule = { scheduleId: replaceSchedule.variables.path.scheduleId, action: "replace" };
	} else if (enableSchedule.isPending) {
		pendingSchedule = { scheduleId: enableSchedule.variables.path.scheduleId, action: "toggle" };
	} else if (deleteSchedule.isPending) {
		pendingSchedule = { scheduleId: deleteSchedule.variables.path.scheduleId, action: "delete" };
	}
	return (
		<div className="max-w-3xl space-y-8">
			{reviewSettings}
			<WorkspacePracticeReviewSchedule
				schedules={schedulesQuery.data ?? []}
				recentBatches={scheduledBatchesQuery.data?.content ?? []}
				scheduleLoad={queryLoadState(schedulesQuery)}
				runLoad={queryLoadState(scheduledBatchesQuery)}
				pending={pendingSchedule}
				onCreate={(input) => createSchedule.mutate({ path: { workspaceSlug }, body: input })}
				onReplace={(schedule, input) =>
					replaceSchedule.mutate({
						path: { workspaceSlug, scheduleId: schedule.id },
						body: input,
						headers: { "If-Match": scheduleTag(schedule) },
					})
				}
				onSetEnabled={(schedule, enabled) =>
					enableSchedule.mutate({
						path: { workspaceSlug, scheduleId: schedule.id },
						body: { enabled },
						headers: { "If-Match": scheduleTag(schedule) },
					})
				}
				onDelete={(schedule) =>
					deleteSchedule.mutate({
						path: { workspaceSlug, scheduleId: schedule.id },
						headers: { "If-Match": scheduleTag(schedule) },
					})
				}
			/>
		</div>
	);
}
