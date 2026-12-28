import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { LEGAL_PAGE_TITLES, type LegalPageId } from "@/areas/site/lib/legal";
import { HOME_BACK_PARENT, PageBack } from "@/components/patterns/details/PageBack";
import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";

import { LegalPage, type LegalContentState } from "./LegalPage";

const OPERATOR_IMPRINT = `Information in accordance with § 5 DDG — German Digital Services Act.

## Publisher

Example Software GmbH  \nMusterstraße 1  \n12345 Musterstadt, Germany

## Responsible for Content

Erika Mustermann  \nMusterstraße 1  \n12345 Musterstadt, Germany
`;

const OPERATOR_PRIVACY = `# Privacy Statement

Example Software GmbH operates this Hephaestus deployment.

## 1. Controller

Example Software GmbH  \nMusterstraße 1, 12345 Musterstadt, Germany

## 7. Third-Country Transfers

Recipients in the U.S. are DPF-certified under Art. 45(3) GDPR; SCCs under Art. 46(2)(c) GDPR serve as a fall-back.
`;

const DISCLAIMER_IMPRINT = `# Imprint not configured

This Hephaestus instance has been deployed without its own legal pages.

The operator is legally required under § 5 DDG to identify itself and cannot rely on this fallback.
`;

const DISCLAIMER_PRIVACY = `# Privacy statement not configured

This Hephaestus instance has been deployed without its own legal pages. The operator remains the controller under Art. 4(7) GDPR and owes a transparent privacy statement (Art. 13 / 14 GDPR).
`;

type FixtureKey = "override" | "disclaimer";
const FIXTURES: Record<FixtureKey, Record<LegalPageId, string>> = {
	override: {
		imprint: OPERATOR_IMPRINT,
		privacy: OPERATOR_PRIVACY,
	},
	disclaimer: {
		imprint: DISCLAIMER_IMPRINT,
		privacy: DISCLAIMER_PRIVACY,
	},
};

const ready = (key: FixtureKey, page: LegalPageId): LegalContentState => ({
	status: "ready",
	content: { markdown: FIXTURES[key][page], source: key },
});

const meta = preview.meta({
	component: LegalPage,
	tags: ["page"],
	parameters: {
		layout: "fullscreen",
	},
	decorators: [withStandardPage],
	args: { back: <PageBack parent={HOME_BACK_PARENT} /> },
	argTypes: {
		back: { control: false },
		state: {
			control: false,
		},
	},
});

export const OperatorImprint = meta.story({
	args: { title: LEGAL_PAGE_TITLES.imprint, state: ready("override", "imprint") },
});

export const OperatorPrivacy = meta.story({
	args: { title: LEGAL_PAGE_TITLES.privacy, state: ready("override", "privacy") },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 1 })).toHaveTextContent("Privacy notice");
		await expect(
			canvas.getByRole("heading", { level: 2, name: "Privacy Statement" }),
		).toBeVisible();
	},
});

export const DisclaimerImprint = meta.story({
	args: { title: LEGAL_PAGE_TITLES.imprint, state: ready("disclaimer", "imprint") },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent(
			"has not published its own legal pages",
		);
	},
});

export const DisclaimerPrivacy = meta.story({
	args: { title: LEGAL_PAGE_TITLES.privacy, state: ready("disclaimer", "privacy") },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent(
			"has not published its own legal pages",
		);
	},
});

export const Loading = meta.story({
	args: { title: LEGAL_PAGE_TITLES.privacy, state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("region", { name: "Loading Privacy notice" })).toHaveAttribute(
			"aria-busy",
			"true",
		);
	},
});

export const ErrorState = meta.story({
	name: "Error",
	args: { title: LEGAL_PAGE_TITLES.privacy, state: { status: "error" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Back to Home" })).toBeVisible();
		await expect(canvas.getByRole("alert")).toHaveTextContent("We could not load this page");
	},
});

export const NarrowDark = meta.story({
	args: DisclaimerPrivacy.input.args,
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	play: expectNoPageOverflow,
});

export const PlainTextCode = meta.story({
	args: {
		title: LEGAL_PAGE_TITLES.privacy,
		state: {
			status: "ready",
			content: {
				markdown: "The export includes this identifier.\n\n```text\naccount_id: 42\n```",
				source: "override",
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("The export includes this identifier.")).toBeVisible();
	},
});
