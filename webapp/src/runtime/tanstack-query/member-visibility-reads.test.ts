import { QueryClient } from "@tanstack/react-query";
import { describe, expect, it } from "vitest";

import {
	getActivityPeopleQueryKey,
	listMemberWorkQueryKey,
	getActivitySummaryQueryKey,
	getActivityWorkEventsInfiniteQueryKey,
	getAllTeamsQueryKey,
	getPublicActivityQueryKey,
} from "@/api/@tanstack/react-query.gen";

import { resetWorkspaceReads } from "./invalidate-workspace-reads";
import { MEMBER_VISIBILITY_READS } from "./member-visibility-reads";

const eventKey = (workspaceSlug: string) =>
	getActivityWorkEventsInfiniteQueryKey({ path: { workspaceSlug, workId: 7 } });

describe("member visibility reads", () => {
	it("drops the team rosters, activity people and public activity of the submitted workspace and no other", async () => {
		const queryClient = new QueryClient();
		const open = listMemberWorkQueryKey({ path: { workspaceSlug: "acme" } });
		const acmeTeams = getAllTeamsQueryKey({ path: { workspaceSlug: "acme" } });
		const acmePeople = getActivityPeopleQueryKey({
			path: { workspaceSlug: "acme" },
			query: { team: "core" },
		});
		const acmePublic = getPublicActivityQueryKey({ path: { slug: "acme" } });
		const acmeSummary = getActivitySummaryQueryKey({ path: { workspaceSlug: "acme" } });
		const betaPublic = getPublicActivityQueryKey({ path: { slug: "beta" } });
		const betaTeams = getAllTeamsQueryKey({ path: { workspaceSlug: "beta" } });
		for (const key of [
			acmeTeams,
			open,
			acmePeople,
			acmePublic,
			acmeSummary,
			eventKey("acme"),
			betaPublic,
			betaTeams,
			eventKey("beta"),
		]) {
			queryClient.setQueryData(key, ["Bob"]);
		}

		await resetWorkspaceReads(queryClient, "acme", MEMBER_VISIBILITY_READS);

		expect(queryClient.getQueryData(open)).toBeUndefined();
		expect(queryClient.getQueryData(acmeTeams)).toBeUndefined();
		expect(queryClient.getQueryData(acmePeople)).toBeUndefined();
		expect(queryClient.getQueryData(acmeSummary)).toBeUndefined();
		expect(queryClient.getQueryData(eventKey("acme"))).toBeUndefined();
		expect(queryClient.getQueryData(acmePublic)).toBeUndefined();
		expect(queryClient.getQueryData(betaPublic)).toStrictEqual(["Bob"]);
		expect(queryClient.getQueryData(betaTeams)).toStrictEqual(["Bob"]);
		expect(queryClient.getQueryData(eventKey("beta"))).toStrictEqual(["Bob"]);
	});
});
