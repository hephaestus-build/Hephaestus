import { expect, screen, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import type { VisibleReference } from "@/api/types.gen";
import { ITEM_KIND } from "@/lib/item-kinds";
import { board, issue, merge, notes, pull, thread } from "@/stories/integrations/examples";
import { exampleReference } from "@/stories/integrations/test-data";
import { settledDrawerPanel } from "@/stories/overlay";
import { storyAvatar } from "@/stories/people-story-data";
import { expectNoPageOverflow } from "@/stories/reflow";
import { daysBefore, minutesBefore } from "@/stories/story-clock";
import { weekStarts } from "./activity-tally";
import { WorkspacePeopleTable, type WorkspacePeople } from "./WorkspacePeopleTable";

const names = [
	"Maya Chen",
	"Jo Kim",
	"Ari Patel",
	"Sam Reed",
	"Lena Ortiz",
	"Noah Klein",
	"Imani Cole",
	"Finn Weber",
	"Zoe Tran",
	"Emil Bauer",
	"Sara Ali",
	"Leo Silva",
	"Jo Kim",
	"Alexandra Papadopoulou",
];
const titles = [
	"Save offline routes",
	"Keep the last stop",
	"Which tiles should we cache?",
	"Offline maps guide",
	"Journey map",
	"Restore saved places",
	"Show a detour",
	"Ferry timetable",
	"Route preview",
	"Handle missing coordinates",
	"Simplify the map legend",
	"Add cycle routes",
	"Improve stop search",
	"Show distance in miles",
];
const from = daysBefore(49);
const to = minutesBefore(0);
const starts = weekStarts(from, to);
const tools = [pull, merge, thread, notes, board];
function sample(sources: VisibleReference[], size = names.length): WorkspacePeople {
	function person(index: number, name: string) {
		const base = sources[index % sources.length] ?? pull;
		const { provider } = base.origin;
		const code = base.kind === ITEM_KIND.pullRequest;
		const number = 124 + index;
		function work(reference: VisibleReference, offset: number) {
			const id = String(number + offset);
			return {
				...reference,
				id,
				title: titles[(index + offset) % titles.length],
				nativeLabel: reference.nativeLabel?.replace(/\d+$/u, id),
				state:
					reference.kind === ITEM_KIND.pullRequest
						? { code: "OPEN", name: "Open" }
						: reference.state,
				url: reference.url?.replace(/\d+$/u, id),
			};
		}
		const account = (ref: VisibleReference, handle: string) =>
			exampleReference({
				...ref.origin,
				id: String(index),
				title: name,
				kind: "account",
				nativeLabel: `@${handle}`,
				avatarUrl: storyAvatar(index),
			});
		const linked = index === 0 && sources.includes(merge) && sources.includes(pull);
		const accounts = [account(base, `${(name.split(" ")[0] ?? name).toLowerCase()}${index}`)];
		if (linked) {
			accounts.push(account(merge, "mchen"));
		}
		const occurredAt = minutesBefore(5 + index * index * 9);
		const native = new Map([
			[thread.origin.provider, "REPLIED"],
			[board.origin.provider, "SUBMITTED"],
			[notes.origin.provider, "REVISED"],
		]);
		const kind =
			native.get(provider) ??
			["PULL_REQUEST_OPENED", "REVIEW_APPROVED", "PULL_REQUEST_MERGED", "CODE_COMMENTED"][
				index % 4
			] ??
			"COMMENTED";
		const openCount =
			new Map([
				[6, 5],
				[3, 2],
			]).get(index) ?? 1;
		const reference = work(base, 0);
		const lastWork = { provider, kind, occurredAt, reference };
		const cells = [
			{
				provider,
				kind: base.kind,
				items: Array.from({ length: 1 + (index % 4) }, (_, i) => work(base, i)),
			},
		];
		if (code) {
			cells.push({
				provider,
				kind: ITEM_KIND.pullRequestReview,
				items: Array.from({ length: 3 + (index % 5) }, (_, i) => work(base, i + 1)),
			});
			if (index % 3 !== 1) {
				cells.push({
					provider,
					kind: ITEM_KIND.issue,
					items: [{ ...work(issue, 7), origin: base.origin, place: base.place }],
				});
			}
		}
		if (linked) {
			cells.push({ provider: merge.origin.provider, kind: merge.kind, items: [work(merge, 3)] });
		}
		return {
			key: String(index),
			name,
			own: index === 1,
			linkAccount: index === 1 && sources.includes(thread) ? "Slack" : undefined,
			accounts,
			lastWork,
			cells,
			current:
				index % 6 === 5
					? []
					: Array.from({ length: openCount }, (_, i) => ({
							reference: work(base, i),
							waitingSince: code && index % 5 === 0 && i === 0 ? daysBefore(2) : undefined,
						})),
			weeks: starts.flatMap((start, i) =>
				(i + index) % 3 === 0
					? []
					: [
							{
								start,
								occurredAt: start,
								provider,
								kind: code && i % 2 === 0 ? "ISSUE_OPENED" : kind,
							},
						],
			),
		};
	}
	const people = Array.from({ length: size }, (_, index) =>
		person(
			index,
			(names[index % names.length] ?? "Ari") + (index >= names.length ? ` ${index}` : ""),
		),
	);
	return {
		from,
		to,
		people,
		connected:
			people.length > 0
				? [
						{
							items: [...people.slice(0, 4).map((row) => row.lastWork.reference), issue],
							participants: people.slice(0, 4).map((row) => row.name),
						},
					]
				: [],
		automation: size > 0 ? [person(15, "Atlas CI")] : [],
		latest: people.slice(0, 3).map((row) => ({ ...row.lastWork, name: row.name })),
	};
}
const data = { ...sample(tools), since: minutesBefore(60) };
const github = sample([pull]);
const meta = preview.meta({ component: WorkspacePeopleTable, args: { data } });
export const AllFiveTools = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("table", { name: "People" })).toBeVisible();
	},
});
export const ConnectedWork = meta.story({
	parameters: { docs: isolatedDocs },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Maya Chen" }));
		const panel = within(await settledDrawerPanel());
		await userEvent.click(panel.getByRole("button", { name: /Save offline routes/u }));
		await expect(await panel.findByText("People involved")).toBeVisible();
		await expect(panel.getByText("Maya Chen, Jo Kim, Ari Patel, Sam Reed")).toBeVisible();
		await userEvent.click(panel.getByText("Offline maps guide"));
		await expect(await panel.findByRole("heading", { name: /Offline maps guide/u })).toBeVisible();
		await userEvent.click(panel.getByRole("button", { name: "Back to Maya Chen" }));
		await expect(panel.getByText(/GitHub · Pull requests/u)).toBeVisible();
		await userEvent.keyboard("{Escape}");
	},
});
export const WaitingForReview = meta.story({
	play: async ({ canvas, userEvent }) => {
		const filter = canvas.getByRole("button", { name: "Waiting for a review" });
		await userEvent.click(filter);
		await expect(canvas.getByRole("status")).toHaveTextContent("2 of 14 people");
		await userEvent.click(filter);
		await expect(canvas.getByRole("status")).toHaveTextContent("14 people");
	},
});
export const GitHubOnly = meta.story({ args: { data: github } });
export const Phone = meta.story({
	globals: { viewport: { value: "phone390" } },
	play: async () => expectNoPageOverflow(),
});
export const GitLabOnly = meta.story({ args: { data: sample([merge]) } });
export const TwoAccounts = meta.story({
	play: async ({ canvas, userEvent }) => {
		const field = canvas.getByLabelText("Search people");
		await userEvent.type(field, "mchen");
		await expect(canvas.getByRole("status")).toHaveTextContent("1 of 14 people");
		await userEvent.clear(field);
		await userEvent.type(field, "Jo Kim");
		await expect(canvas.getByRole("status")).toHaveTextContent("2 of 14 people");
	},
});
export const NobodyActive = meta.story({ args: { data: sample(tools, 0) } });
export const ManyPeople = meta.story({ args: { data: sample(tools, 84) } });
export const Dark = meta.story({ globals: { theme: "dark" } });
export const Reflow = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async () => expectNoPageOverflow(),
});
export const ReviewsOpen = meta.story({
	parameters: { docs: isolatedDocs },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /Maya Chen · GitHub · Reviews/u }));
		const popup = await screen.findByRole("dialog");
		await expect(within(popup).getByRole("button", { name: "Copy items" })).toBeVisible();
		await expect(within(popup).getAllByRole("listitem")).toHaveLength(3);
	},
});
