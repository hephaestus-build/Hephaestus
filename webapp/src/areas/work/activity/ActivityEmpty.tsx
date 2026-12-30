import { HistoryIcon, UsersIcon } from "lucide-react";
import { EmptyState } from "@/components/patterns/status/EmptyState";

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
	const title = absent === "unavailable" ? "This person’s activity is unavailable" : peopleTitle;
	const Icon = title === undefined ? HistoryIcon : UsersIcon;
	return (
		<EmptyState
			icon={<Icon />}
			title={title ?? "No activity in this range"}
			description={syncing && "A sync is still running, so more work may appear here."}
		/>
	);
}
