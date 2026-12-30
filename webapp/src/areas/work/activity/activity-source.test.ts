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
