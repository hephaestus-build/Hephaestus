import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";
import { listInstallationAppsOptions, createQueryKey } from "@/api/@tanstack/react-query.gen";
import { allowInstallationApp, withdrawInstallationApp } from "@/api/sdk.gen";
import { useConfirmAccess } from "@/app/access/use-confirm-access";
import { InstallationAppsCard } from "@/areas/context/connections/admin/integrations/InstallationAppsCard";
import { ConfirmAccessDialog } from "@/components/patterns/access/ConfirmAccessDialog";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { panelState } from "@/lib/panel-state";
import { problemDetailOf, stepUpChallengeOf } from "@/lib/problem-detail";
import { organizationAdminHead } from "@/modules/platform/navigation/shared/page-title";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";
import { IntegrationApps } from "./-IntegrationApps";

export const Route = createFileRoute("/_authenticated/admin/integration-apps")({
	head: organizationAdminHead(PAGE_LABELS["organization-apps"]),
	component: OrganizationApps,
});

function OrganizationApps() {
	const client = useQueryClient();
	const options = listInstallationAppsOptions();
	const offers = useQuery(options);
	useQueryReadRefusal(options.queryKey, offers.isError, offers.error);
	const change = useMutation({
		mutationFn: async ({ id, allowed }: { id: string; allowed: boolean }) => {
			const write = allowed ? allowInstallationApp : withdrawInstallationApp;
			await write({ path: { id }, throwOnError: true });
		},
		onSuccess: async () => {
			await Promise.all([
				client.invalidateQueries({ queryKey: options.queryKey }),
				client.invalidateQueries({ queryKey: createQueryKey("getIntegrationCatalog") }),
			]);
		},
	});
	const challenge = stepUpChallengeOf(change.error);
	const access = useConfirmAccess(Boolean(challenge));
	return (
		<PageLayout width="sections">
			<InstallationAppsCard
				state={panelState(offers, (apps) => ({ status: "ready" as const, apps }))}
				pending={change.isPending}
				error={
					change.error && !challenge
						? problemDetailOf(change.error, "We could not change access. Try again.")
						: undefined
				}
				onChoose={(id, allowed) => change.mutate({ id, allowed })}
			/>
			<IntegrationApps scope="organization" />
			<ConfirmAccessDialog
				open={Boolean(challenge)}
				onOpenChange={(open) => {
					if (!open) {
						change.reset();
					}
				}}
				maxAgeSeconds={challenge?.maxAgeSeconds}
				{...access}
			/>
		</PageLayout>
	);
}
