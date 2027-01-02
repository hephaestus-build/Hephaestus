import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";

import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

import { changeConnectionPeople, connectionPeopleOptions } from "./connection-people-cache";

/** Whose people can join through one connection, and the change of that choice. */
export function useConnectionPeople(
	workspaceSlug: string,
	connectionId: number,
	onChanged: () => void,
) {
	const client = useQueryClient();
	const options = connectionPeopleOptions(workspaceSlug, connectionId);
	const people = useQuery({ ...options, refetchOnMount: "always" });
	useQueryReadRefusal(options.queryKey, people.isError, people.error);
	const change = useMutation({
		...changeConnectionPeople,
		onSuccess: (saved) => {
			client.setQueryData(options.queryKey, saved);
			onChanged();
		},
		// A lost response can follow a saved change, and the numbers of a refused one can be old.
		onError: async () => client.invalidateQueries({ queryKey: options.queryKey }),
	});
	return { people, change };
}
