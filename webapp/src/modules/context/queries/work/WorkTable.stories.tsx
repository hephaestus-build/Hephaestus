import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";
import {
	groupOptions,
	issueGroups,
	personGroups,
	statusGroups,
	typeGroups,
	weekGroups,
} from "@/app/work-groups-example";
import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";

import { WorkTable } from "./WorkTable";

const onRetry = fn();
const meta = preview.meta({
	component: WorkTable,
	decorators: [withStandardPage],
	args: {
		groupBy: "type",
		options: groupOptions.slice(1, 2),
		state: { status: "ready", groups: typeGroups },
		itemLink: (id, type, ids) => (
			<a href={`#work-${id}`} data-type={type} data-order={ids.join(",")} />
		),
	},
});

/** One group for each type of work, in the order of the server and in the words of each tool. */
export const ByType = meta.story({
	play: async ({ canvas, userEvent }) => {
		const table = within(canvas.getByRole("table", { name: "Work" }));
		await expect(
			table.getAllByRole("columnheader").map((heading) => heading.textContent),
		).toStrictEqual(["Type", "In the period", "Activity", "Last activity"]);
		// One group to choose is no choice.
		await expect(canvas.queryByRole("navigation", { name: "Group by" })).toBeNull();
		await expect(table.getByRole("link", { name: "Pull requests 14" })).toHaveAttribute(
			"href",
			"#list:of=activity&type=github.pull_request",
		);
		await userEvent.click(table.getByRole("button", { name: "Pull requests, GitHub" }));
		await expect(
			table.getByRole("link", { name: "Show all Pull requests, GitHub" }),
		).toHaveAttribute("href", "#list:of=activity&type=github.pull_request");
		const rows = within(table.getByRole("list"));
		await expect(rows.getAllByRole("listitem")).toHaveLength(2);
	},
});

/** Two tools with the same word for a type: each row names its tool, for the eye and for a screen reader. */
export const SameWordInTwoTools = meta.story({
	args: { state: { status: "ready", groups: issueGroups } },
	play: async ({ canvas }) => {
		const table = within(canvas.getByRole("table", { name: "Work" }));
		await expect(table.getByRole("button", { name: "Issues, GitHub" })).toBeVisible();
		await expect(table.getByRole("button", { name: "Issues, GitLab" })).toBeVisible();
		await expect(table.getByText("GitHub")).toBeVisible();
		await expect(table.getByText("GitLab")).toBeVisible();
	},
});

/** The groups of one tool need no name of the tool. */
export const OneTool = meta.story({
	args: { state: { status: "ready", groups: issueGroups.slice(0, 1) } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Issues" })).toBeVisible();
		await expect(canvas.queryByText("GitHub")).toBeNull();
	},
});

/** The work of one type also groups by status, in the words of its tool. */
export const ByStatus = meta.story({
	args: {
		groupBy: "status",
		options: groupOptions,
		state: { status: "ready", groups: statusGroups },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Status", current: "page" })).toBeVisible();
		await expect(canvas.getByRole("columnheader", { name: "Status" })).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Review requested" })).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Pull requests 3" })).toHaveAttribute(
			"href",
			"#list:status=draft&type=github.pull_request",
		);
	},
});

/** The work of one type also groups by week. */
export const ByWeek = meta.story({
	args: {
		groupBy: "week",
		options: groupOptions,
		state: { status: "ready", groups: weekGroups },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Week", current: "page" })).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Type" })).toHaveAttribute("href", "?by=type");
		await expect(canvas.getByRole("button", { name: "Week of 21 December 2026" })).toBeVisible();
		await expect(canvas.queryByRole("columnheader", { name: "Activity" })).toBeNull();
	},
});

/** The work of everyone also groups by person. The name opens the person, and no order ranks them. */
export const ByPerson = meta.story({
	args: {
		groupBy: "person",
		options: groupOptions,
		state: { status: "ready", groups: personGroups },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Person", current: "page" })).toBeVisible();
		await expect(canvas.getByRole("columnheader", { name: "Person" })).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Grace Hopper" })).toHaveAttribute(
			"href",
			"#person-member.8",
		);
		await expect(canvas.getByRole("button", { name: "Grace Hopper" })).toBeVisible();
	},
});

/** The work as it is now, of no period. */
export const Now = meta.story({
	args: { state: { status: "ready", groups: typeGroups, current: true } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("columnheader", { name: "Now" })).toBeVisible();
	},
});

/** Two tools did not answer in full, there are more groups than the read gives, and a refresh failed. */
export const NotComplete = meta.story({
	args: {
		state: {
			status: "ready",
			groups: typeGroups,
			cut: true,
			incomplete: [{ tool: "GITHUB" }, { tool: "GITLAB", name: "code.example.org" }],
			refreshFailure: { error: new Error("Unavailable"), onRetry, pending: false },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not refresh work")).toBeVisible();
		await expect(canvas.getByText("Only the first groups are shown.")).toBeVisible();
		await expect(
			canvas.getByText(
				"GitHub and GitLab (code.example.org) did not answer in full, so some work can be missing.",
			),
		).toBeVisible();
		await expect(canvas.queryByText(/connection:/u)).toBeNull();
	},
});

/** The reader has one server of the tool, so its name is enough. */
export const OneToolNotComplete = meta.story({
	args: {
		state: { status: "ready", groups: typeGroups, incomplete: [{ tool: "GITLAB" }] },
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("GitLab did not answer in full, so some work can be missing."),
		).toBeVisible();
		await expect(canvas.queryByText(/connection:/u)).toBeNull();
	},
});

const filters = <button type="button">Any role</button>;
const action = <button type="button">Copy as text</button>;

export const StillImporting = meta.story({
	args: { state: { status: "ready", groups: [] }, importing: ["GitHub", "Slack"] },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("GitHub and Slack are still importing, so work can be missing."),
		).toBeVisible();
	},
});

/** The list has work already. The line over it says that more can come. */
export const StillImportingWithWork = meta.story({
	args: { importing: ["GitHub"] },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("GitHub is still importing, so work can be missing."),
		).toBeVisible();
		await expect(canvas.getByRole("table", { name: "Work" })).toBeVisible();
	},
});

/** The filters of the table and the action on its work stand above it. */
export const WithFiltersAndAction = meta.story({
	args: { options: groupOptions, filters, action },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Any role" })).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Copy as text" })).toBeVisible();
	},
});

export const Empty = meta.story({
	args: { filters, action, state: { status: "ready", groups: [] } },
	play: async ({ canvas }) => {
		// A filter can be why nothing is here, so they stay. There is nothing to act on.
		await expect(canvas.getByRole("button", { name: "Any role" })).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Copy as text" })).toBeNull();
	},
});

/** The filters stay under the reader's focus while the work of their choice loads. */
export const Loading = meta.story({
	args: { filters, action, state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Any role" })).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Copy as text" })).toBeNull();
	},
});

export const ErrorState = meta.story({
	name: "Error",
	args: { state: { status: "error", error: new Error("Unavailable"), onRetry, pending: false } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(onRetry).toHaveBeenCalledOnce();
	},
});

export const Phone = meta.story({
	args: { options: groupOptions },
	globals: { viewport: { value: "phone390" } },
	play: async ({ canvas }) => {
		const table = canvas.getByRole("table", { name: "Work" });
		await expect(table.parentElement?.scrollWidth).toBe(table.parentElement?.clientWidth);
		await expect(canvas.getByRole("navigation", { name: "Group by" })).toBeVisible();
		await expectNoPageOverflow();
	},
});
