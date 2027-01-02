import { type QueryKey, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";

import { listInstallationAppsOptions } from "@/api/@tanstack/react-query.gen";
import { allowInstallationApp, withdrawInstallationApp } from "@/api/sdk.gen";
import { panelState } from "@/lib/panel-state";
import { problemDetailOf, stepUpChallengeOf } from "@/lib/problem-detail";
import { RecentSignInContainer } from "@/modules/accounts/signin/RecentSignInContainer";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";
import { InstallationAppsCard } from "./InstallationAppsCard";

interface InstallationAppsContainerProps {
	/** Another read that names the allowed apps. */
	alsoShownBy: QueryKey;
}

/** The apps that the installation offers, and which of them the organization allows. */
export function InstallationAppsContainer({ alsoShownBy }: InstallationAppsContainerProps) {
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
				client.invalidateQueries({ queryKey: alsoShownBy }),
			]);
		},
	});
	const challenge = stepUpChallengeOf(change.error);
	return (
		<>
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
			<RecentSignInContainer challenge={challenge} onClose={() => change.reset()} />
		</>
	);
}
