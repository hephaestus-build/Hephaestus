import { useInfiniteQuery, useQuery } from "@tanstack/react-query";
import { createFileRoute, Link } from "@tanstack/react-router";
import type { ReactNode } from "react";
import { z } from "zod";

import {
	getFeedbackSettingsOptions,
	getMentoringDeliverySummaryOptions,
	getPracticeDefinitionOptionsOptions,
	getPracticeSettingsOptions,
	getWorkspaceOverviewOptions,
	listPracticesOptions,
	listMentoringCommentsInfiniteOptions,
} from "@/api/@tanstack/react-query.gen";
import type { Practice, PracticeDefinitionOptions, WorkspaceNotice } from "@/api/types.gen";
import { MentoringFeedbackPage } from "@/areas/mentor/admin/mentoring/MentoringFeedbackPage";
import { useFeedbackSettingsMutation } from "@/areas/practices/hooks/use-feedback-settings";
import { usePracticeSettingsMutation } from "@/areas/practices/hooks/use-practice-settings";
import { recordLevel, type RecordRef } from "@/areas/reviews/admin/practice-reviews/review-layers";
import {
	practiceReviewsSearchSchema,
	parsePracticeReviewLevels,
} from "@/areas/reviews/admin/practice-reviews/review-levels";
import { readScope } from "@/areas/reviews/admin/practice-reviews/review-scope";
import { feedbackSearchSchema } from "@/areas/reviews/admin/practice-reviews/review-search";
import { detailStackKey } from "@/components/patterns/details/drawer/detail-stack";
import { useDetailStack } from "@/components/patterns/details/drawer/use-detail-stack";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";
import { useWorkspaceAccess } from "@/hooks/use-workspace-access";
import { toUtcDayParam } from "@/lib/date-range-search";
import { itemKindIcon, itemKindLabel, ITEM_KIND } from "@/lib/item-kinds";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { formatNumber } from "@/lib/numbers";
import { workspaceAdminHead } from "@/lib/page-title";
import { panelState } from "@/lib/panel-state";
import { connectionNoticeTitle } from "@/lib/provider/connection-notice-title";
import { getProviderLabel } from "@/lib/provider/provider-labels";
import { useSearchState } from "@/lib/search-params";
import { pagedListState, usePausedNextPage } from "@/runtime/tanstack-query/infinite-list";
import { offsetPageParams } from "@/runtime/tanstack-query/list-pages";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";
import { commentStatus } from "./-comment-status";

import { PracticeReviewDrawer } from "@/routes/_authenticated/w/$workspaceSlug/admin/practices/reviews/-PracticeReviewDrawer";
import { CommentDetails } from "./-CommentDetails";
import { DeliveryBreakdown } from "./-DeliveryBreakdown";
import { FeedbackHistory } from "./-FeedbackHistory";
import { connectionId, MentoringActivity } from "./-MentoringActivity";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/mentoring/")({
	head: workspaceAdminHead(PAGE_LABELS["sent-feedback"]),
	validateSearch: z.intersection(
		feedbackSearchSchema,
		practiceReviewsSearchSchema.extend({
			failed: z.literal(true).optional().catch(undefined),
			commentReason: z
				.string()
				.max(80)
				.regex(/^[A-Z_]+\/(?:FAILED|UNCONFIRMED|REMOVAL_FAILED)$/u)
				.optional()
				.catch(undefined),
			commentFrom: z.iso.date().optional().catch(undefined),
			commentTo: z.iso.date().optional().catch(undefined),
		}),
	),
	remountDeps: ({ params }) => params.workspaceSlug,
	component: FeedbackRoute,
});

function FeedbackRoute() {
	const { workspaceSlug } = Route.useParams();
	const search = Route.useSearch();
	const { failed, commentReason, commentFrom, commentTo } = search;
	const { administrationWorkspaceSlug } = useWorkspaceAccess();
	const readDelivery = administrationWorkspaceSlug === undefined;
	const setSearch = useSearchState();
	const path = { workspaceSlug };
	const sendingOptions = getFeedbackSettingsOptions({ path });
	const sending = useQuery(sendingOptions);
	const defaults = useQuery(getPracticeSettingsOptions({ path }));
	const practices = useQuery(listPracticesOptions({ path }));
	const definitions = useQuery(getPracticeDefinitionOptionsOptions({ path }));
	const overview = useQuery({ ...getWorkspaceOverviewOptions({ path }), enabled: readDelivery });
	const kinds =
		definitions.data?.itemTypes.filter((kind) => kind.events.some((event) => event.connected)) ??
		[];
	const commentKinds = kinds.filter((kind) => kind.feedbackOnWork);
	const canPost = !definitions.isPending && (kinds.length === 0 || commentKinds.length > 0);
	const canSendPrivate =
		!definitions.isPending &&
		(kinds.length === 0 || kinds.some((kind) => kind.kind !== ITEM_KIND.document));
	const summaryOptions = getMentoringDeliverySummaryOptions({ path });
	const summary = useQuery({ ...summaryOptions, enabled: readDelivery });
	const commentsOptions = listMentoringCommentsInfiniteOptions({
		path,
		query: {
			failed: failed === true,
			reason: commentReason,
			postedFrom: commentFrom === undefined ? undefined : new Date(commentFrom),
			postedTo: commentTo === undefined ? undefined : new Date(commentTo),
			size: 25,
		},
		querySerializer: (query) => {
			const params = new URLSearchParams();
			for (const [name, value] of Object.entries(query)) {
				if (value instanceof Date) {
					params.set(name, toUtcDayParam(value));
				} else if (
					typeof value === "number" ||
					typeof value === "boolean" ||
					typeof value === "string"
				) {
					params.set(name, String(value));
				}
			}
			return params.toString();
		},
	});
	const comments = useInfiniteQuery({
		...commentsOptions,
		...offsetPageParams,
		enabled: readDelivery,
	});
	const hasPublicHistory = (comments.data?.pages[0]?.totalElements ?? 0) > 0;
	const showPublicDelivery = canPost || hasPublicHistory;
	const connected = overview.data?.integrations?.connected ?? [];
	const faults = overview.data?.integrations?.faults ?? [];
	const commentProviders = new Set(
		commentKinds
			.flatMap(({ events }) => events.flatMap(({ raisedBy }) => raisedBy))
			.filter((provider) => connected.includes(provider)),
	);
	const commentSource = [...commentProviders]
		.map((provider) => getProviderLabel(provider))
		.join(" and ");
	const paused = usePausedNextPage(commentsOptions.queryKey, comments.fetchStatus);
	useQueryReadRefusal(commentsOptions.queryKey, comments.isError, comments.error);
	useQueryReadRefusal(summaryOptions.queryKey, summary.isError, summary.error);
	const update = useFeedbackSettingsMutation(workspaceSlug);
	const updateDefaults = usePracticeSettingsMutation(workspaceSlug);
	const stack = parsePracticeReviewLevels(search.detail);
	const controls = useDetailStack();
	const openOverTrace = (record: RecordRef) => {
		const [trace, over] = stack;
		if (trace?.kind !== "trace") {
			return;
		}
		if (over === undefined) {
			void controls.push([recordLevel(record)]);
			return;
		}
		void setSearch(
			(previous) => ({
				...previous,
				detail: [detailStackKey(trace), detailStackKey(recordLevel(record))],
			}),
			{ state: true, replace: true },
		);
	};

	const workspaceDefault = defaults.data;
	const exceptions = (practices.data ?? []).filter(
		(practice) =>
			practice.state === "STOPPED" ||
			!practice.sendingDecided ||
			(workspaceDefault !== undefined &&
				(practice.feedbackMode.effective !== workspaceDefault.defaultFeedbackMode ||
					(practice.feedbackMode.effective === "AUTOMATIC" &&
						practice.feedbackMode.workCopyInEffect !== workspaceDefault.workCopyEnabled))),
	);
	let practiceLinks: ReactNode;
	if (practices.isError) {
		practiceLinks = (
			<QueryErrorAlert
				title="We could not load practices"
				error={practices.error}
				pending={practices.isFetching}
				onRetry={() => {
					void practices.refetch();
				}}
			/>
		);
	} else if (practices.isPending) {
		practiceLinks = <Skeleton className="h-6 w-1/2" />;
	} else if (exceptions.length > 0) {
		practiceLinks = (
			<div className="space-y-2">
				<h3 className="text-sm font-medium">Practices that differ from the default</h3>
				<ul className="space-y-1 text-sm">
					{exceptions.map((practice) => (
						<li key={practice.id}>
							<InlineLink
								render={
									<Link
										to="/w/$workspaceSlug/practices/$practiceId/{-$practiceTab}"
										params={{ workspaceSlug, practiceId: practice.id, practiceTab: undefined }}
									/>
								}
							>
								{practice.currentVersion.name ?? practice.slug}
							</InlineLink>
							{" · "}
							{practiceSending(practice)}
						</li>
					))}
				</ul>
			</div>
		);
	}

	return (
		<>
			<MentoringFeedbackPage
				sending={panelState(sending, ({ deliveryStatus }) => ({
					status: "ready" as const,
					deliveryStatus,
				}))}
				defaults={panelState(defaults, (settings) => ({
					status: "ready" as const,
					settings,
					pending: updateDefaults.isPending,
					onChange: (body) => updateDefaults.mutate({ path, body }),
				}))}
				exceptions={practiceLinks}
				workLimits={<WorkDestinations kinds={kinds} />}
				reviewOnly={kinds.length > 0 && kinds.every(({ kind }) => kind === ITEM_KIND.document)}
				publicDelivery={showPublicDelivery}
				workCopyAvailable={canPost}
				commentSource={commentSource || "this work"}
				privateDelivery={canSendPrivate}
				deliveryBreakdown={
					readDelivery &&
					showPublicDelivery && (
						<DeliveryBreakdown
							workspaceSlug={workspaceSlug}
							range={search.range}
							feedbackScope={readScope(search)}
						/>
					)
				}
				history={
					readDelivery &&
					showPublicDelivery && (
						<FeedbackHistory
							workspaceSlug={workspaceSlug}
							search={search}
							kinds={commentKinds.map(({ kind }) => kind)}
						/>
					)
				}
				activity={
					readDelivery &&
					summary.isSuccess && (
						<MentoringActivity
							workspaceSlug={workspaceSlug}
							summary={summary.data}
							publicDelivery={showPublicDelivery}
							faults={faults}
						/>
					)
				}
				commentFrom={commentFrom}
				commentTo={commentTo}
				commentReason={
					commentReason === undefined
						? undefined
						: (summary.data?.openFailures.find(({ reason }) => reason === commentReason)
								?.description ?? "Delivery problem")
				}
				onClearCommentReason={() => {
					void setSearch((previous) => ({ ...previous, commentReason: undefined }));
				}}
				onClearCommentDates={() => {
					void setSearch((previous) => ({
						...previous,
						commentFrom: undefined,
						commentTo: undefined,
					}));
				}}
				pending={update.isPending}
				onSetSending={(deliveryStatus) => {
					if (sending.data !== undefined) {
						update.mutate({
							path,
							body: { deliveryStatus },
						});
					}
				}}
				deliveryAvailable={readDelivery}
				summary={panelState(summary, (data) => ({ status: "ready" as const, summary: data }))}
				connectionFailures={openConnectionFailures(workspaceSlug, faults)}
				comments={pagedListState(comments, (row) => row.id, paused)}
				failedOnly={failed === true || commentReason !== undefined}
				onChooseFailed={(show) => {
					void setSearch((previous) => ({
						...previous,
						failed: show ? true : undefined,
						commentReason: undefined,
						commentFrom: undefined,
						commentTo: undefined,
					}));
				}}
				commentsFor={(reason, count) => (
					<InlineLink
						render={
							<Link
								to="/w/$workspaceSlug/mentoring"
								params={path}
								search={(previous) => ({
									...previous,
									failed: true,
									commentReason: reason,
									commentFrom: undefined,
									commentTo: undefined,
								})}
								hash="comments-on-the-work"
							/>
						}
					>
						{formatNumber(count)} to check
					</InlineLink>
				)}
				repairFor={(reason) => {
					if (!reason.endsWith("/FAILED")) {
						return null;
					}
					return (
						<InlineLink
							render={<Link to="/w/$workspaceSlug/admin/integrations/scm" params={path} />}
						>
							Open {getProviderLabel(reason.split("/", 1)[0], "source")} connection
						</InlineLink>
					);
				}}
				rowTitle={(row) => (
					<InlineLink
						render={
							<Link
								to="/w/$workspaceSlug/admin/practices/reviews"
								params={path}
								search={{ detail: [`review:${row.reviewId}`] }}
							/>
						}
					>
						{row.item?.title ?? row.item?.label ?? "Source unavailable"}
					</InlineLink>
				)}
				rowStatus={(row) => <StatusBadge def={commentStatus(row.state)} />}
				rowActions={(row) => <CommentDetails workspaceSlug={workspaceSlug} row={row} />}
			/>
			{readDelivery && (
				<PracticeReviewDrawer
					workspaceSlug={workspaceSlug}
					stack={stack}
					onClose={controls.close}
					onOpenOverTrace={openOverTrace}
				/>
			)}
		</>
	);
}

function openConnectionFailures(workspaceSlug: string, faults: WorkspaceNotice[]) {
	return faults
		.filter(({ closedAt }) => closedAt === undefined)
		.map((fault) => ({
			id: connectionId(fault),
			title: connectionNoticeTitle(fault),
			openedAt: fault.openedAt,
			repair: (
				<InlineLink render={<Link to={connectionRoute(fault.tool)} params={{ workspaceSlug }} />}>
					Open {getProviderLabel(fault.tool)} connection
				</InlineLink>
			),
		}));
}

function connectionRoute(tool: string) {
	switch (tool) {
		case "SLACK": {
			return "/w/$workspaceSlug/admin/integrations/slack";
		}
		case "OUTLINE": {
			return "/w/$workspaceSlug/admin/integrations/outline";
		}
		case "GITHUB":
		case "GITLAB": {
			return "/w/$workspaceSlug/admin/integrations/scm";
		}
		default: {
			return "/w/$workspaceSlug/admin/integrations";
		}
	}
}

function WorkDestinations({ kinds }: { kinds: PracticeDefinitionOptions["itemTypes"] }) {
	if (kinds.length === 0) {
		return null;
	}
	return (
		<div className="space-y-2">
			<h3 id="feedback-destinations" className="text-sm font-medium">
				Where feedback can go
			</h3>
			<ul aria-labelledby="feedback-destinations" className="divide-y rounded-lg border text-sm">
				{kinds.map(({ kind, feedbackOnWork }) => {
					const Icon = itemKindIcon(kind);
					return (
						<li key={kind} className="flex items-start gap-2.5 px-3 py-1.5">
							<Icon aria-hidden className="mt-0.5 size-4 shrink-0 text-muted-foreground" />
							<span className="min-w-0 flex-1">{itemKindLabel(kind, 2)}</span>
							<span className="max-w-1/2 text-end text-muted-foreground">
								{workDestination(kind, feedbackOnWork)}
							</span>
						</li>
					);
				})}
			</ul>
		</div>
	);
}

function workDestination(kind: string, feedbackOnWork: boolean) {
	switch (kind) {
		case ITEM_KIND.board: {
			return "In the Figma plugin";
		}
		case ITEM_KIND.document: {
			return "Review results only";
		}
		default: {
			return feedbackOnWork ? "Privately and on the work if enabled" : "Privately";
		}
	}
}

function practiceSending(practice: Practice) {
	if (practice.state === "STOPPED") {
		return "Stopped";
	}
	if (!practice.sendingDecided) {
		return "Does not send yet";
	}
	switch (practice.feedbackMode.effective) {
		case "AUTOMATIC": {
			return practice.feedbackMode.workCopyInEffect
				? "Sends with a copy on the work"
				: "Sends without a copy on the work";
		}
		case "ON_REQUEST": {
			return "Only when asked";
		}
		case "OFF": {
			return "Does not send";
		}
	}
}
