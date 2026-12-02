import type { Meta, StoryObj } from "@storybook/react-vite";
import { useEffect, useState } from "react";
import { expect, fn, userEvent, waitFor } from "storybook/test";

import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { pageBridge } from "@/lib/page-tools/bridge";
import {
	applyPageProposal,
	type PagePlace,
	pageSaved,
	revertPageTools,
	type StagedValue,
} from "@/lib/page-tools/page-proposal";
import { nextFrame } from "@/test/async";

import { PageProposal, type PageProposalState } from "./PageProposal";

const SAVE = { label: "Save", confirm: "Saves your profile for everyone in the workspace." };

const meta = {
	component: PageProposal,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		pageName: "User settings",
		values: [
			{ ref: "c3", control: "Display name", value: "Ada Lovelace" },
			{ ref: "c7", control: "Weekly digest", value: "On" },
		],
		save: SAVE,
		state: { status: "applied", onRevert: fn() },
	},
	decorators: [
		(Story) => (
			<div className="max-w-md">
				<Story />
			</div>
		),
	],
} satisfies Meta<typeof PageProposal>;

export default meta;
type Story = StoryObj<typeof meta>;

/** Hephaestus is putting the values on the page. Nothing lists yet. */
export const Pending: Story = {
	args: { state: { status: "pending" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent("Filling in User settings…");
		await expect(canvas.queryByRole("button", { name: "Revert" })).toBeNull();
	},
};

/**
 * The values are on the page and nothing is saved. The person presses the page's own Save, or
 * Revert. The proposal has no button that saves.
 */
export const Applied: Story = {
	play: async ({ args, canvas }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent(
			"Filled in on User settings. Nothing is saved yet.",
		);
		await expect(canvas.getAllByRole("term").map((term) => term.textContent)).toStrictEqual([
			"Display name",
			"Weekly digest",
		]);
		await expect(
			canvas.getByText((_, element) => element?.textContent.startsWith("Press ") === true, {
				selector: "p",
			}),
		).toHaveTextContent("Press Save yourself. Saves your profile for everyone in the workspace.");
		await expect(canvas.getAllByRole("button").map((button) => button.textContent)).toStrictEqual([
			"Revert",
		]);
		await userEvent.click(canvas.getByRole("button", { name: "Revert" }));
		if (args.state.status === "applied") {
			await expect(args.state.onRevert).toHaveBeenCalledOnce();
		}
	},
};

/** Revert puts the page back; the list stays as the record of what was there. */
export const Reverted: Story = {
	args: { state: { status: "reverted" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent("Put back on User settings.");
		await expect(canvas.queryByRole("button")).toBeNull();
		await expect(canvas.queryByText(/yourself/u)).toBeNull();
	},
};

/** The person had left the page: nothing went on any page, and a link leads back. */
export const MovedOn: Story = {
	args: {
		state: {
			status: "moved-on",
			pageLink: <a href="/settings">Go back to User settings</a>,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent(
			"You left User settings before the answer came, so nothing was filled in.",
		);
		await expect(canvas.queryByRole("term")).toBeNull();
		await expect(canvas.queryByText("Ada Lovelace")).toBeNull();
		await expect(canvas.getByRole("link", { name: "Go back to User settings" })).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Revert" })).toBeNull();
	},
};

/** The person's save succeeded, so Revert is gone: the undo is now the page's own. */
export const Saved: Story = {
	args: { state: { status: "saved" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent("Saved on User settings.");
		await expect(canvas.queryByRole("button", { name: "Revert" })).toBeNull();
	},
};

/** The save failed: the values stay on the page, and so does Revert. */
export const SaveFailed: Story = {
	args: { state: { status: "save-failed", onRevert: fn() } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent(
			"Not saved. The values are still on User settings.",
		);
		await expect(canvas.getByRole("button", { name: "Revert" })).toBeEnabled();
	},
};

const HERE: PagePlace = { path: "/settings", workspaceSlug: "acme" };

/** The page tools' ref of the control with this label, as a snapshot names it. */
async function refOf(label: string): Promise<string> {
	const { agent } = await pageBridge();
	return agent.snapshot().find((entry) => entry.label === label)?.ref ?? label;
}

function shown(staged: readonly StagedValue[]) {
	return staged.map(({ ref, label, value }) => ({
		ref,
		control: label ?? ref,
		value: String(value),
	}));
}

/**
 * A page with real controls and the proposals that Hephaestus sends for it, one after the other:
 * the first fills in Display name, and once the person saved, the second fills in Pronouns. `save`
 * stands for the page's write.
 */
function ProposalsOnAPage({ save }: { save: () => Promise<void> }) {
	const [values, setValues] = useState<readonly StagedValue[]>([]);
	const [state, setState] = useState<PageProposalState>({ status: "pending" });
	const [round, setRound] = useState(0);
	const [saving, setSaving] = useState(false);

	useEffect(() => {
		let current = true;
		const propose = async () => {
			const label = round === 0 ? "Display name" : "Pronouns";
			const value = round === 0 ? "Ada Lovelace" : "she/her";
			const result = await applyPageProposal(
				{ place: HERE, values: [{ ref: await refOf(label), key: "value", value }] },
				() => HERE,
			);
			if (current && result.status === "applied") {
				setValues(result.staged);
				setState({
					status: "applied",
					onRevert: () => {
						void revert();
					},
				});
			}
		};
		const revert = async () => {
			await revertPageTools();
			setState({ status: "reverted" });
		};
		void propose();
		return () => {
			current = false;
		};
	}, [round]);

	const saved = async () => {
		await pageSaved();
		setSaving(false);
		setState({ status: "saved" });
		setRound((each) => each + 1);
	};
	const revertAfterFailure = async () => {
		await revertPageTools();
		setState({ status: "reverted" });
	};
	// A failed save keeps the history, so Revert still puts the values back.
	const failed = () => {
		setSaving(false);
		setState({
			status: "save-failed",
			onRevert: () => {
				void revertAfterFailure();
			},
		});
	};
	const onSave = async () => {
		setSaving(true);
		await save().then(saved, failed);
	};

	return (
		<div className="flex flex-col gap-4">
			<form
				aria-label="Profile"
				className="flex flex-col gap-2"
				onSubmit={(event) => {
					event.preventDefault();
					void onSave();
				}}
			>
				<Input aria-label="Display name" defaultValue="Ada" />
				<Input aria-label="Pronouns" defaultValue="" />
				<div>
					<Button type="submit" pending={saving} data-agent-confirm={SAVE.confirm}>
						Save
					</Button>
				</div>
			</form>
			<PageProposal
				key={round}
				pageName="User settings"
				values={shown(values)}
				save={SAVE}
				state={state}
			/>
		</div>
	);
}

function field(canvas: { getByRole: (role: string, options: { name: string }) => HTMLElement }) {
	return (name: string) => {
		const element = canvas.getByRole("textbox", { name });
		if (!(element instanceof HTMLInputElement)) {
			throw new TypeError(`${name} is not an input`);
		}
		return element;
	};
}

/** A save that the server takes, a frame after the press. */
async function saveSucceeds() {
	await nextFrame();
}

/**
 * The person keeps the first proposal and presses Save. The second proposal fills in Pronouns, and
 * Revert puts back only that: the saved name stays.
 */
export const RevertAfterASave: Story = {
	render: () => <ProposalsOnAPage save={saveSucceeds} />,
	play: async ({ canvas }) => {
		const input = field(canvas);
		await waitFor(async () => expect(input("Display name").value).toBe("Ada Lovelace"));
		// The value is on the control before the proposal resolves, so Save waits for its status.
		await waitFor(async () =>
			expect(canvas.getByRole("status")).toHaveTextContent(
				"Filled in on User settings. Nothing is saved yet.",
			),
		);
		await userEvent.click(canvas.getByRole("button", { name: "Save" }));
		await waitFor(async () => expect(input("Pronouns").value).toBe("she/her"));
		await waitFor(async () =>
			expect(canvas.getByRole("status")).toHaveTextContent(
				"Filled in on User settings. Nothing is saved yet.",
			),
		);

		await userEvent.click(canvas.getByRole("button", { name: "Revert" }));

		await waitFor(async () => expect(input("Pronouns").value).toBe(""));
		await expect(input("Display name").value).toBe("Ada Lovelace");
		await waitFor(async () =>
			expect(canvas.getByRole("status")).toHaveTextContent("Put back on User settings."),
		);
	},
};

/** The save fails: the values stay, Revert stays, and it still puts the page back. */
export const RevertAfterAFailedSave: Story = {
	render: () => (
		<ProposalsOnAPage
			save={async () => {
				throw new Error("The server refused the save.");
			}}
		/>
	),
	play: async ({ canvas }) => {
		const input = field(canvas);
		await waitFor(async () => expect(input("Display name").value).toBe("Ada Lovelace"));
		// The value is on the control before the proposal resolves, so Save waits for its status.
		await waitFor(async () =>
			expect(canvas.getByRole("status")).toHaveTextContent(
				"Filled in on User settings. Nothing is saved yet.",
			),
		);
		await userEvent.click(canvas.getByRole("button", { name: "Save" }));
		await waitFor(async () =>
			expect(canvas.getByRole("status")).toHaveTextContent(
				"Not saved. The values are still on User settings.",
			),
		);
		await expect(input("Display name").value).toBe("Ada Lovelace");

		await userEvent.click(canvas.getByRole("button", { name: "Revert" }));

		await waitFor(async () => expect(input("Display name").value).toBe("Ada"));
		await waitFor(async () =>
			expect(canvas.getByRole("status")).toHaveTextContent("Put back on User settings."),
		);
	},
};
