import { useState, type ComponentProps } from "react";
import { expect, fn, within, screen, waitFor } from "storybook/test";
import preview from "#.storybook/preview";
import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";
import { pilotWorkspaces, serverHealth } from "@/stories/server-fixtures";
import {
	busyBudgets,
	pilotBudgets,
	pilotOperations,
	busyOperations,
	busyWorkspaces,
} from "@/stories/server-operations";
import { WorkspaceDirectory } from "./WorkspaceDirectory";

function DirectoryStory(args: ComponentProps<typeof WorkspaceDirectory>) {
	const [filters, setFilters] = useState(args.filters);
	return <WorkspaceDirectory {...args} filters={filters} onChange={setFilters} />;
}
const meta = preview.meta({
	component: WorkspaceDirectory,
	decorators: [withStandardPage],
	parameters: { layout: "fullscreen" },
	tags: ["page"],
	args: {
		data: pilotWorkspaces,
		operations: pilotOperations,
		healthData: serverHealth,
		sharedBudgets: pilotBudgets,
		state: { status: "ready" },
		filters: {},
		onChange: fn(),
	},
	render: (args) => <DirectoryStory {...args} />,
});
export const FiveWorkspaces = meta.story({
	play: async ({ canvas }) => {
		const rows = within(canvas.getByRole("table", { name: "Workspaces" })).getAllByRole(
			"rowheader",
		);
		await expect(rows).toHaveLength(5);
		await expect(rows[0]).toHaveTextContent("Orbit Labs");
		await expect(canvas.queryByText(/failed in 6 hours/u)).toBeNull();
	},
});
export const RefusedConnection = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Needs attention" }));
		const refused = await screen.findByRole("option", { name: "Refused connection (1)" });
		await expect(screen.queryByRole("option", { name: /Shared limit reached/u })).toBeNull();
		await userEvent.click(refused);
		await waitFor(async () => expect(canvas.getAllByRole("rowheader")).toHaveLength(1));
		await expect(canvas.getByText("Orbit Labs")).toBeVisible();
	},
});
export const FortyWorkspaces = meta.story({
	args: { data: busyWorkspaces, operations: busyOperations, sharedBudgets: busyBudgets },
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("rowheader")).toHaveLength(40);
		await expect(canvas.getByText("Budget used up")).toBeVisible();
	},
});
export const FailedReviews = meta.story({
	args: { ...FortyWorkspaces.input.args, filters: { reviews: "failed" } },
	play: async ({ canvas }) => {
		const failures = canvas.getAllByText(/failed in 6 hours/u);
		await expect(
			failures.reduce((n, cell) => n + Number.parseInt(cell.textContent, 10), 0),
		).toEqual(39);
	},
});
export const Empty = meta.story({ args: { data: [] } });
export const Loading = meta.story({ args: { state: { status: "loading" }, data: undefined } });
export const Failed = meta.story({
	args: {
		state: { status: "error", error: { status: 503 }, onRetry: fn(), pending: false },
		data: undefined,
	},
});
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: expectNoPageOverflow,
});
export const Night = meta.story({ globals: { theme: "dark" } });
