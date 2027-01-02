import { expect, fn, userEvent } from "storybook/test";
import preview from "#.storybook/preview";
import type { OrganizationView } from "@/api/types.gen";
import { OrganizationsCard } from "./OrganizationsCard";

const first = {
	id: 1,
	name: "Central",
	host: "central.example.org",
	state: "ACTIVE",
	first: true,
	version: 0,
} satisfies OrganizationView;
const school = {
	id: 2,
	name: "North College",
	host: "north.example.org",
	state: "ACTIVE",
	first: false,
	version: 0,
} satisfies OrganizationView;
const ready = {
	status: "ready",
	organizations: [first, school],
	hasMore: false,
	isLoadingMore: false,
	onLoadMore: fn(),
} as const;
const meta = preview.meta({
	component: OrganizationsCard,
	args: {
		state: { ...ready, organizations: [first, school] },
		onAdd: fn(),
		onChangeFirst: fn(),
		onSelect: fn(),
		onEmergencyAccess: fn(),
	},
	parameters: { layout: "padded" },
});
export const Organizations = meta.story({
	play: async ({ canvas, args }) => {
		await expect(canvas.getByText("central.example.org")).toBeVisible();
		await userEvent.click(
			canvas.getByRole("button", { name: "First administrator for North College" }),
		);
		await expect(args.onChangeFirst).toHaveBeenCalledWith(school);
	},
});
export const EmergencyAccess = meta.story({
	play: async ({ canvas, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Emergency access · North College" }));
		await expect(args.onEmergencyAccess).toHaveBeenCalledWith(school);
	},
});
export const FirstHost = meta.story({
	args: { state: { ...ready, organizations: [first] } },
	play: async ({ canvas, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Add organization" }));
		await expect(args.onAdd).toHaveBeenCalledOnce();
	},
});
export const Loading = meta.story({ args: { state: { status: "loading" } } });
export const Unavailable = meta.story({
	args: {
		state: { status: "error", error: new Error("Unavailable"), pending: false, onRetry: fn() },
	},
});
export const Empty = meta.story({ args: { state: { ...ready, organizations: [] } } });
export const NextPage = meta.story({
	args: { state: { ...ready, organizations: [first, school], hasMore: true, isLoadingMore: true } },
});
export const RefreshFailed = meta.story({
	args: {
		state: {
			...ready,
			organizations: [first, school],
			refreshFailure: { error: new Error("Refresh failed"), pending: false, onRetry: fn() },
		},
	},
});
export const CheckingAdministrator = meta.story({ args: { checkingId: school.id } });
export const Inactive = meta.story({
	play: async ({ canvas, args }) => {
		await expect(canvas.queryByRole("button", { name: "Suspend · Central" })).toBeNull();
		await expect(canvas.queryByRole("button", { name: "Change address · Central" })).toBeNull();
		await expect(
			canvas.queryByRole("button", { name: "Change address · East College" }),
		).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Resume · North College" }));
		await expect(args.onSelect).toHaveBeenCalledWith(expect.objectContaining({ id: 2 }), "RESUME");
		await userEvent.click(canvas.getByRole("button", { name: "Cancel erasure · East College" }));
		await expect(args.onSelect).toHaveBeenCalledWith(
			expect.objectContaining({ id: 3 }),
			"CANCEL_ERASURE",
		);
	},
	args: {
		state: {
			...ready,
			organizations: [
				first,
				{ ...school, state: "SUSPENDED" },
				{
					...school,
					id: 3,
					name: "East College",
					host: "east.example.org",
					state: "ERASING",
					eraseAfter: new Date("2027-01-31T12:00:00Z"),
				},
			],
		},
	},
});
export const Add = meta.story({
	args: {
		enrollment: {
			action: { mode: "create", onCreate: fn() },
			onCancel: fn(),
			pending: false,
			onLookup: fn(),
		},
	},
});
