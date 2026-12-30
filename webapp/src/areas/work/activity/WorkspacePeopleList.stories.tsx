import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";
import { WorkspacePeopleList, workspaceLinks } from "./WorkspacePeopleTable";
import { AllFiveTools } from "./WorkspacePeopleTable.stories";

const { people, automation, tools, showPlaces } = AllFiveTools.composed.args.data;
const ready = { status: "ready", people, automation, tools, showPlaces } as const;
const retry = fn();
const meta = preview.meta({
	component: WorkspacePeopleList,
	parameters: { router: { initialUrl: "/w/atlas/work" } },
	args: { ...workspaceLinks, state: ready },
});

export const People = meta.story({
	play: async ({ canvas }) => {
		const table = within(canvas.getByRole("table", { name: "People" }));
		await expect(table.getByRole("link", { name: "Maya Chen" })).toHaveAttribute(
			"href",
			expect.stringContaining("person"),
		);
		await expect(canvas.queryByRole("searchbox")).toBeNull();
	},
});
export const Loading = meta.story({ args: { state: { status: "loading" } } });
export const Empty = meta.story({ args: { state: { ...ready, people: [], automation: [] } } });
export const Failed = meta.story({
	args: {
		state: {
			status: "error",
			error: new Error("Network unavailable"),
			pending: false,
			onRetry: retry,
		},
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(retry).toHaveBeenCalledOnce();
	},
});
export const Retrying = meta.story({
	args: {
		state: {
			status: "error",
			error: new Error("Network unavailable"),
			pending: true,
			onRetry: retry,
		},
	},
});
