import { act, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it } from "vitest";

import { stackInSearch } from "@/components/patterns/details/drawer/detail-stack";
import { renderWithRouter } from "@/test/router-harness";

import { itemLevel, listLevel, partLevel, WORK_LEVEL_KINDS } from "./level-kinds";
import { useWorkTrail } from "./work-trail";
import { WorkLevelLink } from "./WorkLevelLink";

function detailOf(search: unknown): string[] {
	return stackInSearch(
		typeof search === "object" && search !== null && "detail" in search ? search.detail : undefined,
	);
}

function Trail() {
	const { trail, backTo } = useWorkTrail(WORK_LEVEL_KINDS);
	return (
		<ol aria-label="Trail">
			{trail.map((level, index) => (
				<li key={`${level.kind}:${level.id}`}>
					<button type="button" onClick={() => backTo(index)}>
						Back to {level.id}
					</button>
				</li>
			))}
		</ol>
	);
}

describe("WorkLevelLink", () => {
	it("puts the row before or after in the place of the level, in the same entry and off the trail", async () => {
		const { router } = await renderWithRouter(
			<>
				<WorkLevelLink level={itemLevel("412")}>Pull request</WorkLevelLink>
				<WorkLevelLink level={itemLevel("498")} inPlace>
					Next
				</WorkLevelLink>
				<Trail />
			</>,
			"/",
		);
		const user = userEvent.setup();
		const start = router.history.location.state.__TSR_index;

		await act(async () => user.click(screen.getByRole("link", { name: "Pull request" })));
		await act(async () => user.click(screen.getByRole("link", { name: "Next" })));
		await waitFor(() => expect(detailOf(router.state.location.search)).toStrictEqual(["item:498"]));
		// Closing the level still goes back to the rows, as it did for the row that opened it.
		expect(router.history.location.state.__TSR_index).toBe(start + 1);
		expect(router.history.location.state).toMatchObject({ detailPush: true, detailPushes: 1 });
		expect(screen.queryAllByRole("listitem")).toHaveLength(0);
	});

	it("pushes, steps across with its own entry and a trail, and leaves the level in front alone", async () => {
		const { router } = await renderWithRouter(
			<>
				<WorkLevelLink level={listLevel("stage=review")}>List</WorkLevelLink>
				<WorkLevelLink level={itemLevel("412")}>Pull request</WorkLevelLink>
				<WorkLevelLink level={itemLevel("498")}>Issue</WorkLevelLink>
				<WorkLevelLink level={itemLevel("77")}>Thread</WorkLevelLink>
				<Trail />
			</>,
			"/",
		);
		const user = userEvent.setup();
		const stack = () => detailOf(router.state.location.search);
		const index = () => router.history.location.state.__TSR_index;
		const press = async (name: string) =>
			act(async () => user.click(screen.getByRole("link", { name })));
		const start = index();

		await press("List");
		await press("Pull request");
		await waitFor(() => expect(stack()).toStrictEqual(["list:stage=review", "item:412"]));
		expect(index()).toBe(start + 2);
		expect(router.history.location.state).toMatchObject({ detailPush: true, detailPushes: 2 });
		expect(screen.queryAllByRole("listitem")).toHaveLength(0);

		await press("Issue");
		await waitFor(() => expect(stack()).toStrictEqual(["list:stage=review", "item:498"]));
		expect(index()).toBe(start + 3);
		expect(router.history.location.state).toMatchObject({
			detailPush: false,
			workTrail: ["item:412"],
		});

		// The level in front: no entry, and the trail of its entry stays.
		await press("Issue");
		expect(index()).toBe(start + 3);
		expect(router.history.location.state.workTrail).toStrictEqual(["item:412"]);

		await press("Thread");
		await waitFor(() => expect(stack()).toStrictEqual(["list:stage=review", "item:77"]));
		expect(index()).toBe(start + 4);
		expect(screen.getAllByRole("listitem").map((item) => item.textContent)).toStrictEqual([
			"Back to 412",
			"Back to 498",
		]);

		// The oldest entry of the trail is two steps back, and its own entry has no trail.
		await act(async () => user.click(screen.getByRole("button", { name: "Back to 412" })));
		await waitFor(() => expect(stack()).toStrictEqual(["list:stage=review", "item:412"]));
		expect(index()).toBe(start + 2);
		expect(screen.queryAllByRole("listitem")).toHaveLength(0);
	});

	it("opens an item and its part as one entry each, with the level search on the last", async () => {
		const { router } = await renderWithRouter(
			<WorkLevelLink
				levels={[itemLevel("412"), partLevel("file:a.ts:R:4")]}
				levelSearch={{ at: "comment:9" }}
			>
				Line 4
			</WorkLevelLink>,
			"/",
		);
		const user = userEvent.setup();
		const stack = () => detailOf(router.state.location.search);
		const start = router.history.location.state.__TSR_index;
		const link = screen.getByRole("link", { name: "Line 4" });
		// The address is the whole way, for a new tab or a copied link.
		expect(link.getAttribute("href")).toContain("part");

		await act(async () => user.click(link));
		await waitFor(() => expect(stack()).toStrictEqual(["item:412", "part:file:a.ts:R:4"]));
		expect(router.history.location.state).toMatchObject({
			__TSR_index: start + 2,
			detailPushes: 2,
		});
		expect(router.state.location.search).toMatchObject({ at: "comment:9" });

		await act(async () => router.history.back());
		await waitFor(() => expect(stack()).toStrictEqual(["item:412"]));
		expect(router.state.location.search).not.toHaveProperty("at");
	});
});
