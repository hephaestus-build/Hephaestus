import {
	removePersonMembershipMutation,
	resetPersonRoleMutation,
	setPersonMembershipMutation,
	updatePersonAccountMutation,
	updatePersonMutation,
} from "@/api/@tanstack/react-query.gen";

export const membership = {
	remove: removePersonMembershipMutation(),
	resetRole: resetPersonRoleMutation(),
	set: setPersonMembershipMutation(),
	updateAccount: updatePersonAccountMutation(),
	updatePerson: updatePersonMutation(),
};
