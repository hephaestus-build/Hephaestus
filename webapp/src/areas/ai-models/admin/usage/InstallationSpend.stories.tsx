import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { InstallationSpend } from "./InstallationSpend";

const meta = preview.meta({
	component: InstallationSpend,
	args: {
		isCurrentMonth: true,
		usage: {
			choice: "ADMIN",
			monthlyBudgetUsd: 25,
			confirmedCostUsd: 18,
			unmeasured: { calls: 1, upperBoundUsd: 0.6 },
			unknown: false,
		},
	},
});
export const ThisMonth = meta.story({});
export const PastMonth = meta.story({
	args: { isCurrentMonth: false },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("progressbar")).toBeNull();
	},
});
export const NotChosen = meta.story({
	args: {
		usage: {
			choice: "NOT_CHOSEN",
			confirmedCostUsd: 0,
			unmeasured: { calls: 0, upperBoundUsd: 0 },
			unknown: false,
		},
	},
});
export const Incomplete = meta.story({
	args: {
		usage: {
			choice: "ADMIN",
			confirmedCostUsd: 13,
			unmeasured: { calls: 0, upperBoundUsd: 0 },
			unknown: true,
		},
	},
});
