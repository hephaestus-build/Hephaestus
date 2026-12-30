import { render, screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { exampleReference, exampleTeam } from "@/stories/integrations/test-data";

import type { RepositoryInfo, TeamInfo } from "@/api/types.gen";
import { pageBridge } from "@/lib/page-tools/bridge";

import { RepositoryLabelsToggle } from "./RepositoryLabelsToggle";

const repository: RepositoryInfo = {
	id: 100,
	reference: exampleReference({
		provider: "GITHUB",
		kind: "scm.repository",
		id: "100",
		title: "acme/app",
		url: "https://github.com/acme/app",
	}),
	hiddenFromContributions: false,
};

const team: TeamInfo = exampleTeam({
	id: 7,
	reference: exampleReference({ provider: "GITHUB", kind: "team", id: "7", title: "Platform" }),
	slug: "platform",
	hidden: false,
	membershipCount: 0,
	repoPermissionCount: 0,
	repositories: [repository],
	members: [],
	labels: [],
});

describe("RepositoryLabelsToggle", () => {
	// Its popover is not a page-tools component yet, so no route sweep reaches the chips.
	it("leaves each label, which saves at once, to the person", async () => {
		const onAddLabel = vi.fn<(teamId: number, labelId: number) => Promise<void>>();
		render(
			<RepositoryLabelsToggle
				team={team}
				repository={repository}
				catalogLabels={[
					{
						id: 9,
						reference: exampleReference({
							provider: "GITHUB",
							kind: "scm.label",
							id: "9",
							title: "bug",
						}),
						color: "d73a4a",
						repository,
					},
				]}
				onAddLabel={onAddLabel}
			/>,
		);
		await screen.findByRole("button", { name: "Add bug label" });

		const { agent } = await pageBridge();
		const result = await agent.act({
			steps: [{ ref: "Add bug label", action: "setPressed", args: [true] }],
		});

		expect(result.ok).toBe(false);
		expect(onAddLabel).not.toHaveBeenCalled();
	});

	it("keeps a saving label focusable, so focus doesn't drop to the page", async () => {
		render(
			<RepositoryLabelsToggle
				team={team}
				repository={repository}
				catalogLabels={[
					{
						id: 9,
						reference: exampleReference({
							provider: "GITHUB",
							kind: "scm.label",
							id: "9",
							title: "bug",
						}),
						color: "d73a4a",
						repository,
					},
				]}
				onAddLabel={vi.fn<(teamId: number, labelId: number) => Promise<void>>()}
				isLabelPending={() => true}
			/>,
		);
		const label = await screen.findByRole("button", { name: "Add bug label" });

		expect({
			disabled: label.hasAttribute("disabled"),
			ariaDisabled: label.getAttribute("aria-disabled"),
			busy: label.getAttribute("aria-busy"),
		}).toStrictEqual({ disabled: false, ariaDisabled: "true", busy: "true" });
	});
});
