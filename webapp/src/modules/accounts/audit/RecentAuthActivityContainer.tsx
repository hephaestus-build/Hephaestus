import { useQuery } from "@tanstack/react-query";

import { panelState } from "@/lib/panel-state";
import { latestAuthEvents } from "@/modules/accounts/signin/auth-events-cache";
import { RecentAuthActivityCard } from "./RecentAuthActivityCard";

const RECENT = 8;

export function RecentAuthActivityContainer() {
	const eventsQuery = useQuery(latestAuthEvents(RECENT));
	return (
		<RecentAuthActivityCard
			state={panelState(eventsQuery, (page) => ({
				status: "ready" as const,
				events: page.content,
			}))}
		/>
	);
}
