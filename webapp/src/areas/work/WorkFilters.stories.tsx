import { expect, fn, screen } from "storybook/test";
import preview from "#.storybook/preview";

import { FacetMultiSelect } from "@/components/patterns/results/FacetMultiSelect";
import { expectNoPageOverflow } from "@/stories/reflow";
import { StatefulPatch } from "@/stories/stateful";

import type { WorkSearch } from "./activity/activity-search";
import type { WorkTypeTool } from "./work-filters";
import { WorkFilters } from "./WorkFilters";

const status = (code: string, label: string, open = true) => ({ code, label, open });
const issues = (tool: string): WorkTypeTool["types"][number] => ({
	key: `${tool}.issue`,
	kind: "scm.issue",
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
				kind: "scm.pull_request",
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
				kind: "chat.thread",
				name: { one: "thread", many: "threads" },
				statuses: [],
			},
		],
	},
];

/**
 * What narrows the work of the chosen tools. Each filter stands only where the work has the fact:
 * a status needs one type, and a role needs a person and stored work.
 */
const meta = preview.meta({
	component: WorkFilters,
	args: { tools, search: {}, hasPerson: true, onChange: fn() },
	argTypes: { children: { control: false }, person: { control: false } },
	render: (args) => (
		<StatefulPatch<Partial<WorkSearch>> initial={args.search}>
			{(search, update) => (
				<div className="flex flex-wrap items-center gap-2">
					<WorkFilters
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

/** The drafts of the reader: a type, a status in the words of its tool, and a role. */
export const OwnDrafts = meta.story({
	args: { search: { type: ["github.pull_request"], status: ["draft"] } },
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByRole("combobox", { name: "Type" })).toHaveTextContent("Pull requests");
		await expect(canvas.getByRole("combobox", { name: "Status" })).toHaveTextContent("Draft");
		const role = canvas.getByRole("combobox", { name: "Role" });
		await expect(role).toHaveTextContent("Any role");
		await userEvent.click(role);
		await userEvent.click(await screen.findByRole("option", { name: "Author" }));
		await expect(args.onChange).toHaveBeenLastCalledWith({ role: "author" });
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

/** The filters of the one chosen tool stand between those of the type and the person, in the words of the tool. */
export const OfOneTool = meta.story({
	args: {
		search: { tool: ["github"], type: ["github.pull_request"] },
		children: (
			<FacetMultiSelect
				title="Repository"
				size="sm"
				options={[{ value: "19", label: "web", description: "atlas/web" }]}
				selected={["19", "20"]}
				onChange={fn()}
				unknownLabel="Unknown repository"
			/>
		),
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getAllByRole("combobox").map((filter) => filter.getAttribute("aria-label")),
		).toStrictEqual(["Type", "Status", "Repository", "Role"]);
		// A repository that the reader cannot open stays, so they can remove it.
		await expect(canvas.getByRole("combobox", { name: "Repository" })).toHaveTextContent(
			"Unknown repository",
		);
	},
});

/** An address names choices that no tool of the reader has. Each stays and can go. */
export const UnknownChoices = meta.story({
	args: { search: { type: ["gitlab.epic"], status: ["waiting"], role: "reviewed" } },
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByRole("combobox", { name: "Type" })).toHaveTextContent("Unknown type");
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
