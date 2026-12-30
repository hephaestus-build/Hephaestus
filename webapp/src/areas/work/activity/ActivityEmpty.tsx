import { HistoryIcon, UsersIcon } from "lucide-react";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { LevelNotAvailable } from "@/integrations/levels/LevelStates";

/** A missing match differs from a match whose identity the route cannot resolve. */
export type ActivityAbsence = boolean | "unavailable";

/** A history or people list may still receive work from the current sync. */
export function ActivityEmpty({
	syncing = false,
	peopleTitle,
	absent,
}: {
	syncing?: boolean;
	peopleTitle?: string;
	absent?: ActivityAbsence;
}) {
	if (absent === "unavailable") {
		return <LevelNotAvailable what="person" />;
	}
	const Icon = peopleTitle === undefined ? HistoryIcon : UsersIcon;
	return (
		<EmptyState
			icon={<Icon />}
			title={peopleTitle ?? "No activity in this period"}
			description={syncing && "A sync is still running, so more work may appear here."}
		/>
	);
}
