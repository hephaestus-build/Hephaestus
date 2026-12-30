import { linkOptions } from "@tanstack/react-router";
import { tool } from "./tool";

export const installations = {
	id: "github-installations",
	tab: `${tool.name} installations`,
	mark: tool.mark,
	link: (chromeWorkspace?: string) =>
		linkOptions({ to: "/admin/github-installations", search: { chromeWorkspace } }),
} as const;

export const reportPrivacy = {
	"product-feedback": {
		section: "privacy",
		label: `Public ${tool.name} issues`,
		keywords: ["product feedback", "reports", "mention"],
	},
} as const;
