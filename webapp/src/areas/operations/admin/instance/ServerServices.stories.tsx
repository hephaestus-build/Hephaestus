import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { pilotOperations, busyOperations } from "@/stories/server-operations";
import { ServerServices } from "./ServerServices";

const meta = preview.meta({ component: ServerServices, args: { operations: pilotOperations } });
export const InUse = meta.story({});
export const PoolQueue = meta.story({
	args: { operations: busyOperations },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("table", { name: "Model calls now" })).toBeVisible();
	},
});
export const NoMeasurements = meta.story({
	args: {
		operations: {
			asOf: pilotOperations.asOf,
			workspaces: [],
			days: [],
			stages: [],
			pools: [],
			models: [],
			inboxes: [],
		},
	},
});
