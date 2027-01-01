import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { readRetry } from "@/lib/panel-state";
import { toast } from "@/lib/toast";

import {
	adminGetPersonalAiSettingsOptions,
	adminGetPersonalAiSettingsQueryKey,
	adminUpdatePersonalAiSettingsMutation,
} from "@/api/@tanstack/react-query.gen";
import {
	PersonalAiSettingsCard,
	type PersonalAiSettingsState,
} from "@/areas/ai/models/admin/instance-llm/PersonalAiSettingsCard";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { organizationAdminHead } from "@/domain/navigation/page-title";
import { problemDetailOf, problemStatusOf } from "@/lib/problem-detail";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export const Route = createFileRoute("/_authenticated/admin/personal-ai")({
	head: organizationAdminHead(PAGE_LABELS["organization-personal-ai"]),
	component: PersonalAiSettingsSection,
});

function PersonalAiSettingsSection() {
	const queryClient = useQueryClient();
	const options = adminGetPersonalAiSettingsOptions();
	const personalQuery = useQuery(options);
	useQueryReadRefusal(options.queryKey, personalQuery.isError, personalQuery.error);
	const updatePersonal = useMutation({
		...adminUpdatePersonalAiSettingsMutation(),
		onSuccess: async (saved) => {
			// A read that started before the save ended can hold the old settings: it must not land after these.
			await queryClient.cancelQueries({ queryKey: adminGetPersonalAiSettingsQueryKey() });
			queryClient.setQueryData(adminGetPersonalAiSettingsQueryKey(), saved);
			toast.success("Settings saved");
		},
		onError: (error) => {
			// A newer version (412) or a model that changed (409): the form shows what is saved now, beside the edit.
			void queryClient.invalidateQueries({ queryKey: adminGetPersonalAiSettingsQueryKey() });
			toast.error("We could not save settings", {
				description:
					problemStatusOf(error) === 412
						? "They changed since you opened them. Your changes are still in the form."
						: problemDetailOf(error),
			});
		},
	});

	let personalState: PersonalAiSettingsState = { status: "loading" };
	if (personalQuery.data) {
		personalState = {
			status: "ready",
			settings: personalQuery.data,
			pending: updatePersonal.isPending,
			refreshFailure: personalQuery.isError
				? { error: personalQuery.error, ...readRetry(personalQuery) }
				: undefined,
			onSave: (body, etag) => updatePersonal.mutate({ headers: { "If-Match": etag }, body }),
		};
	} else if (personalQuery.isError) {
		personalState = { status: "error", error: personalQuery.error, ...readRetry(personalQuery) };
	}

	return (
		<PageLayout width="sections">
			<PageHeader title="Personal AI" />
			<PersonalAiSettingsCard state={personalState} />
		</PageLayout>
	);
}
