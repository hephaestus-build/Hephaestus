import { expect, fn, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { memberAccount, membership } from "@/areas/organizations/membership/admin/members/fixtures";
import {
	workspaceMemberRows,
	assignableWorkspaceRoles,
} from "@/areas/organizations/membership/admin/members/workspace-members";
import { WorkspaceMemberAccess } from "@/areas/organizations/membership/admin/members/WorkspaceMemberAccess";
import { personLevel } from "@/integrations/levels/level-kinds";
import { InLevelStack } from "@/stories/level-stack";
import { settledDrawerPanel } from "@/stories/overlay";
import { atlas, emptyPerson, longDirectory, withDirectory } from "@/stories/people-examples";

import { PersonDrawer } from "./PersonDrawer";

const meta = preview.meta({
	component: PersonDrawer,
	tags: ["drawer-level"],
	decorators: [withDirectory],
	parameters: {
		docs: isolatedDocs,
		layout: "fullscreen",
		router: { initialUrl: "/w/atlas/people" },
	},
	args: {
		workspaceSlug: "atlas",
		person: atlas.people[0],
		structures: atlas.structures,
		path: { behind: [{ depth: 0, label: "People" }], onClose: fn() },
		nested: false,
	},
	render: (args) => (
		<InLevelStack path={args.path} entry={personLevel(args.person?.id ?? "unavailable")}>
			{(level) => <PersonDrawer {...args} {...level} />}
		</InLevelStack>
	),
});
export const Person = meta.story({
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByRole("link", { name: "Open as page" })).toHaveAttribute(
			"href",
			"/w/atlas/people/member-1",
		);
	},
});
const [ada] = workspaceMemberRows([
	membership(memberAccount("1", { displayName: "Ada Lindqvist" })),
]);
const controls = {
	assignableRoles: assignableWorkspaceRoles("ADMIN"),
	onRoleChange: fn(),
	onRemove: fn(),
};
export const Admin = meta.story({
	args: {
		access: <WorkspaceMemberAccess {...controls} member={ada} state={{ status: "ready" }} />,
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByRole("combobox", { name: "Role of Ada Lindqvist" })).toBeVisible();
		await expect(panel.getByRole("button", { name: "Actions for Ada Lindqvist" })).toBeVisible();
	},
});
export const AccessLoading = meta.story({
	args: { access: <WorkspaceMemberAccess {...controls} state={{ status: "loading" }} /> },
});

export const Empty = meta.story({ args: { person: emptyPerson, structures: [] } });
export const Loading = meta.story({ args: { person: undefined, state: { status: "loading" } } });
export const ErrorState = meta.story({
	name: "Error",
	args: {
		person: undefined,
		state: { status: "error", error: new Error("offline"), pending: false, onRetry: fn() },
	},
	play: async ({ args, userEvent }) => {
		const panel = within(await settledDrawerPanel());
		await userEvent.click(panel.getByRole("button", { name: "Retry" }));
		if (args.state?.status === "error") {
			await expect(args.state.onRetry).toHaveBeenCalledOnce();
		}
	},
});
export const Unavailable = meta.story({ args: { person: undefined } });
export const Phone = meta.story({ globals: { viewport: { value: "reflow" } } });
const long = longDirectory();
export const LongNamesPhone = meta.story({
	args: { person: long.people[0], structures: long.structures },
	globals: { viewport: { value: "reflow" } },
});
