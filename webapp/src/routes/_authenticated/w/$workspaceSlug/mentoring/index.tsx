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
import type { Practice } from "@/api/types.gen";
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
import { itemKindLabel, itemKindNoun, ITEM_KIND } from "@/lib/item-kinds";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { workspaceAdminHead } from "@/lib/page-title";
import { panelState } from "@/lib/panel-state";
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
import { MentoringActivity } from "./-MentoringActivity";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/mentoring/")({
	head: workspaceAdminHead(PAGE_LABELS["sent-feedback"]),
	validateSearch: z.intersection(
		feedbackSearchSchema,
		practiceReviewsSearchSchema.extend({
			failed: z.literal(true).optional().catch(undefined),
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
	const { failed, commentFrom, commentTo } = search;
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
	const privatePlaces = kinds.filter(
		(kind) => !kind.feedbackOnWork && kind.kind !== ITEM_KIND.document,
	);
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
			postedFrom: commentFrom === undefined ? undefined : new Date(commentFrom),
			postedTo: commentTo === undefined ? undefined : new Date(commentTo),
			size: 25,
		},
		querySerializer: (query) => {
			const params = new URLSearchParams();
			for (const [name, value] of Object.entries(query)) {
				if (value instanceof Date) {
					params.set(name, toUtcDayParam(value));
				} else if (typeof value === "number" || typeof value === "boolean") {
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
			<ul className="space-y-2 text-sm">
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
				workLimits={
					<>
						{privatePlaces.map(({ kind }) => (
							<p key={kind} className="text-sm text-muted-foreground">
								{kind === ITEM_KIND.board
									? "Open feedback for boards in the Figma plugin."
									: `Hephaestus sends feedback privately for ${itemKindNoun(kind, 2)}.`}
							</p>
						))}
						{kinds.some((kind) => kind.kind === ITEM_KIND.document) && (
							<p className="text-sm text-muted-foreground">
								{itemKindLabel(ITEM_KIND.document, 2)} get review results. Hephaestus sends no
								feedback for them.
							</p>
						)}
					</>
				}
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
						/>
					)
				}
				commentFrom={commentFrom}
				commentTo={commentTo}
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
				comments={pagedListState(comments, (row) => row.id, paused)}
				failedOnly={failed === true}
				onChooseFailed={(show) => {
					void setSearch((previous) => ({
						...previous,
						failed: show ? true : undefined,
						commentFrom: undefined,
						commentTo: undefined,
					}));
				}}
				repairFor={(reason) => {
					if (reason.endsWith("/UNCONFIRMED")) {
						return (
							<span className="text-sm text-muted-foreground">
								Check delivery from the comment details.
							</span>
						);
					}
					if (reason.endsWith("/REMOVAL_FAILED")) {
						return (
							<span className="text-sm text-muted-foreground">
								Retry removal from the comment details.
							</span>
						);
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
