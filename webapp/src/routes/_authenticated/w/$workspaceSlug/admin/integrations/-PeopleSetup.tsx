import { useQueryClient } from "@tanstack/react-query";
import type { ComponentProps } from "react";

import { panelState } from "@/lib/panel-state";
import { problemDetailOf } from "@/lib/problem-detail";
import { ConnectionPeople } from "@/modules/context/actions/scm/ConnectionPeople";
import { useConnectionPeople } from "@/modules/context/actions/scm/use-connection-people";
import { membersOptions } from "@/modules/organizations/workspaces/workspace-cache";

export function PeopleSetup({
	workspaceSlug,
	connectionId,
	tool,
	onChanged,
}: Pick<ComponentProps<typeof ConnectionPeople>, "tool"> & {
	workspaceSlug: string;
	connectionId: number;
	/** The choice is saved, and a sync can have started. */
	onChanged: () => void;
}) {
	const client = useQueryClient();
	const { people, change } = useConnectionPeople(workspaceSlug, connectionId, () => {
		void client.invalidateQueries({ queryKey: membersOptions(workspaceSlug).queryKey });
		onChanged();
	});
	return (
		<ConnectionPeople
			tool={tool}
			people={panelState(people, (saved) => ({ status: "ready" as const, ...saved }))}
			pending={change.isPending}
			saveError={change.isError ? problemDetailOf(change.error) : undefined}
			onChange={(enabled) =>
				change.mutate({ path: { workspaceSlug, connectionId }, body: { enabled } })
			}
		/>
	);
}
