import {
	useQuery,
	useQueryClient,
	type QueryKey,
	type UseQueryOptions,
} from "@tanstack/react-query";
import { useState } from "react";
import {
	getIntegrationCatalogQueryKey,
	listInstanceAppsOptions,
	listOrganizationAppsOptions,
	listWorkspaceAppsOptions,
} from "@/api/@tanstack/react-query.gen";
import {
	registerInstanceApp,
	registerOrganizationApp,
	registerWorkspaceApp,
	removeInstanceApp,
	removeOrganizationApp,
	removeWorkspaceApp,
	updateInstanceApp,
	updateOrganizationApp,
	updateWorkspaceApp,
} from "@/api/sdk.gen";
import type { AppRegistrations, ProblemDetail } from "@/api/types.gen";
import { useConfirmAccess } from "@/app/access/use-confirm-access";
import {
	IntegrationAppsCard,
	type AppChange,
} from "@/areas/context/connections/admin/integrations/IntegrationAppsCard";
import { ConfirmAccessDialog } from "@/components/patterns/access/ConfirmAccessDialog";
import { panelState } from "@/lib/panel-state";
import { problemDetailOf, stepUpChallengeOf, type StepUpChallenge } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

type Target =
	| { scope: "workspace"; workspaceSlug: string }
	| { scope: "instance" | "organization" };

export function IntegrationApps(target: Target) {
	switch (target.scope) {
		case "workspace": {
			return (
				<Apps
					target={target}
					options={listWorkspaceAppsOptions({ path: { workspaceSlug: target.workspaceSlug } })}
				/>
			);
		}
		case "instance": {
			return <Apps target={target} options={listInstanceAppsOptions()} />;
		}
		case "organization": {
			return <Apps target={target} options={listOrganizationAppsOptions()} />;
		}
	}
}

const saved = { register: "App registered", update: "App updated", remove: "App removed" };

// Write directly so credentials never enter the mutation cache.
async function save(target: Target, change: AppChange) {
	if (change.mode === "register") {
		const { body } = change;
		switch (target.scope) {
			case "workspace": {
				return registerWorkspaceApp({
					path: { workspaceSlug: target.workspaceSlug },
					body,
					throwOnError: true,
				});
			}
			case "instance": {
				return registerInstanceApp({ body, throwOnError: true });
			}
			case "organization": {
				return registerOrganizationApp({ body, throwOnError: true });
			}
		}
	}
	if (change.mode === "remove") {
		const { id } = change;
		switch (target.scope) {
			case "workspace": {
				return removeWorkspaceApp({
					path: { workspaceSlug: target.workspaceSlug, id },
					throwOnError: true,
				});
			}
			case "instance": {
				return removeInstanceApp({ path: { id }, throwOnError: true });
			}
			case "organization": {
				return removeOrganizationApp({ path: { id }, throwOnError: true });
			}
		}
	}
	const { id, body } = change;
	switch (target.scope) {
		case "workspace": {
			return updateWorkspaceApp({
				path: { workspaceSlug: target.workspaceSlug, id },
				body,
				throwOnError: true,
			});
		}
		case "instance": {
			return updateInstanceApp({ path: { id }, body, throwOnError: true });
		}
		case "organization": {
			return updateOrganizationApp({ path: { id }, body, throwOnError: true });
		}
	}
}

function Apps<Key extends QueryKey>({
	target,
	options,
}: {
	target: Target;
	options: UseQueryOptions<AppRegistrations, ProblemDetail, AppRegistrations, Key>;
}) {
	const client = useQueryClient();
	const query = useQuery(options);
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	const [challenge, setChallenge] = useState<StepUpChallenge>();
	const access = useConfirmAccess(challenge !== undefined);
	const [pending, setPending] = useState(false);
	const [error, setError] = useState<string>();
	async function write(change: AppChange) {
		setPending(true);
		setError(undefined);
		try {
			await save(target, change);
			await Promise.all([
				client.invalidateQueries({ queryKey: options.queryKey }),
				target.scope === "workspace" &&
					client.invalidateQueries({
						queryKey: getIntegrationCatalogQueryKey({
							path: { workspaceSlug: target.workspaceSlug },
						}),
					}),
			]);
			toast.success(saved[change.mode]);
			setPending(false);
			return true;
		} catch (error_) {
			const required = stepUpChallengeOf(error_);
			if (required) {
				setChallenge(required);
			} else {
				setError(problemDetailOf(error_, "We could not save the app. Try again."));
			}
			setPending(false);
			return false;
		}
	}
	return (
		<>
			<IntegrationAppsCard
				scope={target.scope}
				state={panelState(query, (data) => ({ status: "ready" as const, ...data }))}
				pending={pending}
				error={error}
				onSave={write}
				onDismissError={() => setError(undefined)}
			/>
			<ConfirmAccessDialog
				open={challenge !== undefined}
				onOpenChange={(open) => {
					if (!open) {
						setChallenge(undefined);
					}
				}}
				maxAgeSeconds={challenge?.maxAgeSeconds}
				{...access}
			/>
		</>
	);
}
