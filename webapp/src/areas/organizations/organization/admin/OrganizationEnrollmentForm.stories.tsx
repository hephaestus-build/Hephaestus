import { expect, fn, userEvent } from "storybook/test";
import preview from "#.storybook/preview";
import { deferred } from "@/test/async";
import { OrganizationEnrollmentForm } from "./OrganizationEnrollmentForm";

const candidate = { username: "ada", name: "Ada Lovelace", subject: "631" };
const assignment = {
	mode: "assign",
	organization: {
		id: 2,
		name: "North College",
		host: "north.example.org",
		state: "ACTIVE",
		first: false,
		version: 0,
	},
	server: { type: "GITLAB", baseUrl: "https://gitlab.example.org" },
	onAssign: fn(),
} as const;

const meta = preview.meta({
	component: OrganizationEnrollmentForm,
	args: {
		action: { mode: "create", onCreate: fn() },
		onCancel: fn(),
		pending: false,
		onLookup: fn(async () => candidate),
	},
	parameters: { layout: "padded" },
});
export const NewOrganization = meta.story({
	play: async ({ canvas, args }) => {
		await userEvent.type(canvas.getByLabelText("Organization name"), "North College");
		await userEvent.type(canvas.getByLabelText("Host name"), "north.example.org");
		await expect(
			canvas.getByText("https://north.example.org/api/login/oauth2/code/github"),
		).toBeVisible();
		await userEvent.type(canvas.getByLabelText("Client ID"), "example");
		await userEvent.type(canvas.getByLabelText("Client secret"), "test-secret");
		await userEvent.type(canvas.getByLabelText("Username"), "ada");
		await userEvent.click(canvas.getByRole("button", { name: "Find account" }));
		await expect(await canvas.findByText("Ada Lovelace")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Create organization" }));
		if (args.action.mode === "create") {
			await expect(args.action.onCreate).toHaveBeenCalledWith(
				expect.objectContaining({
					firstAdminSubject: "631",
					host: "north.example.org",
					name: "North College",
				}),
			);
		}
	},
});
export const ChangeAdministrator = meta.story({
	args: { action: assignment },
	play: async ({ canvas, args }) => {
		const user = canvas.getByLabelText("Username");
		await userEvent.type(user, "ada");
		await userEvent.click(canvas.getByRole("button", { name: "Find account" }));
		await expect(await canvas.findByText("Ada Lovelace")).toBeVisible();
		await userEvent.type(user, "2");
		await expect(canvas.queryByText("Ada Lovelace")).not.toBeInTheDocument();
		await expect(canvas.getByRole("button", { name: "Change administrator" })).toBeDisabled();
		await userEvent.clear(user);
		await userEvent.type(user, "ada");
		await userEvent.click(canvas.getByRole("button", { name: "Find account" }));
		await userEvent.click(await canvas.findByRole("button", { name: "Change administrator" }));
		if (args.action.mode === "assign") {
			await expect(args.action.onAssign).toHaveBeenCalledWith("631");
		}
	},
});
export const OpenIdConnect = meta.story({
	args: {
		action: {
			...assignment,
			server: { type: "OIDC", baseUrl: "https://login.example.org/realms/north" },
		},
	},
	play: async ({ canvas, args }) => {
		await userEvent.type(canvas.getByLabelText("Subject"), "account-5");
		await userEvent.click(canvas.getByRole("button", { name: "Change administrator" }));
		if (args.action.mode === "assign") {
			await expect(args.action.onAssign).toHaveBeenCalledWith("account-5");
		}
	},
});
export const Checking = meta.story({
	args: { action: assignment, onLookup: fn(async () => deferred<never>().promise) },
	play: async ({ canvas }) => {
		await userEvent.type(canvas.getByLabelText("Username"), "ada");
		await userEvent.click(canvas.getByRole("button", { name: "Find account" }));
		await expect(canvas.getByRole("button", { name: "Change administrator" })).toBeDisabled();
	},
});
export const LookupFailed = meta.story({
	args: {
		action: assignment,
		onLookup: fn(async () => {
			throw new Error("Not found");
		}),
	},
	play: async ({ canvas }) => {
		await userEvent.type(canvas.getByLabelText("Username"), "ada");
		await userEvent.click(canvas.getByRole("button", { name: "Find account" }));
		await expect(await canvas.findByRole("alert")).toBeVisible();
	},
});
export const Saving = meta.story({ args: { pending: true } });
export const CreationFailed = meta.story({
	args: { error: "Choose a host that is separate from the other organizations’ passkey domains." },
});
