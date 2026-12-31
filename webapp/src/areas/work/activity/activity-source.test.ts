import { expect, it } from "vitest";

import { merge, notes, pull, thread } from "@/stories/integrations/examples";

import { activitySources, sourcesOfTools } from "./activity-source";

const workspace = { activitySources: [pull, merge], workSources: [thread, notes] };
const keys = (...sites: { origin: { sourceKey?: string } }[]) =>
	sites.map(({ origin }) => origin.sourceKey);

it("reads every connection without a chosen tool, those with code apart from the others", () => {
	const sources = sourcesOfTools(workspace);
	expect(new Set(sources.code)).toStrictEqual(new Set(keys(pull, merge)));
	expect(new Set(sources.other)).toStrictEqual(new Set(keys(thread, notes)));
	expect(sources.providers).toHaveLength(4);
});

it("reads every connection of the chosen tool, and none of another tool", () => {
	const second = { ...merge, origin: { ...merge.origin, sourceKey: "18" } };
	const sources = sourcesOfTools({ ...workspace, activitySources: [pull, merge, second] }, [
		"gitlab",
	]);
	expect(new Set(sources.code)).toStrictEqual(new Set(keys(merge, second)));
	expect(sources.other).toStrictEqual([]);
	expect(sources.providers).toStrictEqual([merge.origin.provider]);
});

it("reads nothing for a tool that the workspace does not have, or before the workspace is there", () => {
	const nothing = { providers: [], code: [], other: [] };
	expect(sourcesOfTools(workspace, ["figma"])).toStrictEqual(nothing);
	expect(sourcesOfTools(undefined)).toStrictEqual(nothing);
	expect(
		sourcesOfTools({ activitySources: [{ availability: "UNAVAILABLE" }], workSources: [] }),
	).toStrictEqual(nothing);
});

const nameOf = (site: typeof merge) => activitySources([site]).map(({ name }) => name);

it("names a connection by its verified account, never by a repository or the title of work", () => {
	const group = { ...merge, kind: "tool", title: "lab/robotics" };
	expect(nameOf(group)).toStrictEqual(["GitLab · lab/robotics"]);
	expect(nameOf(merge)).toStrictEqual([merge.origin.name]);
	expect(nameOf({ ...group, title: group.origin.name })).toStrictEqual([group.origin.name]);
});
