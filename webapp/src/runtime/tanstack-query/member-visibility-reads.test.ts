import { QueryClient } from "@tanstack/react-query";
import { describe, expect, it } from "vitest";

import {
	getActivityPeopleQueryKey,
	listGitHubTeamMembersQueryKey,
	listWorkItemsQueryKey,
} from "@/api/@tanstack/react-query.gen";

import { resetWorkspaceReads } from "./invalidate-workspace-reads";
import { MEMBER_VISIBILITY_READS } from "./member-visibility-reads";

describe("member visibility reads", () => {
	it("drops the members of a team and the activity people of the submitted workspace and no other", async () => {
		const queryClient = new QueryClient();
		const acmeTeams = listGitHubTeamMembersQueryKey({ path: { workspaceSlug: "acme", id: "7" } });
		const acmePeople = getActivityPeopleQueryKey({
			path: { workspaceSlug: "acme" },
			query: { team: "core" },
		});
		const acmeWork = listWorkItemsQueryKey({
			path: { workspaceSlug: "acme" },
			query: { of: "activity", from: "2026-09-01", to: "2026-10-01" },
		});
		const betaTeams = listGitHubTeamMembersQueryKey({ path: { workspaceSlug: "beta", id: "7" } });
		for (const key of [acmeTeams, acmePeople, acmeWork, betaTeams]) {
			queryClient.setQueryData(key, ["Bob"]);
		}

		await resetWorkspaceReads(queryClient, "acme", MEMBER_VISIBILITY_READS);

		expect(queryClient.getQueryData(acmeTeams)).toBeUndefined();
		expect(queryClient.getQueryData(acmeWork)).toBeUndefined();
		expect(queryClient.getQueryData(acmePeople)).toBeUndefined();
		expect(queryClient.getQueryData(betaTeams)).toStrictEqual(["Bob"]);
	});
});
