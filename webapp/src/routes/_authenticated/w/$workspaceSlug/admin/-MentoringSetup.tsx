import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
	getMentoringSettingsOptions,
	updateMentoringSettingsMutation,
} from "@/api/@tanstack/react-query.gen";
import { MentoringSettings } from "@/areas/mentoring/conversations/admin/MentoringSettings";
import { panelState } from "@/lib/panel-state";
import { problemDetailOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export function MentoringSetup({ workspaceSlug }: { workspaceSlug: string }) {
	const client = useQueryClient();
	const path = { workspaceSlug };
	const options = getMentoringSettingsOptions({ path });
	const settings = useQuery(options);
	useQueryReadRefusal(options.queryKey, settings.isError, settings.error);
	const change = useMutation({
		...updateMentoringSettingsMutation(),
		onSuccess: (saved) => {
			client.setQueryData(options.queryKey, saved);
		},
		onError: (error) => {
			toast.error("We could not save the conversation settings", {
				description: problemDetailOf(error),
			});
		},
		// A lost response can follow a saved change, so the stored value is read again.
		onSettled: async () => client.invalidateQueries({ queryKey: options.queryKey }),
	});
	const changed = change.variables?.body.privateConversations === undefined ? "shared" : "private";
	return (
		<MentoringSettings
			workspaceSlug={workspaceSlug}
			conversations={panelState(settings, (saved) => ({
				status: "ready" as const,
				shared: saved.sharedConversations,
				private: saved.privateConversations,
			}))}
			saving={change.isPending ? changed : undefined}
			offForOrganization={settings.data?.offForOrganization}
			onChange={(audience, enabled) =>
				change.mutate({
					path,
					body:
						audience === "shared"
							? { sharedConversations: enabled }
							: { privateConversations: enabled },
				})
			}
		/>
	);
}
