import {
	getConnectionMembersOptions,
	updateConnectionMembersMutation,
} from "@/api/@tanstack/react-query.gen";

export const connectionPeopleOptions = (workspaceSlug: string, connectionId: number) =>
	getConnectionMembersOptions({ path: { workspaceSlug, connectionId } });

export const changeConnectionPeople = updateConnectionMembersMutation();
