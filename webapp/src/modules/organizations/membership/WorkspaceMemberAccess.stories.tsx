import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { memberAccount, membership, ownerMember } from "@/mocks/fixtures/members";
import { assignableWorkspaceRoles, workspaceMemberRows } from "./workspace-members";
import { WorkspaceMemberAccess } from "./WorkspaceMemberAccess";

const ada = membership(memberAccount("1", { displayName: "Ada Lindqvist" }));
const [member, owner, unknownRole] = workspaceMemberRows([
	ada,
	ownerMember,
	{ ...ada, role: "AUDITOR" },
]);

const meta = preview.meta({
	component: WorkspaceMemberAccess,
	args: {
		assignableRoles: assignableWorkspaceRoles("ADMIN"),
		onRoleChange: fn(),
		onRemove: fn(),
		state: { status: "ready" },
	},
});

export const Member = meta.story({ args: { member } });
export const ReadOnlyOwner = meta.story({
	args: { member: owner },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Owner")).toBeVisible();
		await expect(canvas.queryByRole("combobox")).not.toBeInTheDocument();
		await expect(canvas.queryByRole("button")).not.toBeInTheDocument();
	},
});
/** A newer server can name a role that this app does not know. Nobody can change it here. */
export const UnknownRole = meta.story({
	args: { member: unknownRole },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Other role")).toBeVisible();
		await expect(canvas.queryByRole("combobox")).not.toBeInTheDocument();
		await expect(canvas.queryByRole("button")).not.toBeInTheDocument();
	},
});
export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent("Loading workspace access…");
	},
});

const retryAccess = fn();
export const ErrorState = meta.story({
	name: "Error",
	args: {
		state: { status: "error", error: new Error("offline"), pending: false, onRetry: retryAccess },
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(retryAccess).toHaveBeenCalledOnce();
	},
});
