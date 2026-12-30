import { linkOptions } from "@tanstack/react-router";
import { adapter } from "./integration";

export const installations = {
	id: "github-installations",
	tab: `${adapter.name} installations`,
	mark: adapter.mark,
	link: (chromeWorkspace?: string) =>
		linkOptions({ to: "/admin/github-installations", search: { chromeWorkspace } }),
} as const;

export const reportPrivacy = {
	"product-feedback": {
		section: "privacy",
		label: `Public ${adapter.name} issues`,
		keywords: ["product feedback", "reports", "mention"],
	},
} as const;
