import { QueryClient } from "@tanstack/react-query";
import { describe, expect, it } from "vitest";

import {
	getActivityPeopleQueryKey,
	getSourceActivityInfiniteQueryKey,
	getAllTeamsQueryKey,
	getPublicActivityQueryKey,
} from "@/api/@tanstack/react-query.gen";

import { resetWorkspaceReads } from "./invalidate-workspace-reads";
import { MEMBER_VISIBILITY_READS } from "./member-visibility-reads";

describe("member visibility reads", () => {
	it("drops the team rosters, activity people and public activity of the submitted workspace and no other", async () => {
		const queryClient = new QueryClient();
		const acmeTeams = getAllTeamsQueryKey({ path: { workspaceSlug: "acme" } });
		const acmePeople = getActivityPeopleQueryKey({
			path: { workspaceSlug: "acme" },
			query: { team: "core" },
		});
		const acmeWork = getSourceActivityInfiniteQueryKey({
			path: { workspaceSlug: "acme" },
			query: { range: "90d", own: false },
		});
		const acmePublic = getPublicActivityQueryKey({ path: { slug: "acme" } });
		const betaPublic = getPublicActivityQueryKey({ path: { slug: "beta" } });
		const betaTeams = getAllTeamsQueryKey({ path: { workspaceSlug: "beta" } });
		for (const key of [acmeTeams, acmePeople, acmeWork, acmePublic, betaPublic, betaTeams]) {
			queryClient.setQueryData(key, ["Bob"]);
		}

		await resetWorkspaceReads(queryClient, "acme", MEMBER_VISIBILITY_READS);

		expect(queryClient.getQueryData(acmeTeams)).toBeUndefined();
		expect(queryClient.getQueryData(acmeWork)).toBeUndefined();
		expect(queryClient.getQueryData(acmePeople)).toBeUndefined();
		expect(queryClient.getQueryData(acmePublic)).toBeUndefined();
		expect(queryClient.getQueryData(betaPublic)).toStrictEqual(["Bob"]);
		expect(queryClient.getQueryData(betaTeams)).toStrictEqual(["Bob"]);
	});
});
