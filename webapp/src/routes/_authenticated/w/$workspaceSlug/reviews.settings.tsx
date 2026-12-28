import {
	noop,
	useInfiniteQuery,
	useMutation,
	useQuery,
	useQueryClient,
} from "@tanstack/react-query";
import { createFileRoute, redirect } from "@tanstack/react-router";
import { differenceInCalendarDays } from "date-fns";
import type { ReactNode } from "react";
import {
	createReviewBatchMutation,
	createReviewScheduleMutation,
	deleteReviewScheduleMutation,
	getFeedbackModeRollupOptions,
	getFeedbackSettingsOptions,
	getReviewSettingsOptions,
	getPracticeSettingsOptions,
	getWorkspaceOptions,
	listModelAssignmentsOptions,
	listMembershipsInfiniteOptions,
	listPracticeGroupsOptions,
	listPracticesOptions,
	listReviewBatchesOptions,
	listReviewBatchesQueryKey,
	listReviewItemsInfiniteOptions,
	listReviewSchedulesOptions,
	listReviewSchedulesQueryKey,
	previewReviewScopeMutation,
	setReviewScheduleEnabledMutation,
	updateReviewBatchStatusMutation,
	updateReviewScheduleMutation,
} from "@/api/@tanstack/react-query.gen";
import type {
	AccountRef,
	CreateReviewBatchRequest,
	ReviewSchedule,
	UpdateReviewSettingsRequest,
} from "@/api/types.gen";
import {
	type FeedbackModeTreeState,
	PracticeFeedbackModeSection,
} from "@/areas/practices/admin/practices/practice-feedback-mode/PracticeFeedbackModeSection";
import {
	FeedbackModeSkeleton,
	ReviewSettingsSkeleton,
} from "@/areas/practices/admin/practices/PracticeSkeletons";
import { reviewSearchSchema } from "@/areas/practices/admin/practices/review/review-sections";
import { ReviewSettingsPage } from "@/areas/practices/admin/practices/review/ReviewSettingsPage";
import { WorkspacePracticeReviewBatch } from "@/areas/practices/admin/practices/WorkspacePracticeReviewBatch";
import {
	WorkspacePracticeReviewSchedule,
	type WorkspacePracticeReviewScheduleProps,
} from "@/areas/practices/admin/practices/WorkspacePracticeReviewSchedule";
import type {
	PeopleScopeOptions,
	RepositoryScopeOptions,
} from "@/areas/practices/admin/practices/WorkspacePracticeReviewScopeSettings";
import {
	WorkspacePracticeReviewSettings,
	type PracticeReviewWorkspaceUpdate,
} from "@/areas/practices/admin/practices/WorkspacePracticeReviewSettings";
import { useBulkReviewerChange } from "@/areas/practices/hooks/use-bulk-reviewer-change";
import { useFeedbackSettingsMutation } from "@/areas/practices/hooks/use-feedback-settings";
import { usePracticeFeedbackModeMutations } from "@/areas/practices/hooks/use-practice-feedback-mode-mutations";
import { usePracticeReviewSettingsMutation } from "@/areas/practices/hooks/use-practice-review-settings";
import { usePracticeSettingsMutation } from "@/areas/practices/hooks/use-practice-settings";
import { reviewModelOf, useReviewReadiness } from "@/areas/practices/hooks/use-review-readiness";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { DEFAULT_REVIEW_SECTION } from "@/components/practice-vocabulary/practice-setup-address";
import { useUpdateWorkspaceFeatures } from "@/hooks/use-update-workspace-features";
import { ITEM_KIND } from "@/lib/item-kinds";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { workspaceAdminHead } from "@/lib/page-title";
import { combineReadFailures, queryLoadState, readRetry } from "@/lib/panel-state";
import { problemDetailOf, problemStatusOf } from "@/lib/problem-detail";
import { useSearchState } from "@/lib/search-params";
import { hasText } from "@/lib/text";
import { toast } from "@/lib/toast";
import { hasMinimumWorkspaceRole } from "@/lib/workspace-roles";
import { resolveWorkspaceMembership } from "@/runtime/auth/guard";
import { pagedListState, usePausedNextPage } from "@/runtime/tanstack-query/infinite-list";
import { loadedPages, offsetPageParams } from "@/runtime/tanstack-query/list-pages";
import { useEveryPage } from "@/runtime/tanstack-query/use-every-page";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/reviews/settings")({
	head: workspaceAdminHead(PAGE_LABELS["review-settings"]),
	validateSearch: reviewSearchSchema,
	staticData: { workspaceAccess: { role: "ADMIN", instanceAdmin: true } },
	beforeLoad: async ({ context, params }) => {
		if (context.administrationWorkspace !== undefined) {
			return;
		}
		const membership = await resolveWorkspaceMembership(context.queryClient, params.workspaceSlug);
		if (!hasMinimumWorkspaceRole(membership?.role, "ADMIN")) {
			throw redirect({ to: "/w/$workspaceSlug/work/reviews", params, replace: true });
		}
	},
	codeSplitGroupings: [["loader"], ["component"], ["errorComponent"], ["notFoundComponent"]],
	loaderDeps: ({ search }) => ({ section: search.section ?? DEFAULT_REVIEW_SECTION }),
	// The router scrolls to a link's heading once, on the first render, so the data that draws the
	// heading is in the cache by then. A failed read is left to the section's own error state.
	loader: async ({ context, params: { workspaceSlug }, deps: { section } }) => {
		if (section === "past-work") {
			return;
		}
		const read = { staleTime: "static", retry: false } as const;
		const path = { workspaceSlug };
		await Promise.all(
			section === "automated-review"
				? [
						context.queryClient
							.query({ ...getReviewSettingsOptions({ path }), ...read })
							.catch(noop),
						context.queryClient.query({ ...getWorkspaceOptions({ path }), ...read }).catch(noop),
					]
				: [
						context.queryClient
							.query({ ...getPracticeSettingsOptions({ path }), ...read })
							.catch(noop),
						context.queryClient
							.query({ ...getFeedbackSettingsOptions({ path }), ...read })
							.catch(noop),
					],
		);
	},
	remountDeps: ({ params }) => params.workspaceSlug,
	component: ReviewRoute,
});

const PICKER_PAGE_SIZE = 100;

function ReviewRoute() {
	const { workspaceSlug } = Route.useParams();
	const { section, overrides } = Route.useSearch();
	const setSearch = useSearchState();

	const readiness = useReviewReadiness(workspaceSlug);

	return (
		<ReviewSettingsPage
			section={section ?? DEFAULT_REVIEW_SECTION}
			onSectionChange={async (next) => {
				await setSearch((previous) => ({
					...previous,
					section: next === DEFAULT_REVIEW_SECTION ? undefined : next,
				}));
			}}
			readiness={readiness}
			workspaceSlug={workspaceSlug}
			sections={{
				"feedback-mode": (
					<FeedbackModeSection
						workspaceSlug={workspaceSlug}
						overridesOnly={overrides === true}
						onOverridesOnlyChange={(next) => {
							void setSearch((previous) => ({
								...previous,
								overrides: next ? true : undefined,
							}));
						}}
					/>
				),
				"automated-review": <AutomatedReviewSection workspaceSlug={workspaceSlug} />,
				"past-work": <PastWorkSection workspaceSlug={workspaceSlug} />,
			}}
		/>
	);
}

interface FeedbackModeSectionProps {
	workspaceSlug: string;
	overridesOnly: boolean;
	onOverridesOnlyChange: (next: boolean) => void;
}

function FeedbackModeSection({
	workspaceSlug,
	overridesOnly,
	onOverridesOnlyChange,
}: FeedbackModeSectionProps) {
	const practiceSettingsQuery = useQuery(getPracticeSettingsOptions({ path: { workspaceSlug } }));
	const feedbackSettingsQuery = useQuery(getFeedbackSettingsOptions({ path: { workspaceSlug } }));
	const rollupQuery = useQuery(getFeedbackModeRollupOptions({ path: { workspaceSlug } }));
	const groupsQuery = useQuery(listPracticeGroupsOptions({ path: { workspaceSlug } }));
	const practicesQuery = useQuery(listPracticesOptions({ path: { workspaceSlug } }));

	const feedbackModes = usePracticeFeedbackModeMutations(workspaceSlug);
	const reviewers = useBulkReviewerChange(workspaceSlug);
	const updatePracticeSettings = usePracticeSettingsMutation(workspaceSlug);
	const updateFeedbackSettings = useFeedbackSettingsMutation(workspaceSlug);

	// Data first: a failed background refetch keeps the controls the reader already has.
	if (practiceSettingsQuery.data === undefined || feedbackSettingsQuery.data === undefined) {
		const failure = combineReadFailures([practiceSettingsQuery, feedbackSettingsQuery]);
		return failure === undefined ? (
			<FeedbackModeSkeleton />
		) : (
			<QueryErrorAlert title="We could not load the review settings" {...failure} />
		);
	}

	const treeFailure = combineReadFailures([rollupQuery, groupsQuery, practicesQuery]);
	let tree: FeedbackModeTreeState;
	if (treeFailure !== undefined) {
		tree = treeFailure;
	} else if (rollupQuery.data && groupsQuery.data && practicesQuery.data) {
		tree = {
			status: "ready",
			rollup: rollupQuery.data,
			groups: groupsQuery.data,
			practices: practicesQuery.data,
		};
	} else {
		tree = { status: "loading" };
	}

	return (
		<PracticeFeedbackModeSection
			workspaceSlug={workspaceSlug}
			practiceSettings={practiceSettingsQuery.data}
			feedbackSettings={feedbackSettingsQuery.data}
			tree={tree}
			pending={{
				workspaceDefault: updatePracticeSettings.isPending,
				sending: updateFeedbackSettings.isPending,
				groupSlugs: feedbackModes.pendingGroupSlugs,
				practiceSlugs: feedbackModes.pendingPracticeSlugs,
				bulk: feedbackModes.bulk ?? reviewers.bulk,
			}}
			overridesOnly={overridesOnly}
			onOverridesOnlyChange={onOverridesOnlyChange}
			onSetWorkspaceDefault={(defaultFeedbackMode) =>
				updatePracticeSettings.mutate({ path: { workspaceSlug }, body: { defaultFeedbackMode } })
			}
			onClearWorkspaceDefault={() =>
				updatePracticeSettings.mutate({
					path: { workspaceSlug },
					body: { reset: ["DEFAULT_FEEDBACK_MODE"] },
				})
			}
			onSetWorkspaceWorkCopy={(workCopyEnabled) =>
				updatePracticeSettings.mutate({ path: { workspaceSlug }, body: { workCopyEnabled } })
			}
			onSetSending={(update) =>
				updateFeedbackSettings.mutate({ path: { workspaceSlug }, body: update })
			}
			onSetGroupFeedbackMode={(groupSlug, feedbackMode) =>
				feedbackModes.setGroupFeedbackMode.mutate({
					path: { workspaceSlug, groupSlug },
					body: { feedbackMode, workCopyEnabled: null },
				})
			}
			onClearGroupFeedbackMode={(groupSlug) =>
				feedbackModes.setGroupFeedbackMode.mutate({
					path: { workspaceSlug, groupSlug },
					// Clearing the mode clears the choice with it, so a later mode starts from on.
					body: { feedbackMode: null, workCopyEnabled: true },
				})
			}
			onSetGroupWorkCopy={(group, workCopyEnabled) =>
				feedbackModes.setGroupFeedbackMode.mutate({
					path: { workspaceSlug, groupSlug: group.slug },
					body: { feedbackMode: group.feedbackMode.effective, workCopyEnabled },
				})
			}
			onSetPracticeFeedbackMode={(practiceSlug, feedbackMode) =>
				feedbackModes.setPracticeFeedbackMode.mutate({
					path: { workspaceSlug, practiceSlug },
					body: { feedbackMode, workCopyEnabled: null },
				})
			}
			onClearPracticeFeedbackMode={(practiceSlug) =>
				feedbackModes.setPracticeFeedbackMode.mutate({
					path: { workspaceSlug, practiceSlug },
					body: { feedbackMode: null, workCopyEnabled: true },
				})
			}
			onSetPracticeWorkCopy={(practice, workCopyEnabled) =>
				feedbackModes.setPracticeFeedbackMode.mutate({
					path: { workspaceSlug, practiceSlug: practice.slug },
					body: { feedbackMode: practice.feedbackMode.effective, workCopyEnabled },
				})
			}
			onBulkSetFeedbackMode={(practiceSlugs, feedbackMode) => {
				void feedbackModes.setManyPracticeFeedbackModes(practiceSlugs, feedbackMode);
			}}
			onBulkSetReviewer={(practiceSlugs, reviewer) => {
				const chosen = new Set(practiceSlugs);
				void reviewers.setManyReviewers(
					(practicesQuery.data ?? []).filter((practice) => chosen.has(practice.slug)),
					reviewer,
				);
			}}
		/>
	);
}

function accountLabel(account: AccountRef): string {
	return (
		[
			account.displayName,
			...account.identities.flatMap((identity) => [identity.displayName, identity.login]),
		].find((name): name is string => hasText(name)) ?? `Member ${account.id}`
	);
}

function accountDescription(account: AccountRef): string | undefined {
	const logins = account.identities.flatMap((identity) =>
		hasText(identity.login) ? [`@${identity.login}`] : [],
	);
	if (account.status === "UNCLAIMED") {
		logins.push("not signed in yet");
	}
	return logins.length === 0 ? undefined : logins.join(", ");
}

/** A schedule's version, as the strong entity tag the server compares an If-Match against. */
const scheduleTag = (schedule: ReviewSchedule) => `"${schedule.version}"`;

function AutomatedReviewSection({ workspaceSlug }: { workspaceSlug: string }) {
	const queryClient = useQueryClient();
	const reviewSettingsQuery = useQuery(getReviewSettingsOptions({ path: { workspaceSlug } }));
	const bindingsQuery = useQuery(listModelAssignmentsOptions({ path: { workspaceSlug } }));
	const settingsReviewModel = reviewModelOf(bindingsQuery);
	const workspaceQuery = useQuery(getWorkspaceOptions({ path: { workspaceSlug } }));
	const schedulesQuery = useQuery(listReviewSchedulesOptions({ path: { workspaceSlug } }));
	const scheduledBatchesQuery = useQuery({
		...listReviewBatchesOptions({ path: { workspaceSlug }, query: { origin: "SCHEDULE" } }),
		refetchInterval: (query) =>
			query.state.data?.content.some(
				(batch) => batch.status === "RUNNING" || batch.status === "PAUSED",
			) === true
				? ACTIVE_BATCH_POLL_MS
				: false,
	});
	const repositoriesOptions = listReviewItemsInfiniteOptions({
		path: { workspaceSlug },
		query: { itemKind: ITEM_KIND.repository, size: PICKER_PAGE_SIZE },
	});
	const repositoriesQuery = useInfiniteQuery({ ...repositoriesOptions, ...offsetPageParams });
	useQueryReadRefusal(
		repositoriesOptions.queryKey,
		repositoriesQuery.isError,
		repositoriesQuery.error,
	);
	// A count of the chosen people needs all of a workspace's members.
	const membersQuery = useInfiniteQuery({
		...listMembershipsInfiniteOptions({
			path: { workspaceSlug },
			query: { size: PICKER_PAGE_SIZE },
		}),
		...offsetPageParams,
	});
	useEveryPage(membersQuery);
	const scopePreview = useMutation(previewReviewScopeMutation());

	const updateReviewSettings = usePracticeReviewSettingsMutation(workspaceSlug, {
		success: "Review settings updated",
		error: "We could not update review settings",
		changedElsewhere: "Review settings changed elsewhere",
	});
	const updateFeatures = useUpdateWorkspaceFeatures(workspaceSlug, {
		success: "Practice review settings updated",
		error: "We could not update practice review settings",
	});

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

	const failure = combineReadFailures([reviewSettingsQuery, workspaceQuery]);

	const pausedNextPage = usePausedNextPage(
		repositoriesOptions.queryKey,
		repositoriesQuery.fetchStatus,
	);
	const repositoryRows = pagedListState(
		repositoriesQuery,
		(repository) => repository.id,
		pausedNextPage,
	);
	let repositoryOptions: RepositoryScopeOptions;
	if (repositoryRows.status === "ready") {
		const { status, rows, total, ...more } = repositoryRows;
		repositoryOptions = {
			status,
			// A repository with no record behind it carries only the kind's word and no provider.
			options: rows.map((repository) => ({
				itemId: repository.id,
				name: repository.label,
				removedAt: repository.removedAt,
				nameKnown: repository.provider !== undefined,
			})),
			total,
			more,
		};
	} else {
		repositoryOptions = repositoryRows;
	}

	let peopleOptions: PeopleScopeOptions;
	// Error first: a failed later page keeps the earlier pages and still has a next page.
	if (membersQuery.isError) {
		peopleOptions = {
			status: "error",
			error: membersQuery.error,
			...readRetry(membersQuery),
		};
	} else if (membersQuery.isPending || membersQuery.hasNextPage) {
		peopleOptions = { status: "loading" };
	} else {
		peopleOptions = {
			status: "ready",
			options: loadedPages(membersQuery.data)
				.flatMap((page) => page.content)
				.filter((member) => member.eligibleForPracticeReview)
				.map((member) => ({
					value: member.account.id,
					label: accountLabel(member.account),
					description: accountDescription(member.account),
				})),
		};
	}

	let reviewSettings: ReactNode;
	if (failure !== undefined) {
		reviewSettings = <QueryErrorAlert title="We could not load the review settings" {...failure} />;
	} else if (!reviewSettingsQuery.data || !workspaceQuery.data) {
		reviewSettings = <ReviewSettingsSkeleton />;
	} else {
		reviewSettings = (
			<WorkspacePracticeReviewSettings
				workspaceSlug={workspaceSlug}
				model={
					settingsReviewModel.status === "error"
						? {
								...settingsReviewModel,
								...readRetry(bindingsQuery),
							}
						: settingsReviewModel
				}
				workspace={{
					enabled: workspaceQuery.data.practicesEnabled,
					startsFromActivity: workspaceQuery.data.practiceReviewEventEnabled,
					startsOnRequest: workspaceQuery.data.practiceReviewRequestEnabled,
					pending: updateFeatures.isPending,
					onUpdate: (settings: PracticeReviewWorkspaceUpdate) =>
						updateFeatures.mutate({ path: { workspaceSlug }, body: settings }),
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
					repositories: repositoryOptions,
					people: peopleOptions,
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
				workspaceSlug={workspaceSlug}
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

const ACTIVE_BATCH_POLL_MS = 15_000;

function PastWorkSection({ workspaceSlug }: { workspaceSlug: string }) {
	const queryClient = useQueryClient();

	const batchesQuery = useQuery({
		...listReviewBatchesOptions({ path: { workspaceSlug }, query: { origin: "BACKFILL" } }),
		refetchInterval: (query) =>
			query.state.data?.content.some(
				(batch) => batch.status === "RUNNING" || batch.status === "PAUSED",
			) === true
				? ACTIVE_BATCH_POLL_MS
				: false,
	});

	const invalidate = async () =>
		queryClient.invalidateQueries({
			queryKey: listReviewBatchesQueryKey({ path: { workspaceSlug } }),
		});

	const estimate = useMutation({
		...createReviewBatchMutation(),
		onSuccess: () => {
			void invalidate();
		},
		onError: (error) => {
			toast.error("We could not estimate the cost of this review of past work", {
				description: problemDetailOf(error),
			});
		},
	});

	const updateStatus = useMutation({
		...updateReviewBatchStatusMutation(),
		onSuccess: (batch) => {
			void invalidate();
			if (batch.status === "RUNNING") {
				toast.success("Review of past work running");
			} else if (batch.status === "PAUSED") {
				toast.success("Review of past work paused");
			} else if (batch.status === "CANCELLED") {
				toast.success("Review of past work stopped");
			}
		},
		onError: (error) => {
			void invalidate();
			toast.error("We could not update this review of past work", {
				description: problemDetailOf(error),
			});
		},
	});

	const nextStatus = updateStatus.isPending ? updateStatus.variables.body.status : undefined;
	const change =
		nextStatus === "PAUSED" || nextStatus === "RUNNING" || nextStatus === "CANCELLED"
			? nextStatus
			: undefined;
	return (
		<div className="max-w-3xl">
			<WorkspacePracticeReviewBatch
				batches={batchesQuery.data?.content ?? []}
				totalBatches={batchesQuery.data?.totalElements ?? 0}
				load={queryLoadState(batchesQuery)}
				pending={estimate.isPending ? "estimate" : change}
				onEstimate={(request: CreateReviewBatchRequest) => {
					// The form ends its window at the time of the click. A retry must send the original window too.
					const previous = estimate.variables;
					if (
						estimate.isError &&
						previous?.path.workspaceSlug === workspaceSlug &&
						previous.body.itemKind === request.itemKind &&
						previous.body.from &&
						previous.body.to &&
						request.from &&
						request.to &&
						differenceInCalendarDays(previous.body.to, previous.body.from) ===
							differenceInCalendarDays(request.to, request.from)
					) {
						estimate.mutate(previous);
						return;
					}
					estimate.mutate({
						path: { workspaceSlug },
						body: request,
						headers: { "Idempotency-Key": crypto.randomUUID() },
					});
				}}
				onChangeStatus={(batch, status) =>
					updateStatus.mutate({
						path: { workspaceSlug, batchId: batch.id },
						body: { status },
						headers: { "If-Match": batch.etag },
					})
				}
			/>
		</div>
	);
}
