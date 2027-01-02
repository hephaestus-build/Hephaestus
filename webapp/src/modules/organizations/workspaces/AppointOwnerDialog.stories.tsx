import { expect, fn, screen, userEvent } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { candidateLabels } from "@/modules/organizations/workspaces/candidate-labels";
import { DialogExample } from "@/stories/DialogExample";
import { exampleReference } from "@/stories/integrations/test-data";

import { AppointOwnerDialog, type OwnerCandidate } from "./AppointOwnerDialog";

const candidates: OwnerCandidate[] = [
	{
		accountId: "11",
		name: "Ada Lovelace",
		identities: [
			exampleReference({ kind: "account", provider: "GITHUB", id: "1", nativeLabel: "ada" }),
		],
		role: "Admin",
	},
	{
		accountId: "12",
		name: "Grace Hopper",
		identities: [
			exampleReference({ kind: "account", provider: "GITHUB", id: "2", nativeLabel: "grace" }),
			exampleReference({ kind: "account", provider: "GITLAB", id: "3", nativeLabel: "ghopper" }),
		],
		role: "Member",
	},
];

const meta = preview.meta({
	component: AppointOwnerDialog,
	render: (args) => (
		<DialogExample onOpenChange={args.onOpenChange}>
			{({ open, onOpenChange }) => (
				<AppointOwnerDialog
					{...args}
					workspace={open ? args.workspace : null}
					onOpenChange={onOpenChange}
				/>
			)}
		</DialogExample>
	),
	parameters: { docs: isolatedDocs, layout: "centered" },
	args: {
		identityLabels: candidateLabels,
		workspace: { workspaceSlug: "lab", displayName: "Lab" },
		candidates,
		state: { status: "ready" },
		search: "",
		onSearchChange: fn(),
		pending: false,
		onOpenChange: fn(),
		onConfirm: fn(),
	},
});

/** Nothing is chosen at first, so the appointment waits for a member. */
export const Default = meta.story({
	play: async ({ args }) => {
		await expect(
			await screen.findByRole("dialog", { name: "Appoint an owner of Lab" }),
		).toBeVisible();
		await expect(screen.getByRole("button", { name: "Appoint owner" })).toBeDisabled();
		await userEvent.click(screen.getByRole("radio", { name: /Grace Hopper/u }));
		await userEvent.click(screen.getByRole("button", { name: "Make Grace Hopper the owner" }));
		await expect(args.onConfirm).toHaveBeenCalledWith("12");
	},
});

/** More members can become the owner than the list shows, so it says to search. */
export const MoreThanListed = meta.story({
	args: { unlisted: 18 },
	play: async () => {
		await screen.findByRole("dialog");
		await expect(screen.getAllByRole("radio")).toHaveLength(2);
		await expect(screen.getByText(/18 more members are not listed/u)).toBeVisible();
	},
});

export const Loading = meta.story({
	args: { candidates: [], state: { status: "loading" } },
	play: async () => {
		await screen.findByRole("dialog");
		await expect(await screen.findByText("Loading members")).toHaveAttribute("role", "status");
		await expect(screen.getByRole("button", { name: "Appoint owner" })).toBeDisabled();
	},
});

/** No current member has an active account, so nobody can become the owner. */
export const Empty = meta.story({
	args: { candidates: [] },
	play: async () => {
		await screen.findByRole("dialog");
		await expect(screen.getByText("No member can become the owner")).toBeVisible();
	},
});

export const EmptySearch = meta.story({
	args: { candidates: [], search: "zed" },
	play: async () => {
		await screen.findByRole("dialog");
		await expect(screen.getByText("No member matches your search")).toBeVisible();
	},
});

/** The members could not be read: none is listed, and Retry asks again. */
export const LoadError = meta.story({
	args: {
		candidates: [],
		state: { status: "error", error: { status: 503 }, onRetry: fn(), pending: false },
	},
	play: async ({ args }) => {
		await screen.findByRole("dialog");
		await expect(screen.getByText("We could not load the members")).toBeVisible();
		await expect(screen.queryByRole("radio")).not.toBeInTheDocument();
		await userEvent.click(screen.getByRole("button", { name: "Retry" }));
		await expect(args.state.status === "error" && args.state.onRetry).toHaveBeenCalled();
	},
});

/** Someone appointed an owner first: the server refuses, and the dialog says why. */
export const Refused = meta.story({
	args: { errorMessage: "Lab has an owner. Its owners decide who else becomes an owner." },
	play: async () => {
		await screen.findByRole("dialog");
		await expect(screen.getByText(/Lab has an owner/u)).toBeVisible();
	},
});

export const Pending = meta.story({
	args: { pending: true },
	play: async () => {
		await screen.findByRole("dialog");
		for (const radio of screen.getAllByRole("radio")) {
			await expect(radio).toHaveAttribute("data-disabled");
		}
	},
});
