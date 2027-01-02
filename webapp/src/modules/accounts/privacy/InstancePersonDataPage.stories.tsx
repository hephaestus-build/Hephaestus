import { expect, fn, screen, userEvent, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";
import { AccountRef } from "@/domain/items/AccountRef";
import { ProviderLink } from "@/domain/items/ProviderLink";
import { ApplyAlertUpdate, expectAlertUpdate } from "@/stories/alert-update";

import type { PersonDataRequest } from "@/api/types.gen";
import { Stateful } from "@/stories/stateful";
import { daysAfter, minutesBefore } from "@/stories/story-clock";

import { InstancePersonDataPage } from "./InstancePersonDataPage";

const storeNames = [
	"conversation",
	"feedback",
	"outline_document",
	"practice_result",
	"slack_message",
	"user",
	"user_preferences",
];

/** Every store of an erasure: the named ones are done, and the others have the given state. */
function stores(
	open: PersonDataRequest["stores"][number]["state"],
	done: string[] = [],
): PersonDataRequest["stores"] {
	return storeNames.map((name, index) => ({
		name,
		records: index * 700,
		state: done.includes(name) ? "DONE" : open,
	}));
}

const request = {
	id: "11111111-1111-1111-1111-111111111111",
	state: "PREVIEW",
	expiresAt: daysAfter(2),
	dataFound: true,
	stores: stores("NOT_DONE"),
	scope: {
		accountId: 42,
		accountName: "Ada Lovelace",
		identities: [{ serverId: 1, subject: "314", login: "ada" }],
	},
	externalDeliveries: [],
} satisfies PersonDataRequest;

const onErase = fn();
const onDeliver = fn();
const ready = { status: "ready", request, onDeliver, onErase } as const;

const meta = preview.meta({
	component: InstancePersonDataPage,
	render: (args) => (
		<Stateful initial={args.selection}>
			{(selection, setSelection) => (
				<InstancePersonDataPage
					{...args}
					selection={selection}
					onChange={(next) => {
						setSelection(next);
						args.onChange(next);
					}}
				/>
			)}
		</Stateful>
	),
	parameters: { layout: "padded" },
	tags: ["page"],
	args: {
		AccountRef,
		ProviderLink,
		providers: [
			{ id: 1, type: "GITLAB", serverUrl: "https://gitlab.example.com" },
			{ id: 2, type: "SLACK", serverUrl: "https://slack.com" },
		],
		selection: { accountId: "", identities: [] },
		onChange: fn(),
		onPreview: fn(),
		state: { status: "empty" },
	},
});

export const Empty = meta.story({
	play: async ({ args, canvas, userEvent: user }) => {
		await expect(canvas.getByRole("heading", { name: "No person selected" })).toBeVisible();
		const previewButton = canvas.getByRole("button", { name: "Preview data" });
		await expect(previewButton).toBeDisabled();
		await user.type(canvas.getByLabelText("Account ID"), "42");
		await expect(previewButton).toBeEnabled();
		await user.keyboard("{Enter}");
		await expect(args.onPreview).toHaveBeenCalledOnce();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("Loading preview")).toHaveAttribute("role", "status");
		// A disabled field would lose the focus of a person who pressed Enter in it.
		await expect(canvas.getByLabelText("Account ID")).toHaveAttribute("readonly");
		await expect(canvas.getByRole("button", { name: "Preview data" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

export const LoadError = meta.story({
	args: {
		state: {
			pending: false,
			status: "error",
			error: {
				status: 409,
				detail: "The supplied identities belong to different accounts.",
			},
			onRetry: fn(),
		},
	},
	render: (args) => (
		<ApplyAlertUpdate>
			{(updated) => (
				<InstancePersonDataPage {...args} state={updated ? args.state : { status: "empty" }} />
			)}
		</ApplyAlertUpdate>
	),
	play: async ({ canvas }) => {
		await expectAlertUpdate(canvas, /different accounts/u, async () =>
			userEvent.click(canvas.getByRole("button", { name: "Apply update" })),
		);
	},
});

export const ServerError = meta.story({
	args: { state: { pending: false, status: "error", error: { status: 500 }, onRetry: fn() } },
	play: async ({ canvas }) => {
		const alert = canvas.getByRole("alert");
		await expect(alert).toHaveTextContent("We could not complete the request");
		await expect(alert.closest('[role="status"]')).toBeNull();
	},
});

export const Preview = meta.story({
	args: { state: ready },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/An erasure covers 7 stores\./u)).toBeVisible();
		const identities = within(canvas.getByRole("region", { name: "Identities" }));
		await expect(identities.getByText(/^Account/u)).toHaveTextContent("Account 42: Ada Lovelace");
		await expect(
			canvas.getByText(/GitLab · https:\/\/gitlab\.example\.com: user/u),
		).toHaveTextContent("user 314, login GitLab ada");
		await expect(canvas.queryByRole("cell", { name: "slack_message" })).toBeNull();

		await userEvent.click(canvas.getByRole("button", { name: "Show 7 stores" }));
		await expect(canvas.getByRole("row", { name: "slack_message 2,800" })).toBeVisible();
		await expect(canvas.getByRole("row", { name: "conversation 0" })).toBeVisible();
		await expect(canvas.queryByRole("columnheader", { name: "State" })).toBeNull();

		await userEvent.click(canvas.getByRole("button", { name: "Erase data…" }));
		const dialog = within(await screen.findByRole("alertdialog"));
		await expect(dialog.getByText("Ada Lovelace")).toBeVisible();
		await expect(dialog.getByRole("region", { name: "Person" })).toHaveTextContent(
			"GitLab ada (GitLab · https://gitlab.example.com)",
		);
		await userEvent.type(dialog.getByLabelText(/to confirm/iu), "ERASE");
		await userEvent.click(dialog.getByRole("button", { name: "Erase data" }));
		await expect(onErase).toHaveBeenCalledWith("none");
	},
});

/** Hephaestus holds data for the ID but knows no login, so the admin compares the ID with the request. */
export const UnknownPerson = meta.story({
	args: {
		state: {
			...ready,
			request: { ...request, scope: { identities: [{ serverId: 1, subject: "314" }] } },
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(/GitLab · https:\/\/gitlab\.example\.com: user/u),
		).toHaveTextContent("user 314, login not known");
		await expect(canvas.getByText(/compare those IDs with the ones in the request/u)).toBeVisible();
	},
});

/** The identity has a typing error, so the preview matches nobody. */
export const NoDataFound = meta.story({
	args: {
		state: {
			...ready,
			request: {
				...request,
				dataFound: false,
				scope: { identities: [{ serverId: 1, subject: "341" }] },
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No data found")).toBeVisible();
		await expect(canvas.getByText("341")).toBeVisible();
	},
});

export const ProviderCopies = meta.story({
	args: {
		state: {
			...ready,
			request: {
				...request,
				externalDeliveries: [
					{
						workspaceId: 7,
						locator: "https://gitlab.example.com/acme/api/-/merge_requests/12#note_345",
						handler: "ADMINISTRATOR",
						addedAfterConfirmation: false,
					},
					{
						workspaceId: 7,
						locator:
							"slack:T12345/C123?after=1700000000.000100&question=0b1c2d3e-0000-4000-8000-000000000001",
						handler: "ADMINISTRATOR",
						addedAfterConfirmation: false,
					},
				],
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Feedback is still posted on providers")).toBeVisible();
		await expect(canvas.getByRole("link", { name: /merge_requests\/12/u })).toHaveAttribute(
			"href",
			"https://gitlab.example.com/acme/api/-/merge_requests/12#note_345",
		);
		await expect(canvas.getByText(/slack:T12345\/C123\?after=/u)).toBeVisible();
	},
});

const unresolvedCopy =
	"Feedback copy 0b1c2d3e-0000-4000-8000-000000000002 of feedback 0b1c2d3e-0000-4000-8000-000000000003: unresolved provider write. Hephaestus checks it after the erasure starts.";

/** The erasure waits for a copy whose provider write is unresolved: its step is the delivery check, not a removal. */
export const UnresolvedProviderWrite = meta.story({
	args: {
		state: {
			...ready,
			request: {
				...request,
				state: "FAILED",
				stores: stores("NOT_CONFIRMED"),
				failureCode: "EXTERNAL_COPIES_REQUIRE_REMOVAL",
				externalDeliveries: [
					{
						workspaceId: 7,
						locator: "https://gitlab.example.com/acme/api/-/merge_requests/12#note_345",
						handler: "ADMINISTRATOR",
						addedAfterConfirmation: false,
					},
					{
						workspaceId: 7,
						locator: unresolvedCopy,
						handler: "ADMINISTRATOR",
						addedAfterConfirmation: false,
					},
				],
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(unresolvedCopy)).toBeVisible();
		await expect(
			canvas.getByText(
				/If a line says that a provider write is unresolved, remove nothing for it yet\./u,
			),
		).toBeVisible();
		await expect(
			canvas.getByText(/Hephaestus checks it after you start the erasure\./u),
		).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Resume erasure…" })).toBeEnabled();
	},
});

/** Hephaestus tried to check these copies and got no answer, so the administrator looks and decides. */
export const UncheckedCopies = meta.story({
	args: {
		state: {
			...ready,
			request: {
				...request,
				state: "FAILED",
				failureCode: "EXTERNAL_COPIES_REQUIRE_REMOVAL",
				externalDeliveries: [
					{
						workspaceId: 7,
						locator:
							"feedback-copy:22222222-2222-2222-2222-222222222222?on=https://github.com/acme/api/pull/12",
						handler: "ADMINISTRATOR",
						addedAfterConfirmation: false,
					},
					{
						workspaceId: 7,
						locator: "feedback-copy:33333333-3333-3333-3333-333333333333",
						handler: "ADMINISTRATOR",
						addedAfterConfirmation: false,
					},
				],
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getAllByText(/A comment from it may still be there\./u)).toHaveLength(2);
		await expect(
			canvas.getByRole("link", { name: /^https:\/\/github\.com\/acme\/api\/pull\/12/u }),
		).toHaveAttribute("href", "https://github.com/acme/api/pull/12");
		await expect(canvas.getByText("33333333-3333-3333-3333-333333333333")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Resume erasure…" }));
		const dialog = within(await screen.findByRole("alertdialog"));
		await expect(
			dialog.getByRole("radio", { name: "I could not confirm that every copy is gone" }),
		).toBeVisible();
	},
});

/** The data is gone, and only the place that nobody confirmed still needs the administrator. */
export const PlaceAddedDuringTheErasure = meta.story({
	args: {
		state: {
			...ready,
			request: {
				...request,
				state: "FAILED",
				stores: stores("DONE"),
				failureCode: "EXTERNAL_COPIES_REQUIRE_REMOVAL",
				externalDeliveries: [
					{
						workspaceId: 7,
						locator: "https://gitlab.example.com/acme/api/-/merge_requests/12",
						handler: "ADMINISTRATOR",
						addedAfterConfirmation: false,
					},
					{
						workspaceId: 7,
						locator: "https://gitlab.example.com/acme/api/-/merge_requests/14",
						handler: "ADMINISTRATOR",
						addedAfterConfirmation: true,
					},
				],
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Data erased, new copies need your answer")).toBeVisible();
		await expect(canvas.queryByText("Erasure stopped")).not.toBeInTheDocument();
		const [confirmed, added] = canvas
			.getAllByRole("listitem")
			.filter((line) => line.textContent.includes("/merge_requests/"));
		await expect(confirmed).not.toHaveTextContent("Added after the confirmation.");
		await expect(added).toHaveTextContent("Added after the confirmation.");
		await expect(canvas.getByRole("button", { name: "Resume erasure…" })).toBeEnabled();
	},
});

const reply = "slack:T12345/D123/1700000000.000100?question=0b1c2d3e-0000-4000-8000-000000000001";

/** Hephaestus deletes its own reply; only the provider comment is the administrator's. */
export const HephaestusDeletesReplies = meta.story({
	args: {
		state: {
			...ready,
			request: {
				...request,
				externalDeliveries: [
					{
						workspaceId: 7,
						locator: "https://gitlab.example.com/acme/api/-/merge_requests/12#note_345",
						handler: "ADMINISTRATOR",
						addedAfterConfirmation: false,
					},
					{ workspaceId: 7, locator: reply, handler: "HEPHAESTUS", addedAfterConfirmation: false },
				],
			},
		},
	},
	play: async ({ canvas }) => {
		const ours = canvas.getByRole("region", { name: "Replies that Hephaestus deletes" });
		await expect(within(ours).getByText(reply)).toBeVisible();
		await expect(canvas.getByText("Feedback is still posted on providers")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Erase data…" }));
		const dialog = within(await screen.findByRole("alertdialog"));
		await expect(dialog.getByRole("radio", { name: "I removed the listed copy" })).toBeVisible();
	},
});

/** The erasure waits for changes that were being saved when it started. */
export const WaitingForEarlierChanges = meta.story({
	args: {
		state: {
			...ready,
			request: { ...request, state: "ERASING", waitingFor: "OPEN_WRITES" },
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("Waiting for earlier changes to finish", {
				selector: "[data-slot=card-title]",
			}),
		).toBeVisible();
		await expect(canvas.queryByText(/It can take up to 24 hours/u)).toBeNull();
		await expect(canvas.queryByRole("button", { name: /erasure/u })).toBeNull();
	},
});

/** The erasure waits until every delete of a reply is confirmed. */
export const WaitingForReplies = meta.story({
	args: {
		state: {
			...ready,
			request: {
				...request,
				state: "ERASING",
				waitingFor: "SLACK_REPLY_DELETION",
				stores: stores("NOT_DONE", ["practice_result"]),
				externalDeliveries: [
					{ workspaceId: 7, locator: reply, handler: "HEPHAESTUS", addedAfterConfirmation: false },
				],
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("Waiting until the replies are deleted", {
				selector: "[data-slot=card-title]",
			}),
		).toBeVisible();
		await expect(canvas.getByText(/up to 24 hours/u)).toBeVisible();
		await expect(canvas.queryByRole("button", { name: /erasure/u })).toBeNull();
	},
});

/** Hephaestus could not delete a reply, so the erasure stopped for the administrator. */
export const ReplyNotDeleted = meta.story({
	args: {
		state: {
			...ready,
			request: {
				...request,
				state: "FAILED",
				failureCode: "EXTERNAL_COPIES_REQUIRE_REMOVAL",
				stores: stores("NOT_CONFIRMED", ["practice_result"]),
				externalDeliveries: [
					{
						workspaceId: 7,
						locator: reply,
						handler: "DELETE_FAILED",
						addedAfterConfirmation: false,
					},
				],
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/Hephaestus could not delete this reply/u)).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Resume erasure…" }));
		const dialog = within(await screen.findByRole("alertdialog"));
		await expect(
			dialog.getByRole("radio", { name: "I could not confirm that every copy is gone" }),
		).toBeVisible();
	},
});

/** Each direct message with possible unconfirmed posts has one line. */
export const UnconfirmedAnswers = meta.story({
	args: {
		state: {
			...ready,
			request: {
				...request,
				state: "FAILED",
				stores: stores("NOT_CONFIRMED"),
				failureCode: "EXTERNAL_COPIES_REQUIRE_REMOVAL",
				externalDeliveries: [
					{
						workspaceId: 7,
						locator: "slack:T12345/D123?after=1700000000.000100&answers=3",
						handler: "ADMINISTRATOR",
						addedAfterConfirmation: false,
					},
					{
						workspaceId: 7,
						locator: "slack:T12345/D456?after=1700500000.000100&answers=1",
						handler: "ADMINISTRATOR",
						addedAfterConfirmation: false,
					},
				],
			},
		},
	},
	play: async ({ canvas }) => {
		const lines = canvas.getAllByText(/may still be in Slack/u);
		await expect(lines).toHaveLength(2);
		await expect(lines[0]).toHaveTextContent(
			"3 answers in the direct message D123 may still be in Slack in posts that Slack never confirmed.",
		);
		await expect(lines[1]).toHaveTextContent(
			"An answer in the direct message D456 may still be in Slack in a post that Slack never confirmed.",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Resume erasure…" }));
		const dialog = within(await screen.findByRole("alertdialog"));
		await expect(
			dialog.getByRole("radio", { name: "I could not confirm that every copy is gone" }),
		).toBeVisible();
	},
});

export const ActionRejected = meta.story({
	args: {
		state: {
			...ready,
			actionError: { status: 409, detail: "The preview scope changed." },
		},
	},
	render: (args) => (
		<ApplyAlertUpdate>
			{(updated) => <InstancePersonDataPage {...args} state={updated ? args.state : ready} />}
		</ApplyAlertUpdate>
	),
	play: async ({ canvas }) => {
		await expectAlertUpdate(canvas, /The preview scope changed/u, async () =>
			userEvent.click(canvas.getByRole("button", { name: "Apply update" })),
		);
		await expect(canvas.getByRole("button", { name: "Show 7 stores" })).toBeVisible();
	},
});

export const StartingErasure = meta.story({
	args: { state: { ...ready, pendingAction: "erase" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Starting erasure…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(canvas.getByLabelText("Account ID")).toHaveAttribute("readonly");
	},
});

export const Running = meta.story({
	args: {
		state: {
			...ready,
			request: {
				...request,
				state: "ERASING",
				stores: stores("NOT_DONE", ["feedback", "practice_result"]),
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/Done in 2 of 7 stores\./u)).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Show 7 stores" }));
		await expect(canvas.getByRole("row", { name: "feedback 700 Done" })).toBeVisible();
		await expect(canvas.getByRole("row", { name: "user 3,500 Not done yet" })).toBeVisible();
		await expect(canvas.queryByRole("button", { name: /erase/iu })).toBeNull();
		await expect(canvas.getByRole("button", { name: "Preview data" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

/** The erasure stopped after it deleted the account, so the answer has no name and no login. */
export const Failed = meta.story({
	args: {
		state: {
			...ready,
			request: {
				...request,
				state: "FAILED",
				stores: stores("NOT_CONFIRMED", ["feedback"]),
				failureCode: "STORE_ERASURE_FAILED",
				scope: { accountId: 42, identities: [{ serverId: 1, subject: "314" }] },
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/STORE_ERASURE_FAILED/u)).toBeVisible();
		await expect(canvas.getByText(/name not known/u)).toHaveTextContent(
			"Account 42: name not known",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Show 7 stores" }));
		await expect(canvas.getByRole("row", { name: "user 3,500 Not confirmed" })).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Resume erasure…" })).toBeEnabled();
	},
});

/** Data matched the person after the confirmation. Resume finds it again, so the page offers Resume as for any stop. */
export const FailedForAnIncompleteSelection = meta.story({
	args: {
		state: {
			...ready,
			request: {
				...request,
				state: "FAILED",
				stores: stores("NOT_CONFIRMED", ["feedback"]),
				failureCode: "SELECTION_INCOMPLETE",
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/SELECTION_INCOMPLETE/u)).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Resume erasure…" })).toBeEnabled();
	},
});

export const Complete = meta.story({
	args: {
		state: {
			...ready,
			request: {
				...request,
				state: "COMPLETE",
				scope: undefined,
				stores: stores("DONE"),
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Erasure complete")).toBeVisible();
		await expect(canvas.getByText(/Done in 7 of 7 stores\./u)).toBeVisible();
		await expect(canvas.queryByRole("heading", { name: "Identities" })).toBeNull();
		await expect(canvas.queryByRole("button", { name: /erase/iu })).toBeNull();
	},
});

export const Expired = meta.story({
	args: { state: { ...ready, request: { ...request, state: "EXPIRED", scope: undefined } } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/Preview again to deliver or erase/u)).toBeVisible();
		await expect(canvas.queryByRole("button", { name: /deliver/iu })).toBeNull();
		await expect(canvas.queryByRole("button", { name: /erase/iu })).toBeNull();
	},
});

/** The admin hands the preview's records to the person's own data exports, and never receives them. */
export const Deliver = meta.story({
	args: { state: ready },
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Deliver to the person" }));
		await expect(onDeliver).toHaveBeenCalledOnce();
	},
});

export const Delivering = meta.story({
	args: { state: { ...ready, pendingAction: "deliver" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: /Delivering/u })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(canvas.getByRole("button", { name: "Erase data…" })).toBeDisabled();
	},
});

export const Delivered = meta.story({
	args: { state: { ...ready, request: { ...request, deliveredAt: minutesBefore(5) } } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Delivered to the person")).toBeVisible();
		await expect(canvas.getByText(/You do not receive them/u)).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Delivered" })).toBeDisabled();
		await expect(canvas.getByRole("button", { name: "Erase data…" })).toBeEnabled();
	},
});

export const DeliveryRefused = meta.story({
	args: {
		state: {
			...ready,
			actionError: {
				status: 409,
				detail:
					"The preview names an identity that the account does not hold. Preview the account alone.",
			},
		},
	},
	play: async ({ canvas }) => {
		const refusal = canvas.getByText(/does not hold/u);
		await expect(refusal.closest('[role="status"]')).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Deliver to the person" })).toBeEnabled();
	},
});

/** A preview of identities alone has no account to deliver to. */
export const IdentitiesOnly = meta.story({
	args: {
		state: {
			...ready,
			request: { ...request, scope: { identities: [{ serverId: 1, subject: "314" }] } },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Deliver to the person" })).toBeDisabled();
		await expect(canvas.getByText(/Preview the account to deliver/u)).toBeVisible();
	},
});

export const SlackIdentity = meta.story({
	args: {
		selection: {
			accountId: "",
			identities: [
				{ inputId: "slack", serverId: "2", subject: "U12345", providerTeamId: "T12345" },
			],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByLabelText("Slack workspace ID")).toHaveValue("T12345");
		await expect(canvas.getByLabelText("Provider user ID")).toBeRequired();
		await userEvent.click(canvas.getByRole("button", { name: "Remove identity 1" }));
		await waitFor(async () =>
			expect(canvas.getByRole("button", { name: "Add provider identity" })).toHaveFocus(),
		);
	},
});

export const Narrow = meta.story({
	args: { state: ready },
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
});
