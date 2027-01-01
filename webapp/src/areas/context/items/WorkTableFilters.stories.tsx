import { expect, fn, screen } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow } from "@/stories/reflow";
import { StatefulPatch } from "@/stories/stateful";

import type { WorkSearch } from "./activity/activity-search";
import type { WorkTypeTool } from "./work-filters";
import { WorkTableFilters } from "./WorkTableFilters";

const status = (code: string, label: string, open = true) => ({ code, label, open });
const issues = (tool: string): WorkTypeTool["types"][number] => ({
	key: `${tool}.issue`,
	kind: "github.issue",
	name: { one: "issue", many: "issues" },
	statuses: [status("open", "Open"), status("closed", "Closed", false)],
});

const tools: WorkTypeTool[] = [
	{
		key: "GITHUB",
		name: "GitHub",
		types: [
			{
				key: "github.pull_request",
				kind: "github.pull_request",
				name: { one: "pull request", many: "pull requests" },
				statuses: [
					status("review", "Review requested"),
					status("changes", "Changes requested"),
					status("draft", "Draft"),
					status("merged", "Merged", false),
				],
			},
			issues("github"),
		],
	},
	{ key: "GITLAB", name: "GitLab", types: [issues("gitlab")] },
	{
		key: "SLACK",
		name: "Slack",
		types: [
			{
				key: "slack.thread",
				kind: "slack.thread",
				name: { one: "thread", many: "threads" },
				statuses: [],
			},
		],
	},
];

/**
 * What narrows the table of Work and nothing else of the page. Each filter stands only where the
 * work has the fact: a status needs one type, and a role needs a person and stored work.
 */
const meta = preview.meta({
	component: WorkTableFilters,
	args: { tools, search: {}, hasPerson: true, onChange: fn() },
	render: (args) => (
		<StatefulPatch<Partial<WorkSearch>> initial={args.search}>
			{(search, update) => (
				<div className="flex flex-wrap items-center gap-2">
					<WorkTableFilters
						{...args}
						search={search}
						onChange={(patch) => {
							update(patch);
							args.onChange(patch);
						}}
					/>
				</div>
			)}
		</StatefulPatch>
	),
});

/** Two tools have issues, so the list names the tool of each. */
export const EveryType = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.queryByRole("combobox", { name: "Status" })).toBeNull();
		const type = canvas.getByRole("combobox", { name: "Type" });
		await expect(type).toHaveTextContent("All types");
		await userEvent.click(type);
		await expect(await screen.findByRole("option", { name: "Issues (GitLab)" })).toBeVisible();
		await userEvent.click(screen.getByRole("option", { name: "Pull requests" }));
		await expect(args.onChange).toHaveBeenLastCalledWith(
			expect.objectContaining({ type: ["github.pull_request"], status: undefined }),
		);
		// One type has one list of statuses, so its filter comes with it.
		await expect(await canvas.findByRole("combobox", { name: "Status" })).toBeVisible();
	},
});

/** The drafts of a type: its status is in the words of its tool. */
export const Drafts = meta.story({
	args: { search: { type: ["github.pull_request"], status: ["draft"] } },
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByRole("combobox", { name: "Type" })).toHaveTextContent("Pull requests");
		await expect(canvas.getByRole("combobox", { name: "Status" })).toHaveTextContent("Draft");
		await userEvent.click(canvas.getByRole("button", { name: "Clear status" }));
		await expect(args.onChange).toHaveBeenLastCalledWith({ status: undefined });
	},
});

/** Threads have no status and no role, so their work has no filter of either. */
export const OneToolWithoutStatuses = meta.story({
	args: { search: { tool: ["slack"] } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("combobox")).toBeNull();
	},
});

/** On the work of everyone, a role needs a person. */
export const NobodyChosen = meta.story({
	args: { hasPerson: false },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("combobox", { name: "Role" })).toBeNull();
	},
});

/** Nobody is asked to review an issue. */
export const RolesOfIssues = meta.story({
	args: { search: { type: ["github.issue"], role: "assignee" } },
	play: async ({ args, canvas, userEvent }) => {
		const role = canvas.getByRole("combobox", { name: "Role" });
		await expect(role).toHaveTextContent("Assignee");
		await userEvent.click(role);
		await expect(screen.queryByRole("option", { name: "Reviewed" })).toBeNull();
		await userEvent.click(await screen.findByRole("option", { name: "Author" }));
		await expect(args.onChange).toHaveBeenLastCalledWith({ role: "author" });
	},
});

/** An address names choices that no tool of the reader has. Each stays and can go. */
export const UnknownChoices = meta.story({
	args: { search: { type: ["gitlab.epic"], status: ["waiting"], role: "reviewed" } },
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByRole("combobox", { name: "Type" })).toHaveTextContent("Unknown type");
		await expect(canvas.getByRole("combobox", { name: "Role" })).toHaveTextContent(
			"Role of another type",
		);
		await expect(canvas.getByRole("combobox", { name: "Status" })).toHaveTextContent(
			"Unknown status",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Clear status" }));
		await expect(args.onChange).toHaveBeenLastCalledWith({ status: undefined });
	},
});

export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: { search: { type: ["github.pull_request"], status: ["draft", "review"], role: "author" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});
