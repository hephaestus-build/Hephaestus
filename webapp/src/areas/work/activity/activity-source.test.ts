import { expect, it } from "vitest";
import { merge, pull, thread, notes } from "@/stories/integrations/examples";
import { workSearchSchema } from "./activity-search";
import { pageActivitySelection, activitySelection } from "./activity-source";

it("keeps the same project path and team on two connections separate", () => {
	const first = { ...merge, origin: { ...merge.origin, sourceKey: "17" } };
	const second = { ...merge, origin: { ...merge.origin, sourceKey: "18" } };
	const scopes = [first, second].map((reference, index) => ({
		id: index,
		key: "org/app",
		reference,
	}));
	const selected = activitySelection([first, second, first], "18", ["org/app"]);
	expect(selected.repo).toStrictEqual(["source:18", "org/app"]);
	expect(selected.narrow({ teams: scopes, repositories: scopes })).toStrictEqual({
		teams: [scopes[1]],
		repositories: [scopes[1]],
	});
	expect(activitySelection([first, second]).repo).toStrictEqual(["source:17"]);
	expect(activitySelection([first, second], "18", []).repo).toStrictEqual(["source:18"]);
});
it("never guesses a source from the name of the repository", () => {
	expect(activitySelection([{ availability: "UNAVAILABLE" }]).selected).toBeUndefined();
	const missing = activitySelection([pull], "missing", ["org/app"]);
	expect(missing.selected).toBeUndefined();
	expect(missing.repo).toStrictEqual(["source:missing", "org/app"]);
	expect(
		missing.narrow({ repositories: [{ id: 1, key: "org/app", reference: pull }], teams: [] }),
	).toStrictEqual({ repositories: [], teams: [] });
});

it("offers only unambiguous people filters across tools", () => {
	const sources = [pull, merge];
	const records = sources.map((reference, id) => ({ id, key: "org/app", reference }));
	const all = activitySelection(sources, undefined, [], true);
	expect(all.canSelectAll).toBe(true);
	expect(all.selected).toBeUndefined();
	expect(all.repo).toBeUndefined();
	expect(all.timelineRepo).toStrictEqual(["source:*"]);
	expect(all.narrow()).toStrictEqual({ teams: [], repositories: [] });
	expect(all.narrow({ teams: records, repositories: records })).toStrictEqual({
		teams: [],
		repositories: [],
	});
	const teams = [
		{ id: 0, reference: pull, key: "team:1" },
		{ id: 1, reference: merge, key: "group:1" },
	];
	expect(all.narrow({ teams, repositories: records })).toStrictEqual({ teams, repositories: [] });
	const conversation = activitySelection(sources, thread.origin.sourceKey, [], true, [thread]);
	expect(conversation.narrow({ teams, repositories: records })).toStrictEqual({
		teams,
		repositories: [],
	});
	const search = workSearchSchema.parse({ team: "group:1", view: "workspace" });
	expect(pageActivitySelection(sources, search).all).toBe(true);
	const selected = activitySelection(sources, merge.origin.sourceKey, undefined, true);
	expect(selected.canSelectAll).toBe(true);
	expect(selected.repo).toStrictEqual([`source:${merge.origin.sourceKey}`]);
	expect(selected.timelineRepo).toStrictEqual(selected.repo);
	expect(selected.narrow({ teams: records, repositories: records })).toStrictEqual({
		teams: [records[1]],
		repositories: [records[1]],
	});
});

it("keeps a stale source or a path scoped and requires two distinct available sites", () => {
	const sources = [pull, merge];
	expect(activitySelection(sources, "missing", undefined, true).repo).toStrictEqual([
		"source:missing",
	]);
	const filtered = activitySelection(sources, undefined, ["org/app"], true);
	expect(filtered.canSelectAll).toBe(false);
	expect(filtered.repo).toStrictEqual(["source:atlas", "org/app"]);
	const single = activitySelection(
		[pull, pull, { availability: "UNAVAILABLE" }],
		undefined,
		undefined,
		true,
	);
	expect(single.canSelectAll).toBe(false);
	expect(single.selected).toStrictEqual(pull.origin);
});

it("keeps activity from other tools out of a code source, repository or team filter", () => {
	const others = [thread, notes];
	const all = activitySelection([pull], undefined, undefined, true, others);
	expect(all.canSelectAll).toBe(true);
	expect(all.readCode).toBe(true);
	expect(all.readOther).toBe(true);
	expect(all.timelineRepo).toStrictEqual(["source:*"]);
	const project = activitySelection([merge], merge.origin.sourceKey, undefined, true, others);
	expect(project.readCode).toBe(true);
	expect(project.readOther).toBe(false);
	const filtered = activitySelection([pull], undefined, ["org/app"], true, others);
	expect(filtered.choices).toStrictEqual([pull.origin]);
	expect(filtered.readOther).toBe(false);
	const scoped = activitySelection([pull], undefined, undefined, false, others);
	expect(scoped.choices).toStrictEqual([pull.origin]);
	expect(scoped.readOther).toBe(false);
});

it("selects a conversation without asking the code service for a repository", () => {
	const selected = activitySelection([pull], thread.origin.sourceKey, undefined, true, [thread]);
	expect(selected.readCode).toBe(false);
	expect(selected.readOther).toBe(true);
	expect(selected.repo).toBeUndefined();
	expect(selected.narrow()).toStrictEqual({ teams: [], repositories: [] });
	const alone = activitySelection([], undefined, undefined, true, [
		thread,
		{ availability: "UNAVAILABLE" },
	]);
	expect(alone.selected).toStrictEqual(thread.origin);
	expect(alone.readCode).toBe(false);
	expect(alone.readOther).toBe(true);
	expect(alone.canSelectAll).toBe(false);
});

it("pins the only code connection before a replacement can take over a saved link", () => {
	const search = workSearchSchema.parse({ view: "workspace" });
	expect(pageActivitySelection([merge], search).sourceKey).toBe(merge.origin.sourceKey);
	for (const filter of [{ team: "core" }, { repo: ["org/app"] }, { detail: ["person:ada"] }]) {
		const link = pageActivitySelection([merge], { ...search, ...filter });
		expect(link.sourceKey).toBe(merge.origin.sourceKey);
		expect(
			pageActivitySelection([pull], { ...search, ...filter, source: link.sourceKey }).selected,
		).toBeUndefined();
	}
});

it("uses the verified account path for tools but never a repository or work title", () => {
	const group = { ...merge, kind: "tool", title: "lab/robotics" };
	const selected = activitySelection([group], group.origin.sourceKey);
	expect(selected.selected?.name).toBe("GitLab · lab/robotics");
	expect(selected.repo).toStrictEqual([`source:${group.origin.sourceKey}`]);
	expect(activitySelection([merge]).selected?.name).toBe(merge.origin.name);
	expect(activitySelection([{ ...group, title: group.origin.name }]).selected?.name).toBe(
		group.origin.name,
	);
});
