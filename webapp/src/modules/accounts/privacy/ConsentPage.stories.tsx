import { expect, fn, screen, userEvent, within } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow } from "@/stories/reflow";
import { Stateful } from "@/stories/stateful";
import { expectGenuinelyDisabled } from "@/test/controls";

import { WORDING_VERSION } from "./consent-wording-version";
import { ConsentPage, type ConsentPageProps, type ConsentSubmission } from "./ConsentPage";

const notice = {
	completed: false,
	noticeVersion: WORDING_VERSION,
	participateInResearch: false,
	researchOrganization: "the Technical University of Munich (AET)",
};
const ready = {
	status: "ready",
	notice,
	submission: { status: "idle" },
	onSubmit: fn(),
} satisfies ConsentPageProps["state"];

const meta = preview.meta({
	component: ConsentPage,
	tags: ["page"],
	args: { state: ready, onSignOut: fn(), onReload: fn() },
	parameters: { layout: "fullscreen" },
});

async function acceptTerms() {
	await userEvent.click(await screen.findByRole("checkbox", { name: /terms of use/iu }));
}

async function answer(name: RegExp) {
	await userEvent.click(screen.getByRole("radio", { name }));
}

/**
 * Renders the idle page and moves to `outcome` on submit. A static `saving` state would leave
 * Continue disabled by the unanswered question rather than by the write, so the disabled assertions
 * would pass on a component that never disables anything.
 */
function AfterSubmit({ outcome, ...args }: ConsentPageProps & { outcome: ConsentSubmission }) {
	const { state } = args;
	if (state.status !== "ready") {
		return <ConsentPage {...args} />;
	}
	return (
		<Stateful<ConsentSubmission> initial={{ status: "idle" }}>
			{(submission, setSubmission) => (
				<ConsentPage
					{...args}
					state={{
						...state,
						submission,
						onSubmit: (choice) => {
							state.onSubmit(choice);
							setSubmission(outcome);
						},
					}}
				/>
			)}
		</Stateful>
	);
}

export const Default = meta.story({
	play: async () => {
		await expectGenuinelyDisabled(await screen.findByRole("button", { name: "Save and continue" }));
		await expect(screen.getByRole("radio", { name: /Yes, allow research use/u })).not.toBeChecked();
		await expect(
			screen.getByRole("radio", { name: /keep my data out of research/u }),
		).not.toBeChecked();
		await expect(screen.getByText(/Two things first: accept the terms/u)).toBeVisible();
		// Reading either document must preserve the unsaved choices on this page.
		const legal = within(screen.getByRole("navigation", { name: "Legal" }));
		for (const [name, path] of [
			["Privacy", "/privacy"],
			["Imprint", "/imprint"],
		] as const) {
			const link = legal.getByRole("link", { name: `${name} (opens in a new tab)` });
			await expect(link).toHaveAttribute("href", path);
			await expect(link).toHaveAttribute("target", "_blank");
		}
		const intro = screen.getByText(/^I am Hephaestus\./u);
		await expect(intro).toBeVisible();
		await expect(intro.textContent).not.toMatch(/\bConversation\b|\bmentor\b/iu);
		// Facts are grouped: the sentence sits under its term, indented past the chip.
		const term = screen.getByText("What it reads");
		const detail = screen.getByText(/Your work in the tools your project connects/u);
		await expect(detail.getBoundingClientRect().top).toBeGreaterThan(
			term.getBoundingClientRect().bottom - 1,
		);
		await expect(detail.getBoundingClientRect().left).toBeGreaterThan(
			term.getBoundingClientRect().left,
		);
	},
});

/**
 * The first layer already names the controller, the area of research, the data and what withdrawal
 * cannot undo. “What this means” opens the longer layer.
 */
export const WhatThisMeansOpen = meta.story({
	play: async () => {
		const summary = await screen.findByText(/may use your data for research/u);
		await expect(summary).toHaveTextContent(notice.researchOrganization);
		await expect(summary).toHaveTextContent(/benchmarks and evaluation datasets/u);
		const trigger = screen.getByRole("button", { name: "What this means" });
		await expect(trigger).toHaveAttribute("aria-expanded", "false");
		await userEvent.click(trigger);
		await expect(trigger).toHaveAttribute("aria-expanded", "true");
		await expect(screen.getByText("Datasets and benchmarks")).toBeVisible();
	},
});

export const TermsAcceptedOnly = meta.story({
	play: async () => {
		await acceptTerms();
		await expectGenuinelyDisabled(screen.getByRole("button", { name: "Save and continue" }));
		await expect(screen.getByText("Answer the research question to continue.")).toBeVisible();
	},
});

export const BothAnswered = meta.story({
	play: async () => {
		await acceptTerms();
		await answer(/Yes, allow research use/u);
		await expect(screen.getByRole("button", { name: "Save and continue" })).toBeEnabled();
		await expect(
			screen.getByText("You can change your research answer later in your settings."),
		).toBeVisible();
		await expect(screen.getByText("That is everything. You can get to work.")).toBeVisible();
	},
});

/**
 * A deployment can land while this page is open. The wording comes from this bundle, so a version the
 * server has moved past must not be answered — accepting it would record terms nobody was shown.
 */
export const NoticeChangedUnderneath = meta.story({
	args: { state: { ...ready, notice: { ...notice, noticeVersion: `${WORDING_VERSION}-next` } } },
	play: async () => {
		await expect(await screen.findByRole("button", { name: "Reload" })).toBeVisible();
		await expect(screen.queryByRole("checkbox")).toBeNull();
		await expect(screen.queryByRole("button", { name: "Save and continue" })).toBeNull();
	},
});

/** No research on this deployment, so the question is not asked and the terms alone complete setup. */
export const NoResearchProgramme = meta.story({
	args: {
		state: { ...ready, notice: { ...notice, researchOrganization: undefined } },
	},
	play: async () => {
		await expectGenuinelyDisabled(await screen.findByRole("button", { name: "Save and continue" }));
		await expect(screen.queryByRole("radiogroup")).toBeNull();
		await acceptTerms();
		await expect(screen.getByRole("button", { name: "Save and continue" })).toBeEnabled();
	},
});

export const Submitting = meta.story({
	render: (args) => <AfterSubmit {...args} outcome={{ status: "saving" }} />,
	play: async () => {
		await acceptTerms();
		await answer(/Yes, allow research use/u);
		await userEvent.click(screen.getByRole("button", { name: "Save and continue" }));
		await expect(screen.getByRole("button", { name: "Saving…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expectGenuinelyDisabled(screen.getByRole("button", { name: "Sign out" }));
	},
});

export const SubmitFailed = meta.story({
	render: (args) => <AfterSubmit {...args} outcome={{ status: "error" }} />,
	play: async ({ canvas }) => {
		await acceptTerms();
		await answer(/keep my data out of research/u);
		await userEvent.click(screen.getByRole("button", { name: "Save and continue" }));
		await expect(canvas.getByRole("alert")).toHaveTextContent(/were not saved/iu);
		await expect(screen.getByRole("button", { name: "Save and continue" })).toBeEnabled();
	},
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });

export const FailedToLoad = meta.story({
	args: { state: { pending: false, status: "error", error: new Error("offline"), onRetry: fn() } },
	play: async () => {
		await expect(await screen.findByRole("button", { name: "Retry" })).toBeVisible();
		await expect(screen.queryByRole("checkbox")).toBeNull();
	},
});

export const Narrow = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await acceptTerms();
		await answer(/Yes, allow research use/u);
		await expectNoPageOverflow();
	},
});

/** One long word in the organization's name wraps in the question, in both answers and in the details. */
export const LongOrganizationOnAPhone = meta.story({
	args: {
		state: {
			...ready,
			notice: { ...notice, researchOrganization: "Forschungsgemeinschaft".repeat(3) },
		},
	},
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await userEvent.click(await screen.findByRole("button", { name: "What this means" }));
		await expectNoPageOverflow();
	},
});

export const Dark = meta.story({
	globals: { theme: "dark" },
	play: async () => {
		await acceptTerms();
		await answer(/Yes, allow research use/u);
		await expect(screen.getByRole("radio", { name: /Yes, allow research use/u })).toBeChecked();
	},
});
