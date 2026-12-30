import { expect, it } from "vitest";
import { exampleReference } from "@/stories/integrations/test-data";
import { teamNoun } from "./team-noun";

it("names a tool’s own membership and keeps mixed or unknown scopes inclusive", () => {
	const team = exampleReference({ provider: "GITHUB", kind: "team", id: "1" });
	const group = exampleReference({ provider: "GITLAB", kind: "team", id: "2" });
	expect(teamNoun([team])).toStrictEqual({ one: "team", many: "teams" });
	expect(teamNoun([group, group])).toStrictEqual({ one: "group", many: "groups" });
	for (const refs of [
		[],
		[team, group],
		[group, team],
		[{ availability: "UNAVAILABLE" } as const],
	]) {
		expect(teamNoun(refs)).toStrictEqual({ one: "team or group", many: "teams and groups" });
	}
});
