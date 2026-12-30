import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";
import { workspacePeopleState } from "@/areas/work/activity/workspace-people";
import { sam, pull } from "@/integrations/items/token-examples";
import { isAvailableReference } from "@/lib/item-reference";
import {
	ada,
	AUTOMATION,
	gitLabMergeRequest,
	gitLabUser,
	LARGE_PEOPLE,
	lastWorkOn,
	PEOPLE,
	peopleOf,
	readyPeople,
} from "@/stories/activity-story-data";
import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";
import { daysBefore } from "@/stories/story-clock";
import { workspacePeopleFromCounts } from "./workspace-people-counts";
import { WorkspacePeopleList } from "./WorkspacePeopleTable";

const normal = peopleOf([...PEOPLE, ...LARGE_PEOPLE.slice(0, 7)], { automation: AUTOMATION });
const single = readyPeople(normal);
const lab = gitLabUser(ada);
const second = peopleOf(
	PEOPLE.slice(0, 1).map((row) => ({
		...row,
		person: lab,
		lastWork: lastWorkOn(gitLabMergeRequest, daysBefore(2)),
	})),
);
const retry = fn();
const meta = preview.meta({
	component: WorkspacePeopleList,
	decorators: [withStandardPage],
	args: { state: workspacePeopleState(single) },
});
export const Normal = meta.story({
	play: async ({ canvas, userEvent }) => {
		const people = within(canvas.getByRole("table", { name: "People" }));
		await expect(people.getAllByRole("row")).toHaveLength(13);
		await expect(canvas.getByText("Automation · 2")).toBeVisible();
		const search = canvas.getByLabelText("Search people");
		await userEvent.type(search, "elodie");
		await expect(people.getAllByRole("row")).toHaveLength(2);
		await expect(people.getByText("Élodie Brière")).toBeVisible();
		await userEvent.type(search, "x");
		await expect(canvas.getByText("No matching people")).toBeVisible();
		await userEvent.clear(search);
		await expectNoPageOverflow();
	},
});
export const GitHubAndGitLab = meta.story({
	args: {
		state: workspacePeopleState(single, {
			status: "ready",
			groups: [
				{ source: ada.reference, people: normal },
				{ source: lab.reference, people: second },
			],
		}),
	},
	play: async ({ canvas }) => {
		const table = within(canvas.getByRole("table", { name: "People" }));
		await expect(table.getAllByText("Ada Lovelace")).toHaveLength(2);
		await expect(table.getByText("Merge requests")).toBeVisible();
		const reviews = table
			.getAllByRole("link")
			.map((link) => decodeURIComponent(link.getAttribute("href") ?? ""))
			.filter((href) => href.includes("person:ada") && href.includes("activity:reviews"));
		await expect(reviews).toHaveLength(2);
		await expect(new Set(reviews).size).toBe(2);
		await expectNoPageOverflow();
	},
});
export const Empty = meta.story({
	args: { state: workspacePeopleState(readyPeople(peopleOf([]))) },
});
export const Loading = meta.story({ args: { state: { status: "loading" } } });
export const ErrorState = meta.story({
	name: "Error",
	args: {
		state: { status: "error", error: new Error("Unavailable"), pending: false, onRetry: retry },
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(retry).toHaveBeenCalledOnce();
	},
});
export const Phone = meta.story({
	globals: { viewport: { value: "phone390" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});
export const OnePerson = meta.story({
	args: { state: workspacePeopleState(readyPeople(peopleOf(PEOPLE.slice(0, 1)))) },
});
export const EightyPeople = meta.story({
	args: { state: workspacePeopleState(readyPeople(peopleOf(LARGE_PEOPLE.slice(0, 80)))) },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Go to next page" }));
		await expect(canvas.getByRole("button", { name: "Go to page 2" })).toHaveAttribute(
			"aria-current",
			"page",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Name" }));
		await expect(canvas.getByRole("button", { name: "Go to page 1" })).toHaveAttribute(
			"aria-current",
			"page",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Name" }));
	},
});
export const LongNames = meta.story({
	args: {
		state: workspacePeopleState(
			readyPeople(
				peopleOf(
					PEOPLE.map((row) => {
						const { person } = row;
						const { reference } = person;
						return {
							...row,
							person: {
								...person,
								reference: isAvailableReference(reference)
									? {
											...reference,
											title: `${reference.title ?? person.login} de Almeida Fernández-Winterbourne`,
										}
									: reference,
							},
						};
					}),
				),
			),
		),
	},
	play: async () => {
		await expectNoPageOverflow();
	},
});
export const Overview = meta.story({
	args: { allPeopleLink: <a href="?list=people" />, viewerId: ada.id },
	play: async ({ canvas }) => {
		await expect(
			within(canvas.getByRole("table", { name: "People" })).getAllByRole("row"),
		).toHaveLength(9);
		const table = within(canvas.getByRole("table", { name: "People" }));
		await expect(table.getAllByRole("row")[1]).toHaveTextContent("Ada Lovelace (you)");
		await expect(table.getAllByRole("columnheader").map((cell) => cell.textContent)).toStrictEqual([
			"Person",
			"Working on",
			"Last activity",
		]);
		await expect(canvas.queryByLabelText("Search people")).toBeNull();
		await expect(canvas.getByRole("link", { name: "Show all people" })).toBeVisible();
	},
});
export const OverviewPhone = meta.story({
	args: Overview.input.args,
	globals: { viewport: { value: "phone390" } },
	play: async ({ canvas }) => {
		const table = canvas.getByRole("table", { name: "People" });
		const container = table.parentElement;
		await expect(container?.scrollWidth).toBe(container?.clientWidth);
		const [work] = await canvas.findAllByRole("link", { name: /Retry webhook delivery/u });
		const title = work?.closest("div");
		await expect(title).toHaveStyle({ textOverflow: "ellipsis" });
		await expectNoPageOverflow();
	},
});
export const Stale = meta.story({
	args: { state: workspacePeopleState({ status: "ready", people: normal, stale: true }) },
});
export const RefreshFailed = meta.story({
	args: {
		state: workspacePeopleState({
			status: "ready",
			people: normal,
			stale: false,
			refreshFailure: { error: new Error("Unavailable"), pending: false, onRetry: retry },
		}),
	},
});

function counts(tool: string, count: number, filter: string) {
	const query = `person=member.17&tool=${tool}&${filter}`;
	return {
		asOf: daysBefore(0),
		total: { count, query },
		groups: [{ by: { person: "member.17", tool }, count: { count, query }, latest: daysBefore(1) }],
	};
}
export const LinkedAccounts = meta.story({
	args: {
		state: workspacePeopleFromCounts(
			[
				{
					key: "member.17",
					name: "Sam",
					accounts: [
						{ key: "one", automated: false, places: [], reference: sam },
						{
							key: "two",
							automated: false,
							places: [],
							reference: { ...sam, origin: pull.origin, nativeLabel: "sam-dev" },
						},
					],
				},
			],
			{
				"pull-requests": counts(pull.origin.provider, 4, "stage=opened"),
				reviews: counts(sam.origin.provider, 2, "role=reviewed"),
				issues: counts(sam.origin.provider, 1, "kind=scm.issue"),
			},
			"member.17",
		),
		personLink: (key) => <a href={`#person-${key}`} />,
		listLink: (query) => <a href={`?${query}`} />,
	},
	play: async ({ canvas }) => {
		const table = within(canvas.getByRole("table", { name: "People" }));
		await expect(table.getAllByRole("row")).toHaveLength(2);
		await expect(table.getByRole("link", { name: "Sam (you)" })).toHaveAttribute(
			"href",
			"#person-member.17",
		);
		await expect(table.getByText("2").closest("a")).toHaveAttribute(
			"href",
			`?person=member.17&tool=${sam.origin.provider}&role=reviewed`,
		);
	},
});
