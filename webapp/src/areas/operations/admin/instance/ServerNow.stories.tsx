import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";
import { expectNoPageOverflow } from "@/stories/reflow";
import { pilotOperations, busyOperations } from "@/stories/server-operations";
import { ServerNow } from "./ServerNow";

const meta = preview.meta({
	component: ServerNow,
	args: { state: { status: "ready", operations: pilotOperations } },
});
export const InProgress = meta.story({});
export const Busy = meta.story({
	args: { state: { status: "ready", operations: busyOperations } },
	play: async ({ canvas, userEvent }) => {
		const table = within(canvas.getByRole("table", { name: /reviews by workspace/iu }));
		await expect(table.getAllByRole("row")).toHaveLength(9);
		await userEvent.click(canvas.getByRole("button", { name: "Show all 40 workspaces" }));
		await expect(table.getAllByRole("row")).toHaveLength(41);
		await userEvent.click(canvas.getByRole("button", { name: "Show fewer workspaces" }));
	},
});
export const NoActivity = meta.story({ args: { workspaceId: 2 } });
export const NoModel = meta.story({
	args: { workspaceId: 3, state: { status: "ready", operations: busyOperations } },
});
export const Loading = meta.story({ args: { state: { status: "loading" } } });
export const Failed = meta.story({
	args: { state: { status: "error", error: { status: 503 }, onRetry: fn(), pending: false } },
});
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});
