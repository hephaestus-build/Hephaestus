import { expect, it } from "vitest";
import { merge, pull } from "@/stories/integrations/examples";
import { activitySelection } from "./activity-source";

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

it("shows work across sources without offering team or path filters", () => {
	const sources = [pull, merge];
	const records = sources.map((reference, id) => ({ id, key: "org/app", reference }));
	const all = activitySelection(sources, undefined, [], true);
	expect(all.canSelectAll).toBe(true);
	expect(all.selected).toBeUndefined();
	expect(all.repo).toBeUndefined();
	expect(all.narrow()).toStrictEqual({ teams: [], repositories: [] });
	expect(all.narrow({ teams: records, repositories: records })).toStrictEqual({
		teams: [],
		repositories: [],
	});
	const selected = activitySelection(sources, merge.origin.sourceKey, undefined, true);
	expect(selected.canSelectAll).toBe(true);
	expect(selected.repo).toStrictEqual([`source:${merge.origin.sourceKey}`]);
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
