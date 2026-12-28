import { useInfiniteQuery, useQuery } from "@tanstack/react-query";
import { createFileRoute, Link } from "@tanstack/react-router";
import type { ReactNode } from "react";
import { z } from "zod";

import {
	getFeedbackSettingsOptions,
	getMentoringDeliverySummaryOptions,
	getPracticeSettingsOptions,
	listPracticesOptions,
	listMentoringCommentsInfiniteOptions,
} from "@/api/@tanstack/react-query.gen";
import type { Practice } from "@/api/types.gen";
import { MentoringFeedbackPage } from "@/areas/mentor/admin/mentoring/MentoringFeedbackPage";
import { useFeedbackSettingsMutation } from "@/areas/practices/hooks/use-feedback-settings";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";
import { useWorkspaceAccess } from "@/hooks/use-workspace-access";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { workspaceAdminHead } from "@/lib/page-title";
import { panelState } from "@/lib/panel-state";
import { useSearchState } from "@/lib/search-params";
import { pagedListState, usePausedNextPage } from "@/runtime/tanstack-query/infinite-list";
import { offsetPageParams } from "@/runtime/tanstack-query/list-pages";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";
import { commentStatus } from "./-comment-status";

import { CommentDetails } from "./-CommentDetails";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/mentoring/")({
	head: workspaceAdminHead(PAGE_LABELS["sent-feedback"]),
	validateSearch: z.object({ failed: z.literal(true).optional().catch(undefined) }),
	remountDeps: ({ params }) => params.workspaceSlug,
	component: FeedbackRoute,
});

function FeedbackRoute() {
	const { workspaceSlug } = Route.useParams();
	const { failed } = Route.useSearch();
	const { administrationWorkspaceSlug } = useWorkspaceAccess();
	const readDelivery = administrationWorkspaceSlug === undefined;
	const setSearch = useSearchState();
	const path = { workspaceSlug };
	const sendingOptions = getFeedbackSettingsOptions({ path });
	const sending = useQuery(sendingOptions);
	const defaults = useQuery(getPracticeSettingsOptions({ path }));
	const practices = useQuery(listPracticesOptions({ path }));
	const summaryOptions = getMentoringDeliverySummaryOptions({ path });
	const summary = useQuery({ ...summaryOptions, enabled: readDelivery });
	const commentsOptions = listMentoringCommentsInfiniteOptions({
		path,
		query: { failed: failed === true, size: 25 },
	});
	const comments = useInfiniteQuery({
		...commentsOptions,
		...offsetPageParams,
		enabled: readDelivery,
	});
	const paused = usePausedNextPage(commentsOptions.queryKey, comments.fetchStatus);
	useQueryReadRefusal(commentsOptions.queryKey, comments.isError, comments.error);
	useQueryReadRefusal(summaryOptions.queryKey, summary.isError, summary.error);
	const update = useFeedbackSettingsMutation(workspaceSlug);

	const workspaceDefault = defaults.data;
	const exceptions = (practices.data ?? []).filter(
		(practice) =>
			practice.state === "STOPPED" ||
			("sendingDecided" in practice && practice.sendingDecided === false) ||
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
							href={`/w/${encodeURIComponent(workspaceSlug)}/practices/${encodeURIComponent(practice.id)}`}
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
		<MentoringFeedbackPage
			sending={panelState(sending, ({ deliveryStatus }) => ({
				status: "ready" as const,
				deliveryStatus,
			}))}
			defaults={panelState(defaults, (settings) => ({
				status: "ready" as const,
				settings,
				editDefault: (
					<InlineLink
						render={
							<Link
								to="/w/$workspaceSlug/admin/practices/review"
								params={path}
								search={{ section: "feedback-mode" }}
							/>
						}
					>
						Change the workspace default
					</InlineLink>
				),
			}))}
			exceptions={practiceLinks}
			pending={update.isPending}
			onSetSending={(deliveryStatus) => {
				if (sending.data !== undefined) {
					update.mutate({
						path,
						body: { deliveryStatus },
					});
				}
			}}
			summary={
				readDelivery
					? panelState(summary, (data) => ({ status: "ready" as const, summary: data }))
					: {
							status: "error",
							error: { status: 403 },
							pending: false,
							onRetry: () => undefined,
						}
			}
			comments={
				readDelivery
					? pagedListState(comments, (row) => row.id, paused)
					: {
							status: "error",
							error: { status: 403 },
							pending: false,
							onRetry: () => undefined,
						}
			}
			failedOnly={failed === true}
			onChooseFailed={(show) => {
				void setSearch(() => ({ failed: show ? true : undefined }));
			}}
			repairFor={(reason) =>
				reason.endsWith("/UNCONFIRMED") ? (
					<span className="text-sm text-muted-foreground">
						Check delivery on the comments below.
					</span>
				) : (
					<InlineLink render={<Link to="/w/$workspaceSlug/admin/integrations/scm" params={path} />}>
						Open integrations
					</InlineLink>
				)
			}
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
	);
}

function practiceSending(practice: Practice) {
	if (practice.state === "STOPPED") {
		return "Stopped";
	}
	if ("sendingDecided" in practice && practice.sendingDecided === false) {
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
