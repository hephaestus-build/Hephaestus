import type { WorkSource } from "@/api/types.gen";

import { getProviderLabel } from "@/lib/provider/provider-labels";

export function workSourceSetup(source?: WorkSource): {
	status: "to-do" | "done" | "in-progress";
	summary: string;
} {
	if (source === undefined) {
		return { status: "to-do", summary: "Connect a source of work in Integrations." };
	}
	const name = getProviderLabel(source.provider, "the integration");
	if (!source.active || !source.usable) {
		return { status: "to-do", summary: `Reconnect ${name} to resume syncing work.` };
	}
	if (source.failed) {
		return { status: "to-do", summary: `Check the sync error in ${name} settings.` };
	}
	if (source.ready) {
		return {
			status: "done",
			summary: `${getProviderLabel(source.provider, "This source")} is ready for reviews.`,
		};
	}
	if (source.selected) {
		return {
			status: "in-progress",
			summary: `Syncing work from ${name} for the first time.`,
		};
	}
	switch (source.provider) {
		case "OUTLINE": {
			return { status: "to-do", summary: "Select a collection to sync from Outline." };
		}
		case "SLACK": {
			return { status: "to-do", summary: "Choose a channel to monitor in Slack." };
		}
		case "GITHUB":
		case "GITLAB": {
			return {
				status: "to-do",
				summary:
					"Add a repository, or include one in Review scope, so that Hephaestus has work to review.",
			};
		}
		default: {
			return { status: "to-do", summary: "Choose work to review in Integrations." };
		}
	}
}
