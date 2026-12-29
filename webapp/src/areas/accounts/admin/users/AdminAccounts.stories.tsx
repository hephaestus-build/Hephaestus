import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { story } from "#screenshot-story";
import type { AdminAccountView } from "@/api/types.gen";
import { ManageButton } from "@/components/patterns/page/ManagePage";
import { expectNoPageOverflow } from "@/stories/reflow";
import { Stateful } from "@/stories/stateful";
import { AdminAccounts } from "./AdminAccounts";

const { alex, ines, theo, lea } = story.people;
const rows = [alex, ines, theo, lea].map(({ name, id, login }): AdminAccountView => ({
	id,
	displayName: name,
	primaryEmail: `${login}@orbit.example`,
	appRole: id === ines.id ? "APP_ADMIN" : "USER",
	status: id === lea.id ? "BLOCKED" : "ACTIVE",
}));
const ready = {
	status: "ready" as const,
	rows,
	total: rows.length,
	hasMore: false,
	isLoadingMore: false,
	onLoadMore: fn(),
};

const meta = preview.meta({
	component: AdminAccounts,
	args: {
		state: ready,
		search: {},
		onSearchChange: fn(),
		currentUserId: ines.id,
		manage: <ManageButton render={<a href="/admin/people/manage" />} />,
	},
	render: (args) => (
		<Stateful initial={args.search}>
			{(search, setSearch) => (
				<AdminAccounts
					{...args}
					search={search}
					onSearchChange={(next) => {
						args.onSearchChange(next);
						setSearch(next);
					}}
				/>
			)}
		</Stateful>
	),
});

export const Directory = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.queryByRole("button", { name: /^Actions for/u })).not.toBeInTheDocument();
		await userEvent.click(canvas.getByRole("radio", { name: "Instance admins 1" }));
		await expect(args.onSearchChange).toHaveBeenLastCalledWith({ group: "admins" });
		await expect(canvas.getByRole("rowheader", { name: /Ines Okafor/u })).toBeVisible();
		await expect(canvas.queryByText(alex.name)).not.toBeInTheDocument();
		await userEvent.click(canvas.getByRole("button", { name: "Reset" }));
		await expect(canvas.getByText(alex.name)).toBeVisible();
	},
});
export const MoreAccounts = meta.story({
	args: { state: { ...ready, hasMore: true, total: 30 } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("radio", { name: "Instance admins" })).toBeVisible();
	},
});
export const Loading = meta.story({ args: { state: { status: "loading" } } });
export const Empty = meta.story({ args: { state: { ...ready, rows: [], total: 0 } } });
export const Unavailable = meta.story({
	args: { state: { status: "error", error: { status: 503 }, onRetry: fn(), pending: false } },
});
export const OnAPhone = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});
export const AtNight = meta.story({ globals: { theme: "dark" } });
