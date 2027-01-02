import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { byProvider } from "@/domain/integrations/registry";
import { PersonAccounts } from "./PersonAccounts";

function tool(provider: string) {
	const found = byProvider.get(provider);
	if (!found) {
		throw new Error(provider);
	}
	return found;
}

const github = tool("GITHUB");
const gitlab = tool("GITLAB");
const account = { structures: [], automated: false };

const meta = preview.meta({
	component: PersonAccounts,
	parameters: { layout: "padded" },
	args: {
		onChange: fn(),
		accounts: [
			{ ...account, key: "github.account.1", tool: github, login: "ada" },
			{
				...account,
				key: "gitlab.account.2",
				tool: gitlab,
				login: "ada-release-bot",
				host: "gitlab.example.org",
				automated: true,
				automatedBy: "ADMIN",
			},
		],
	},
});

/** A workspace admin marks an account as automation, and takes a mark back. */
export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Treat as automation: GitHub ada" }));
		await expect(args.onChange).toHaveBeenLastCalledWith("github.account.1", true);
		await userEvent.click(
			canvas.getByRole("button", { name: "Count as a person: GitLab ada-release-bot" }),
		);
		await expect(args.onChange).toHaveBeenLastCalledWith("gitlab.account.2", false);
	},
});

/** The tool itself says that the account is automated, so there is nothing to choose. */
export const NamedByTheTool = meta.story({
	args: {
		accounts: [
			{
				...account,
				key: "github.account.3",
				tool: github,
				login: "renovate",
				automated: true,
				automatedBy: "TOOL",
			},
		],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("GitHub says that this account is automated")).toBeVisible();
		await expect(canvas.queryByRole("button")).not.toBeInTheDocument();
	},
});

export const Saving = meta.story({ args: { pending: "github.account.1" } });

export const LongNamesPhone = meta.story({
	args: {
		accounts: [
			{
				...account,
				key: "gitlab.account.4",
				tool: gitlab,
				login: "course-ws26-team-03-realtime-collaboration-release-automation",
				host: "gitlab.lrz.de",
			},
		],
	},
	globals: { viewport: { value: "reflow" } },
});
