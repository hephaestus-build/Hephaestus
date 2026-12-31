import { expect, fn, screen } from "storybook/test";
import preview from "#.storybook/preview";

import { StatefulPatch } from "@/stories/stateful";

import type { WorkTypeTool } from "./work-filters";
import { WorkRoleFilter, type WorkRoleFilterProps } from "./WorkRoleFilter";

const tools: WorkTypeTool[] = [
	{
		key: "GITHUB",
		name: "GitHub",
		types: [
			{
				key: "github.pull_request",
				kind: "scm.pull_request",
				name: { one: "pull request", many: "pull requests" },
				statuses: [{ code: "review", label: "Review requested", open: true }],
			},
			{
				key: "github.issue",
				kind: "scm.issue",
				name: { one: "issue", many: "issues" },
				statuses: [{ code: "open", label: "Open", open: true }],
			},
		],
	},
	{
		key: "SLACK",
		name: "Slack",
		types: [
			{
				key: "slack.thread",
				kind: "chat.thread",
				name: { one: "thread", many: "threads" },
				statuses: [],
			},
		],
	},
];

/** The role of a person in the work of the table. It stands at the table, because it narrows nothing else. */
const meta = preview.meta({
	component: WorkRoleFilter,
	args: { tools, search: {}, onChange: fn() },
	render: (args) => (
		<StatefulPatch<WorkRoleFilterProps["search"]> initial={args.search}>
			{(search, update) => (
				<WorkRoleFilter
					{...args}
					search={search}
					onChange={(role) => {
						update({ role });
						args.onChange(role);
					}}
				/>
			)}
		</StatefulPatch>
	),
});

export const AnyRole = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const role = canvas.getByRole("combobox", { name: "Role" });
		await expect(role).toHaveTextContent("Any role");
		await userEvent.click(role);
		await userEvent.click(await screen.findByRole("option", { name: "Review requested" }));
		await expect(args.onChange).toHaveBeenLastCalledWith("reviewer");
		await expect(role).toHaveTextContent("Review requested");
	},
});

/** Nobody is asked to review an issue. */
export const Issues = meta.story({
	args: { search: { type: ["github.issue"], role: "assignee" } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Role" }));
		await expect(await screen.findByRole("option", { name: "Assignee" })).toBeVisible();
		await expect(screen.queryByRole("option", { name: "Reviewed" })).toBeNull();
	},
});

/** An address names a role that its type does not have. It stays and can go. */
export const RoleOfAnotherType = meta.story({
	args: { search: { type: ["github.issue"], role: "reviewed" } },
	play: async ({ args, canvas, userEvent }) => {
		const role = canvas.getByRole("combobox", { name: "Role" });
		await expect(role).toHaveTextContent("Role of another type");
		await userEvent.click(role);
		await userEvent.click(await screen.findByRole("option", { name: "Any role" }));
		await expect(args.onChange).toHaveBeenLastCalledWith(undefined);
	},
});

/** Threads have no roles, so nothing appears. */
export const NoRoles = meta.story({
	args: { search: { tool: ["slack"] } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("combobox")).toBeNull();
	},
});
