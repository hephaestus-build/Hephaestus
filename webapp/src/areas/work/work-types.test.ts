import { describe, expect, it } from "vitest";

import { adapters } from "@/integrations/registry";

import { typeOfKey } from "./work-types";

describe("the type of work that a key names", () => {
	it("is the tool's own declaration, with its tool", () => {
		expect(typeOfKey("gitlab.merge_request")).toMatchObject({
			key: "gitlab.merge_request",
			label: "Merge requests",
			provider: "GITLAB",
			tool: "GitLab",
		});
		expect(typeOfKey("slack.thread")).toMatchObject({ label: "Threads", provider: "SLACK" });
	});

	it("is found for every type that a tool declares, by its key alone", () => {
		const keys = adapters.flatMap(({ activityMeasures = [] }) =>
			activityMeasures.map(({ key }) => key),
		);
		expect(keys.length).toBeGreaterThan(0);
		expect(new Set(keys).size).toBe(keys.length);
		expect(keys.map((key) => typeOfKey(key)?.key)).toStrictEqual(keys);
	});

	it("is none for the kind of the API, for a tool alone and for an unknown key", () => {
		expect(typeOfKey("scm.pull_request")).toBeUndefined();
		expect(typeOfKey("github")).toBeUndefined();
		expect(typeOfKey("")).toBeUndefined();
	});
});
