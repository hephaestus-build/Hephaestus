import {
	type QueryKey,
	type UseQueryOptions,
	useQuery,
	useQueryClient,
} from "@tanstack/react-query";
import { useState } from "react";
import type { AppChange } from "./shared/app-change";

import type { AppRegistrations, ProblemDetail } from "@/api/types.gen";
import { panelState } from "@/lib/panel-state";
import { problemDetailOf, stepUpChallengeOf, type StepUpChallenge } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { RecentSignInContainer } from "@/modules/accounts/signin/RecentSignInContainer";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";
import { IntegrationAppsCard, type IntegrationAppsCardProps } from "./IntegrationAppsCard";

const saved = { register: "App registered", update: "App updated", remove: "App removed" };

interface IntegrationAppsContainerProps<Key extends QueryKey> {
	scope: IntegrationAppsCardProps["scope"];
	options: UseQueryOptions<AppRegistrations, ProblemDetail, AppRegistrations, Key>;
	/** Writes directly, so that credentials never enter the mutation cache. */
	onSave: (change: AppChange) => Promise<unknown>;
	/** Another read that names these apps. */
	alsoShownBy?: QueryKey;
}

/** The apps that one scope registered. The caller names the reads and the writes of that scope. */
export function IntegrationAppsContainer<Key extends QueryKey>({
	scope,
	options,
	onSave,
	alsoShownBy,
}: IntegrationAppsContainerProps<Key>) {
	const client = useQueryClient();
	const query = useQuery(options);
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	const [challenge, setChallenge] = useState<StepUpChallenge>();
	const [pending, setPending] = useState(false);
	const [error, setError] = useState<string>();
	async function write(change: AppChange) {
		setPending(true);
		setError(undefined);
		try {
			await onSave(change);
			await Promise.all([
				client.invalidateQueries({ queryKey: options.queryKey }),
				alsoShownBy && client.invalidateQueries({ queryKey: alsoShownBy }),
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
				scope={scope}
				state={panelState(query, (data) => ({ status: "ready" as const, ...data }))}
				pending={pending}
				error={error}
				onSave={write}
				onDismissError={() => setError(undefined)}
			/>
			<RecentSignInContainer challenge={challenge} onClose={() => setChallenge(undefined)} />
		</>
	);
}
