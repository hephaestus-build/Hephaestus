import { describe, expect, it } from "vitest";
import type { Tool } from "@/api/types.gen";
import { activityWordOf, workTypeOf } from "./workspace-tools";

function tool(key: Tool["key"], kind: string, code: string): Tool {
	return {
		key,
		name: key,
		placeKinds: [],
		activities: [
			{
				code,
				counted: { one: "merged request", many: "merged requests" },
				did: "merged",
				itemKinds: [],
				measure: code,
			},
		],
		types: [
			{
				kind,
				name: { one: "request", many: "requests" },
				events: [],
				statuses: [],
			},
		],
	};
}

const github = tool("GITHUB", "github.pull_request", "PULL_REQUEST_MERGED");
const tools = [github, tool("GITLAB", "gitlab.merge_request", "MERGE_REQUEST_MERGED")];

describe("the tools of a workspace", () => {
	it("finds a type with the tool that has it, and no type of a tool the reader cannot see", () => {
		expect(workTypeOf(tools, "gitlab.merge_request")).toMatchObject({
			tool: { key: "GITLAB" },
			type: { kind: "gitlab.merge_request" },
		});
		expect(workTypeOf(tools, "outline.document")).toBeUndefined();
	});

	it("gives an activity only the words of its own tool", () => {
		expect(activityWordOf(github, "PULL_REQUEST_MERGED")?.counted.many).toBe("merged requests");
		expect(activityWordOf(github, "MERGE_REQUEST_MERGED")).toBeUndefined();
	});
});
