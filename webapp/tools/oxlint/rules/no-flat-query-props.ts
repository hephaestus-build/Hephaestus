import { defineRule } from "@oxlint/plugins";
import { propertyName } from "../property.ts";

// Each entry covers one existing declaration. Its key starts below `src/components/`, or with `areas/` for a
// component in an area. Remove it with the prop. A second occurrence in
// the same file needs a fix even when a nested component already has a prop with that name.
const existing = new Map<string, readonly string[]>([
	["areas/practices/admin/catalog/CatalogGroupForm.tsx", ["isResetPending", "isKeepPending"]],
	["areas/practices/admin/catalog/CatalogPracticeForm.tsx", ["isResetPending", "isKeepPending"]],
	["areas/practices/admin/catalog/HephaestusVersionPanel.tsx", ["isResetPending", "isKeepPending"]],
	["areas/operations/admin/instance/OverviewStatCard.tsx", ["isError"]],
	["areas/operations/admin/instance/SilentModeStatusCard.tsx", ["isError"]],
	["areas/ai-models/admin/instance-llm/AdminLlmConnectionFormDialog.tsx", ["isProbing"]],
	["areas/ai-models/admin/instance-llm/AdminLlmConnectionsTable.tsx", ["isError"]],
	["areas/connections/admin/integrations/ProviderResourceRemovals.tsx", ["isReleasing"]],
	["areas/connections/admin/integrations/WorkspaceConnectionHealthBadge.tsx", ["isSyncing"]],
	["areas/connections/admin/integrations/WorkspaceGitLabDisconnect.tsx", ["isDisconnecting"]],
	["areas/connections/admin/integrations/WorkspaceRepositoriesSettings.tsx", ["isRemoving"]],
	[
		"areas/connections/admin/integrations/WorkspaceSlackChannelsSettings.tsx",
		["isError", "isError"],
	],
	["areas/connections/admin/integrations/WorkspaceSyncJobsTable.tsx", ["isError"]],
	["areas/connections/admin/integrations/WorkspaceSyncResourcesTable.tsx", ["isError"]],
	["areas/connections/admin/integrations/WorkspaceSyncStatusHeader.tsx", ["isCancelling"]],
	["areas/accounts/admin/login-providers/LoginProvidersTable.tsx", ["isError"]],
	["areas/reviews/admin/practice-reviews/ResultLevel.tsx", ["isMarking"]],
	["areas/reviews/admin/practice-reviews/ReviewActions.tsx", ["isCancelling"]],
	[
		"areas/practices/admin/practices/WorkspacePracticeReviewBatch.tsx",
		["isError", "isEstimating", "isUpdating", "isEstimating", "isUpdating", "isUpdating"],
	],
	[
		"areas/practices/admin/practices/WorkspacePracticeReviewSchedule.tsx",
		["isError", "isRunStatusError"],
	],
	["areas/workspaces/admin/settings/DeleteWorkspaceAlertDialog.tsx", ["isDeleting"]],
	["common/FacetMultiSelect.tsx", ["isError"]],
	["areas/reviews/practice-profile/ReviewsTable.tsx", ["isRequesting"]],
	["areas/accounts/settings/AiChoiceSection.tsx", ["isError"]],
	["areas/accounts/settings/LinkedAccountsSection.tsx", ["isError", "isUnlinking"]],
	["areas/accounts/settings/ResearchParticipationSection.tsx", ["isError"]],
	["areas/accounts/settings/SlackPreferencesSection.tsx", ["isError", "isUpdating"]],
	["areas/site/about/AboutPage.tsx", ["isError"]],
	["areas/site/about/AboutTeamSection.tsx", ["isContributorsLoading", "isContributorsError"]],
	["areas/site/about/ContributorSection.tsx", ["isError"]],
]);

const flatName = /^(?:is(?:[A-Z]\w*)?(?:Loading|Pending|Error|ing)|saving)$/u;

export const noFlatQueryProps = defineRule({
	meta: {
		type: "problem",
		docs: { description: "Pass a query as PanelState and use pending for a write." },
		messages: {
			flat: "Replace {{name}} with a PanelState for a query, or use pending for a write. See DESIGN.md, Component contract.",
			removed:
				"Remove the old {{name}} entry from no-flat-query-props. This file no longer declares it.",
		},
	},
	create(context) {
		const file = /(?:^|\/)src\/(?:components\/|(?=areas\/))(?<file>.+)$/u.exec(
			context.filename.replaceAll("\\", "/"),
		)?.groups?.file;
		if (
			file === undefined ||
			file.startsWith("ui/") ||
			file === "common/panel-state.ts" ||
			// An area's hooks and helpers are no more components than `src/hooks` and `src/lib` are.
			/^areas\/[^/]+\/(?:hooks|lib)\//u.test(file) ||
			/\.(?:test|stories)\.tsx?$/u.test(file)
		) {
			return {};
		}
		const remaining = [...(existing.get(file) ?? [])];
		return {
			TSPropertySignature(node) {
				if (node.typeAnnotation?.typeAnnotation.type !== "TSBooleanKeyword") {
					return;
				}
				const name = propertyName(node);
				if (name === undefined || !flatName.test(name)) {
					return;
				}
				const index = remaining.indexOf(name);
				if (index !== -1) {
					remaining.splice(index, 1);
					return;
				}
				context.report({ node: node.key, messageId: "flat", data: { name } });
			},
			"Program:exit"(node) {
				for (const name of remaining) {
					context.report({ node, messageId: "removed", data: { name } });
				}
			},
		};
	},
});
