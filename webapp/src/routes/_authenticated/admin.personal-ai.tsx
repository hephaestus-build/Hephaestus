import { createFileRoute } from "@tanstack/react-router";
import { PersonalAiSettingsCard } from "@/areas/ai/models/admin/instance-llm/PersonalAiSettingsCard";
import { usePersonalAiSettings } from "@/areas/ai/models/hooks/use-personal-ai-settings";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { organizationAdminHead } from "@/modules/platform/navigation/shared/page-title";

export const Route = createFileRoute("/_authenticated/admin/personal-ai")({
	head: organizationAdminHead(PAGE_LABELS["organization-personal-ai"]),
	component: PersonalAiSettingsSection,
});

function PersonalAiSettingsSection() {
	const personalState = usePersonalAiSettings();
	return (
		<PageLayout width="sections">
			<PageHeader title="Personal AI" />
			<PersonalAiSettingsCard state={personalState} />
		</PageLayout>
	);
}
