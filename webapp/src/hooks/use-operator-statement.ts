import { useQuery } from "@tanstack/react-query";
import { readRetry } from "@/components/common/panel-state";

import { getOperatorStatementOptions } from "@tumaet/hephaestus-ui/query/@tanstack/react-query.gen";

import type {
	OperatorStatementSectionProps,
	OperatorStatementState,
} from "@/components/settings/OperatorStatementSection";

/** Who runs this server, for the section in a person's settings. */
export function useOperatorStatement() {
	const query = useQuery(getOperatorStatementOptions());
	let state: OperatorStatementState = { status: "loading" };
	if (query.data !== undefined) {
		state = { status: "ready", statement: query.data };
	} else if (query.isError) {
		state = {
			status: "error",
			error: query.error,
			...readRetry(query),
		};
	}
	return { state } satisfies OperatorStatementSectionProps;
}
