import { QueryClient } from "@tanstack/react-query";
import { describe, expect, it } from "vitest";

import { githubTeamMembersKey } from "@/modules/context/integrations/github/people/github-people-cache";
import { workList } from "@/modules/context/queries/work/work-cache";

import { resetWorkspaceReads } from "@/runtime/tanstack-query/invalidate-workspace-reads";
import { MEMBER_VISIBILITY_READS } from "@/runtime/tanstack-query/member-visibility-reads";

describe("member visibility reads", () => {
	it("drops the members of a team and the work of the submitted workspace and no other", async () => {
		const queryClient = new QueryClient();
		const acmeTeams = githubTeamMembersKey("acme", "7");
		const { queryKey: acmeWork } = workList("acme", {
			of: "activity",
			from: "2026-09-01",
			to: "2026-10-01",
		});
		const betaTeams = githubTeamMembersKey("beta", "7");
		for (const key of [acmeTeams, acmeWork, betaTeams]) {
			queryClient.setQueryData(key, ["Bob"]);
		}

		await resetWorkspaceReads(queryClient, "acme", MEMBER_VISIBILITY_READS);

		expect(queryClient.getQueryData(acmeTeams)).toBeUndefined();
		expect(queryClient.getQueryData(acmeWork)).toBeUndefined();
		expect(queryClient.getQueryData(betaTeams)).toStrictEqual(["Bob"]);
	});
});
