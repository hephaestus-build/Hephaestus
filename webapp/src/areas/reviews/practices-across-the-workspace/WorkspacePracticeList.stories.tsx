import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { seminarCourse, studioCourse } from "#screenshot-story";

import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import { totalOnly } from "@/stories/practices-across-the-workspace-story-data";

import { WorkspacePracticeList } from "./WorkspacePracticeList";

const meta = preview.meta({
	component: WorkspacePracticeList,
	parameters: { layout: "padded" },
	args: {
		search: "",
		onSearch: fn(),
		hasFilters: false,
		onReset: fn(),
		state: {
			status: "ready",
			groups: [
				{
					group: null,
					rows: [
						{
							id: "214",
							name: "State how to verify the change",
							link: (
								<InlineLink href="/w/orbit/practices/214">
									State how to verify the change
								</InlineLink>
							),
							description: "Give reviewers the steps they need to check your change.",
							split: totalOnly(7),
						},
						{
							id: "226",
							name: "Include tests with the change",
							link: (
								<InlineLink href="/w/orbit/practices/226">Include tests with the change</InlineLink>
							),
							description: "Test the new behavior in the same change.",
							split: totalOnly(null),
						},
					],
				},
			],
		},
	},
});

export const Member = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByRole("link", { name: "Include tests with the change" })).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Edit list" })).toBeNull();
		await userEvent.type(canvas.getByRole("searchbox", { name: "Search practices" }), "t");
		await expect(args.onSearch).toHaveBeenCalledWith("t");
	},
});

export const MemberPhone = meta.story({ globals: { viewport: { value: "phone390" } } });

export const Admin = meta.story({
	args: {
		actions: (
			<>
				<Button variant="outline">Edit list</Button>
				<Button>Add practice</Button>
			</>
		),
	},
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });

export const Empty = meta.story({ args: { state: { status: "ready", groups: [] } } });

export const NoMatches = meta.story({
	args: { search: "write", hasFilters: true, state: { status: "ready", groups: [] } },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Clear filters" }));
		await expect(args.onReset).toHaveBeenCalledOnce();
	},
});

export const ReadError = meta.story({
	name: "Error",
	args: { state: { status: "error", error: { status: 503 }, pending: false, onRetry: fn() } },
});

function groupsOf(course: typeof studioCourse) {
	return course.groups.map((group) => ({
		group,
		split: totalOnly(null),
		rows: course.practices
			.filter((practice) => practice.group.slug === group.slug)
			.map((practice) => ({
				id: practice.slug,
				name: practice.name,
				kind: practice.itemKind,
				link: <InlineLink href={`#${practice.slug}`}>{practice.name}</InlineLink>,
			})),
	}));
}

export const BoardsOnly = meta.story({
	args: { state: { status: "ready", groups: groupsOf(studioCourse) } },
	play: async ({ canvas }) => {
		await expect(canvas.getAllByText("Board", { exact: true }).length).toBeGreaterThan(0);
		await expect(canvas.queryByText("Pull requests", { exact: false })).not.toBeInTheDocument();
	},
});
export const DocumentsOnly = meta.story({
	args: { state: { status: "ready", groups: groupsOf(seminarCourse) } },
	globals: { viewport: { value: "phone390" } },
});
