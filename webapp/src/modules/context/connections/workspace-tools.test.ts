import { describe, expect, it } from "vitest";
import type { Tool } from "@/api/types.gen";
import { workTypeOf } from "./workspace-tools";

function tool(key: Tool["key"], kind: string): Tool {
	return {
		key,
		name: key,
		placeKinds: [],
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

const github = tool("GITHUB", "github.pull_request");
const tools = [github, tool("GITLAB", "gitlab.merge_request")];

describe("the tools of a workspace", () => {
	it("finds a type with the tool that has it, and no type of a tool the reader cannot see", () => {
		expect(workTypeOf(tools, "gitlab.merge_request")).toMatchObject({
			tool: { key: "GITLAB" },
			type: { kind: "gitlab.merge_request" },
		});
		expect(workTypeOf(tools, "outline.document")).toBeUndefined();
	});
});
