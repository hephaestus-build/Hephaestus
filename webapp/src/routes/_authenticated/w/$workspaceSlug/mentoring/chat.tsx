import { useQuery } from "@tanstack/react-query";
import { createFileRoute, Link } from "@tanstack/react-router";

import {
	getIntegrationCatalogOptions,
	getRepositoriesToMonitorOptions,
	listModelAssignmentsOptions,
	listOutlineCollectionsOptions,
	listSlackChannelsOptions,
} from "@/api/@tanstack/react-query.gen";
import type { ModelAssignment } from "@/api/types.gen";
import { MentoringChatPage } from "@/areas/mentor/admin/mentoring/MentoringChatPage";
import { ChatUsage } from "./-ChatUsage";

import { InlineLink } from "@/components/ui/inline-link";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { formatNumber } from "@/lib/numbers";
import { workspaceAdminHead } from "@/lib/page-title";
import { combinePanelStates, panelState, queryLoadState } from "@/lib/panel-state";
import { getProviderTerms, toScmProviderType } from "@/lib/provider/provider-terms";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/mentoring/chat")({
	head: workspaceAdminHead(PAGE_LABELS["mentoring-chat"]),
	component: ChatRoute,
});

function whoCanAsk(assignments: readonly ModelAssignment[]) {
	const tiers = new Set(
		assignments
			.filter(
				(assignment) =>
					assignment.purpose === "CONVERSATION" && assignment.enabled && assignment.ready,
			)
			.flatMap((assignment) => assignment.servedTiers),
	);
	if (tiers.has("IN_HOUSE") && tiers.has("CLOUD")) {
		return "People who chose in-house or cloud AI";
	}
	if (tiers.has("IN_HOUSE")) {
		return "People who chose in-house AI";
	}
	if (tiers.has("CLOUD")) {
		return "People who chose cloud AI";
	}
	return "Nobody yet. There is no model ready for chat.";
}

function sourceCount(connected: boolean, count: number, singular: string, plural: string) {
	return connected ? `${formatNumber(count)} ${count === 1 ? singular : plural}` : undefined;
}

function scmSourceCount(provider: string, count: number) {
	const terms = getProviderTerms(toScmProviderType(provider));
	const unit = count === 1 ? terms.repository : terms.repositories;
	return `${formatNumber(count)} ${terms.displayName} ${unit.toLowerCase()}`;
}

function ChatRoute() {
	const path = Route.useParams();
	const models = useQuery(listModelAssignmentsOptions({ path }));
	const catalog = useQuery(getIntegrationCatalogOptions({ path }));
	const slack = catalog.data?.find((entry) => entry.kind === "SLACK");
	const outline = catalog.data?.find((entry) => entry.kind === "OUTLINE");
	const scm = catalog.data?.find(
		(entry) =>
			(entry.kind === "GITHUB" || entry.kind === "GITLAB") && entry.connectionState === "ACTIVE",
	);
	const slackConnected =
		slack?.connectionState === "ACTIVE" && slack.noActionReason !== "NOT_ENABLED";
	const hasSlack = slackConnected && slack.credentialsStored && slack.problem === undefined;
	const refusedSlack =
		slack?.problem?.type === "CREDENTIAL_REFUSED" || slack?.problem?.type === "PROVIDER_REFUSED";
	const withoutSlack = refusedSlack ? "In the app. Slack refused the connection." : "In the app";
	const hasOutline =
		outline?.connectionState === "ACTIVE" && outline.noActionReason !== "NOT_ENABLED";
	const repos = useQuery({
		...getRepositoriesToMonitorOptions({ path }),
		enabled: scm !== undefined,
	});
	const channels = useQuery({ ...listSlackChannelsOptions({ path }), enabled: hasSlack });
	const collections = useQuery({ ...listOutlineCollectionsOptions({ path }), enabled: hasOutline });
	const sources = combinePanelStates([
		queryLoadState(catalog),
		...(scm !== undefined ? [queryLoadState(repos)] : []),
		...(hasSlack ? [queryLoadState(channels)] : []),
		...(hasOutline ? [queryLoadState(collections)] : []),
	]);
	const repositoryCount = scm !== undefined ? (repos.data?.length ?? 0) : 0;
	const channelCount = hasSlack
		? (channels.data?.filter((channel) => channel.consentState === "ACTIVE").length ?? 0)
		: 0;
	const collectionCount = hasOutline
		? (collections.data?.filter((collection) => collection.state === "ENABLED").length ?? 0)
		: 0;
	const pausedCollections = hasOutline
		? (collections.data?.filter((collection) => collection.state === "PAUSED").length ?? 0)
		: 0;
	const sourceCounts = [
		scm === undefined ? undefined : scmSourceCount(scm.kind, repositoryCount),
		sourceCount(hasSlack, channelCount, "channel", "channels"),
		sourceCount(hasOutline, collectionCount, "collection", "collections"),
	]
		.filter((source) => source !== undefined)
		.join(", ");

	return (
		<MentoringChatPage
			usage={<ChatUsage workspaceSlug={path.workspaceSlug} />}
			access={{
				state: panelState(models, (assignments) => ({
					status: "ready" as const,
					value: whoCanAsk(assignments),
				})),
				link: (
					<InlineLink render={<Link to="/w/$workspaceSlug/admin/models" params={path} />}>
						AI models
					</InlineLink>
				),
			}}
			where={{
				state: panelState(catalog, () => ({
					status: "ready" as const,
					value: hasSlack ? "In the app and in Slack messages" : withoutSlack,
				})),
				link: slackConnected && (
					<InlineLink
						render={<Link to="/w/$workspaceSlug/admin/integrations/slack" params={path} />}
					>
						Slack integration
					</InlineLink>
				),
			}}
			sources={{
				state:
					sources.status === "ready"
						? {
								status: "ready",
								value: (
									<>
										{sourceCounts.length === 0
											? "No connected sources available to chat"
											: sourceCounts}
										{pausedCollections > 0 && ` · ${formatNumber(pausedCollections)} paused`}
										{collectionCount > 0 && (
											<span className="block">
												Members can receive content from mirrored collections they cannot open in
												Outline.
											</span>
										)}
									</>
								),
							}
						: sources,
				link: (
					<InlineLink render={<Link to="/w/$workspaceSlug/admin/integrations" params={path} />}>
						Integrations
					</InlineLink>
				),
			}}
		/>
	);
}
