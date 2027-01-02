import { fn } from "storybook/test";
import {
	WorkspaceAutomationAccountsSettings,
	type WorkspaceAutomationAccountsSettingsProps,
} from "@/areas/context/people/WorkspaceAutomationAccountsSettings";
import {
	WorkspaceHiddenPeopleSettings,
	type WorkspaceHiddenPeopleSettingsProps,
} from "@/areas/context/people/WorkspaceHiddenPeopleSettings";
import { memberAccount, membership } from "@/mocks/fixtures/members";
import {
	assignableWorkspaceRoles,
	workspaceMemberRows,
} from "@/modules/organizations/membership/workspace-members";
import { WorkspaceMemberAccess } from "@/modules/organizations/membership/WorkspaceMemberAccess";
import { exampleReference } from "@/stories/integrations/test-data";

const hiddenPeople = {
	state: {
		status: "ready",
		people: [
			{
				key: "github.account.11",
				accounts: [
					{
						key: "github.account.11",
						automated: false,
						reference: exampleReference({
							kind: "person",
							provider: "GITHUB",
							id: "11",
							nativeLabel: "ada",
							title: "Ada Lovelace",
						}),
					},
				],
			},
		],
		hasMore: false,
		isLoadingMore: false,
		onLoadMore: fn(),
	},
	restoring: undefined,
	onShowAgain: fn(),
} satisfies Omit<WorkspaceHiddenPeopleSettingsProps, "workspaceSlug">;

const automationAccounts = {
	state: {
		status: "ready",
		accounts: [],
		hasMore: false,
		isLoadingMore: false,
		onLoadMore: fn(),
	},
	restoring: undefined,
	onCountAsPerson: fn(),
} satisfies WorkspaceAutomationAccountsSettingsProps;

/** Hidden people with one person, for the examples of the workspace settings. */
export const hiddenPeopleExample = (
	<WorkspaceHiddenPeopleSettings workspaceSlug="ase" {...hiddenPeople} />
);

/** Automation accounts with none marked, for the examples of the workspace settings. */
export const automationAccountsExample = (
	<WorkspaceAutomationAccountsSettings {...automationAccounts} />
);

const [ada] = workspaceMemberRows([
	membership(memberAccount("1", { displayName: "Ada Lindqvist" })),
]);
const controls = {
	assignableRoles: assignableWorkspaceRoles("ADMIN"),
	onRoleChange: fn(),
	onRemove: fn(),
};

/** The role and the actions of a member, for the examples of a person. */
export const memberAccessExample = (
	<WorkspaceMemberAccess {...controls} member={ada} state={{ status: "ready" }} />
);

export const memberAccessLoadingExample = (
	<WorkspaceMemberAccess {...controls} state={{ status: "loading" }} />
);
