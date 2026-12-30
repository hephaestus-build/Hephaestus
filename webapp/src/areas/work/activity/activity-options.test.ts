import { describe, expect, it } from "vitest";
import { exampleReference } from "@/stories/integrations/test-data";
import { repositoryNoun, repositoryOptions } from "./activity-options";

const project = {
	key: "group/app",
	reference: exampleReference({
		id: "1",
		provider: "GITLAB",
		kind: "scm.repository",
		host: "one.example",
		path: "group/app",
	}),
};
const repo = {
	key: "group/docs",
	reference: exampleReference({
		id: "2",
		provider: "GITHUB",
		kind: "scm.repository",
		path: "group/docs",
	}),
};

describe("activity filters", () => {
	it("takes the noun from the available sources and shows where each option comes from", () => {
		expect(repositoryNoun([project]).many).toBe("projects");
		expect(repositoryNoun([project, repo]).many).toBe("repositories");
		expect(repositoryOptions([project, repo], [])).toStrictEqual([
			{ value: project.key, label: "group/app · GitLab · one.example" },
			{ value: repo.key, label: "group/docs · GitHub" },
		]);
	});
	it("keeps selected keys removable without resolving ambiguous or withheld sources", () => {
		const other = {
			key: project.key,
			reference: exampleReference({
				id: "1",
				provider: "GITLAB",
				kind: "scm.repository",
				host: "two.example",
				path: project.key,
			}),
		};
		const sources = [
			project,
			other,
			{ key: "secret", reference: { availability: "UNAVAILABLE" as const } },
		];
		expect(repositoryOptions(sources, [])).toStrictEqual([]);
		expect(repositoryOptions(sources, [project.key, "secret", "gone"])).toStrictEqual([
			{ value: project.key, label: "Multiple matches" },
			{ value: "secret", label: "Unavailable filter" },
			{ value: "gone", label: "Unavailable filter" },
		]);
	});
});
