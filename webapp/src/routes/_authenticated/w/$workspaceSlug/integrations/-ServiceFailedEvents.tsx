import type { IntegrationKind } from "@/api/types.gen";
import { FailedEvents } from "@/areas/connections/admin/integrations/FailedEvents";
import { useWorkspaceFailedEvents } from "@/areas/connections/hooks/use-failed-events";
import { Section } from "@/components/patterns/page/Section";

export function ServiceFailedEvents({
	workspaceSlug,
	provider,
}: {
	workspaceSlug: string;
	provider: IntegrationKind;
}) {
	const events = useWorkspaceFailedEvents(workspaceSlug, provider);
	return (
		<Section title="Failed events" id="failed-events">
			<FailedEvents {...events} />
		</Section>
	);
}
