import { Building2 } from "lucide-react";
import preview from "#.storybook/preview";

import { OverviewStatCard } from "./OverviewStatCard";

const meta = preview.meta({
	component: OverviewStatCard,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		label: "Workspaces",
		value: 12,
		hint: "9 active",
		icon: Building2,
		to: "/admin/workspaces",
	},
});

export const Default = meta.story();

export const Zero = meta.story({
	args: { value: 0, hint: "None created yet" },
});

export const Loading = meta.story({
	args: { isLoading: true },
});

export const Unavailable = meta.story({
	args: { isError: true },
});
