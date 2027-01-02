import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";

import {
	adminGetOperatorStatementOptions,
	adminGetOperatorStatementQueryKey,
	adminUpdateOperatorStatementMutation,
	getOperatorStatementQueryKey,
} from "@/api/@tanstack/react-query.gen";
import { readRetry } from "@/lib/panel-state";
import {
	problemDetailOf,
	problemIsRetryable,
	problemStatusOf,
	type StepUpChallenge,
	stepUpChallengeOf,
} from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

import {
	InstanceOperatorStatementCard,
	type InstanceOperatorStatementState,
} from "./InstanceOperatorStatementCard";

/** Who runs this server, as an instance admin changes it. */
export function OperatorStatementContainer({
	onSignInNeeded,
}: {
	/** The server asks for a recent sign-in before it saves the statement. */
	onSignInNeeded: (challenge: StepUpChallenge) => void;
}) {
	const queryClient = useQueryClient();
	const statementOptions = adminGetOperatorStatementOptions();
	const statementQuery = useQuery(statementOptions);
	useQueryReadRefusal(statementOptions.queryKey, statementQuery.isError, statementQuery.error);
	const refreshStatement = async () =>
		queryClient.invalidateQueries({ queryKey: statementOptions.queryKey });
	const statementMutation = useMutation({
		...adminUpdateOperatorStatementMutation(),
		onSuccess: (data) => {
			// The answer of the write is the saved statement with its new revision.
			queryClient.setQueryData(adminGetOperatorStatementQueryKey(), data);
			void queryClient.invalidateQueries({ queryKey: getOperatorStatementQueryKey() });
			toast.success("Statement saved. People read it in their settings.");
		},
		onError: async (error) => {
			const stepUp = stepUpChallengeOf(error);
			if (stepUp) {
				onSignInNeeded(stepUp);
				return;
			}
			if (problemStatusOf(error) === 412) {
				// The settings row changed after the form loaded: it starts again from what is saved now.
				await refreshStatement();
				toast.error(
					"Someone changed the instance settings after you loaded this page. Check the statement, then save again.",
				);
				return;
			}
			toast.error(problemDetailOf(error, "We could not save the statement. Try again."));
		},
	});
	const retryStatement = readRetry(statementQuery);
	const statement =
		statementQuery.isError && !problemIsRetryable(statementQuery.error)
			? undefined
			: statementQuery.data;
	let operatorStatement: InstanceOperatorStatementState = { status: "loading" };
	if (statement !== undefined) {
		operatorStatement = {
			status: "ready",
			statement,
			pending: statementMutation.isPending,
			refreshFailure: statementQuery.isError
				? {
						error: statementQuery.error,
						...retryStatement,
					}
				: undefined,
		};
	} else if (statementQuery.isError) {
		operatorStatement = { status: "error", error: statementQuery.error, ...retryStatement };
	}

	return (
		<InstanceOperatorStatementCard
			state={operatorStatement}
			onSave={(change) => {
				if (statement !== undefined) {
					statementMutation.mutate({ headers: { "If-Match": statement.etag }, body: change });
				}
			}}
		/>
	);
}
