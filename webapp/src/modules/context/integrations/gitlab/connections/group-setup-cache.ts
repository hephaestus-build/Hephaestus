import {
	validateGitLabTokenMutation,
	listGitLabGroupsMutation,
	listGitLabProjectsMutation,
} from "@/api/@tanstack/react-query.gen";

/** The setup reads use POST so that no access token enters a query key. */
export const groupSetup = {
	validate: { ...validateGitLabTokenMutation(), gcTime: 0 },
	groups: listGitLabGroupsMutation(),
	projects: listGitLabProjectsMutation(),
};
