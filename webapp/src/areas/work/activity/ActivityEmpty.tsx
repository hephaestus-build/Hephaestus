import { HistoryIcon, PeopleIcon } from "@primer/octicons-react";
import { GitLabClockIcon, GitLabUsersIcon } from "@/components/icons/gitlab-icons";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { projectActivityLabel, type ProviderType } from "@/lib/provider/provider-terms";

import { providerIcon } from "./activity-tones";

const activityIcon = providerIcon(HistoryIcon, GitLabClockIcon);
const peopleIcon = providerIcon(PeopleIcon, GitLabUsersIcon);

/** A history or people list may still receive work from the current sync. */
export function ActivityEmpty({
	providerType,
	syncing = false,
	peopleTitle,
}: {
	providerType: ProviderType;
	syncing?: boolean;
	peopleTitle?: string;
}) {
	const Icon = peopleTitle === undefined ? activityIcon(providerType) : peopleIcon(providerType);
	return (
		<EmptyState
			icon={<Icon />}
			title={peopleTitle ?? `No ${projectActivityLabel(providerType).toLowerCase()} in this range`}
			description={syncing && "A sync is still running, so more work may appear here."}
		/>
	);
}
