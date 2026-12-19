import { defineRule } from "@oxlint/plugins";
import { propertyName } from "../property.ts";

// Each entry covers one existing declaration. Its key starts below `src/components/`, or with `areas/` for a
// component in an area. Remove it with the prop. A second occurrence in
// the same file needs a fix even when a nested component already has a prop with that name.
const existing = new Map<string, readonly string[]>([
	["admin/catalog/CatalogGroupForm.tsx", ["isResetPending", "isKeepPending"]],
	["admin/catalog/CatalogPracticeForm.tsx", ["isResetPending", "isKeepPending"]],
	["admin/catalog/HephaestusVersionPanel.tsx", ["isResetPending", "isKeepPending"]],
	["admin/instance/OverviewStatCard.tsx", ["isError"]],
	["admin/instance/SilentModeStatusCard.tsx", ["isError"]],
	["admin/instance-llm/AdminLlmConnectionFormDialog.tsx", ["isProbing"]],
	["admin/instance-llm/AdminLlmConnectionsTable.tsx", ["isError"]],
	["admin/integrations/ProviderResourceRepairs.tsx", ["isReleasing"]],
	["admin/integrations/WorkspaceConnectionHealthBadge.tsx", ["isSyncing"]],
	["admin/integrations/WorkspaceGitLabDisconnect.tsx", ["isDisconnecting"]],
	["admin/integrations/WorkspaceRepositoriesSettings.tsx", ["isRemoving"]],
	["admin/integrations/WorkspaceSlackChannelsSettings.tsx", ["isError", "isError"]],
	["admin/integrations/WorkspaceSyncJobsTable.tsx", ["isError"]],
	["admin/integrations/WorkspaceSyncResourcesTable.tsx", ["isError"]],
	["admin/integrations/WorkspaceSyncStatusHeader.tsx", ["isCancelling"]],
	["admin/login-providers/LoginProvidersTable.tsx", ["isError"]],
	["admin/practice-reviews/ResultLevel.tsx", ["isMarking"]],
	["admin/practice-reviews/ReviewActions.tsx", ["isCancelling"]],
	[
		"admin/practices/WorkspacePracticeReviewBatch.tsx",
		["isError", "isEstimating", "isUpdating", "isEstimating", "isUpdating", "isUpdating"],
	],
	["admin/practices/WorkspacePracticeReviewSchedule.tsx", ["isError", "isRunStatusError"]],
	["admin/settings/DeleteWorkspaceAlertDialog.tsx", ["isDeleting"]],
	["common/FacetMultiSelect.tsx", ["isError"]],
	["practice-profile/ReviewsTable.tsx", ["isRequesting"]],
	["settings/AiChoiceSection.tsx", ["isError"]],
	["settings/LinkedAccountsSection.tsx", ["isError", "isUnlinking"]],
	["settings/ResearchParticipationSection.tsx", ["isError"]],
	["settings/SlackPreferencesSection.tsx", ["isError", "isUpdating"]],
	["site/about/AboutPage.tsx", ["isError"]],
	["site/about/AboutTeamSection.tsx", ["isContributorsLoading", "isContributorsError"]],
	["site/about/ContributorSection.tsx", ["isError"]],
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
