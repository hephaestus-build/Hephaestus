import { Link } from "@tanstack/react-router";
import { act, fireEvent, render, screen, within } from "@testing-library/react";
import { useState } from "react";
import { describe, expect, it, vi } from "vitest";

import { hoursBefore } from "@/stories/story-clock";
import { renderWithRouter } from "@/test/router-harness";

import { EntryTextEditor } from "./EntryTextEditor";
import type { DraftContent } from "./learning-api";
import { entryByKey, practiceText } from "./learning-fixtures";
import {
	LearningEntryManagePage,
	type LearningEntryManagePageProps,
} from "./LearningEntryManagePage";

type Props = LearningEntryManagePageProps;

/** An ACTIVE practice with a draft at revision 3. */
const withDraft = entryByKey("keep-each-commit-to-one-logical-change");
const ready = (content: DraftContent, entry = withDraft) =>
	({ status: "ready", entry, content }) as const;

function pageProps(overrides: Partial<Props> = {}): Props {
	return {
		back: <Link to="/">Back to Learning</Link>,
		state: ready(practiceText),
		versions: { status: "ready", versions: [] },
		checkedBy: { status: "ready", criteria: [] },
		workflowLink: () => <Link to="/" />,
		competencies: [],
		pending: null,
		pendingVersion: null,
		conflict: null,
		refusal: null,
		releaseLink: <Link to="/" />,
		onSaveDraft: vi.fn(async () => true),
		onPublish: vi.fn(async () => true),
		onDiscardDraft: vi.fn(async () => true),
		onSaveOver: vi.fn(async () => true),
		onLoadLatest: vi.fn(async () => true),
		onSetCompetencies: vi.fn(async () => true),
		onSetState: vi.fn(),
		onDelete: vi.fn(),
		onUseVersion: vi.fn(),
		...overrides,
	};
}

/** The route of the test: it holds the props, and `change` gives the page new ones. */
const route = { change: (_props: Partial<Props>): void => undefined };

function Route({ initial }: { initial: Props }) {
	const [props, setProps] = useState(initial);
	route.change = (next) => setProps((current) => ({ ...current, ...next }));
	return <LearningEntryManagePage {...props} />;
}

async function renderPage(overrides: Partial<Props> = {}) {
	const props = pageProps(overrides);
	await renderWithRouter(<Route initial={props} />, "/learning/entry");
	return props;
}

const summaryField = () => screen.getByRole<HTMLTextAreaElement>("textbox", { name: "Summary" });
const pageField = () => screen.getByRole<HTMLTextAreaElement>("textbox", { name: "Page" });
const button = (name: string) => screen.getByRole<HTMLButtonElement>("button", { name });
// The page answers a write after its promise settles, so each action waits for that.
const write = async (field: HTMLElement, value: string) =>
	act(async () => {
		fireEvent.change(field, { target: { value } });
	});
const press = async (control: HTMLElement) =>
	act(async () => {
		fireEvent.click(control);
	});
const leave = async () => press(screen.getByRole("link", { name: "Back to Learning" }));
const leaveQuestion = async () =>
	screen.findByRole("alertdialog", { name: "Discard unsaved changes?" });

describe("LearningEntryManagePage keeps the text of the admin", () => {
	it("asks before leaving while another write of the entry runs", async () => {
		await renderPage();
		await write(summaryField(), "My summary.");
		await act(async () => route.change({ pending: "STATE" }));

		await leave();

		await expect(leaveQuestion()).resolves.toBeInstanceOf(HTMLElement);
	});

	it("asks before leaving after a save that failed", async () => {
		const props = await renderPage({ onSaveDraft: vi.fn(async () => false) });
		await write(summaryField(), "My summary.");
		await press(button("Save draft"));
		expect(props.onSaveDraft).toHaveBeenCalledOnce();

		await leave();

		await expect(leaveQuestion()).resolves.toBeInstanceOf(HTMLElement);
		expect(summaryField().value).toBe("My summary.");
	});

	it("keeps the text when the read after a conflict fails", async () => {
		const props = await renderPage({
			conflict: { reason: "CHANGED", updatedBy: null, updatedAt: null },
			onLoadLatest: vi.fn(async () => false),
		});
		await write(summaryField(), "My summary.");

		await press(button("Load theirs"));

		expect(props.onLoadLatest).toHaveBeenCalledOnce();
		expect(summaryField().value).toBe("My summary.");
	});

	it("keeps the changes when the server refuses to discard the draft", async () => {
		const props = await renderPage({ onDiscardDraft: vi.fn(async () => false) });
		await write(summaryField(), "My summary.");

		await press(button("Discard draft"));
		const question = within(await screen.findByRole("alertdialog"));
		await press(question.getByRole("button", { name: "Discard draft" }));

		expect(props.onDiscardDraft).toHaveBeenCalledWith(3);
		expect(summaryField().value).toBe("My summary.");
	});

	it("shows the text as the server stored it, and it is no change", async () => {
		const withoutPictures = { ...practiceText, pictures: [] };
		// The server turns a blank page into none.
		const stored = { ...withoutPictures, page: null };
		await renderPage({
			state: ready(withoutPictures),
			onSaveDraft: vi.fn(async () => {
				route.change({ state: ready(stored) });
				return true;
			}),
		});
		await write(pageField(), "  \n");

		await press(button("Save draft"));

		expect(button("Save draft").disabled).toBe(true);
		expect(pageField().value).toBe("");
		expect(screen.queryByText("You have changes that are not saved.")).toBeNull();
	});

	it("sends the revision that the admin read, also after a refresh brought a newer draft", async () => {
		const props = await renderPage();
		await write(summaryField(), "My summary.");
		const newer = {
			...withDraft,
			draft: { revision: 4, updatedAt: hoursBefore(1), updatedBy: null },
		};
		await act(async () =>
			route.change({ state: ready({ ...practiceText, summary: "Theirs." }, newer) }),
		);
		expect(summaryField().value).toBe("My summary.");

		await press(button("Save draft"));

		expect(props.onSaveDraft).toHaveBeenCalledWith({
			content: { ...practiceText, summary: "My summary." },
			expectedRevision: 3,
		});
	});
});

async function publish(page: string) {
	const props = await renderPage({ state: ready({ ...practiceText, page }) });
	await press(button("Publish"));
	return props.onPublish;
}

describe("LearningEntryManagePage checks a publication", () => {
	it("takes a picture line in a code example for text", async () => {
		const onPublish = await publish(
			"![Three steps in order](split-order.svg)\n\n```md\n![Describe the picture](split-order.svg)\n```",
		);

		expect(onPublish).toHaveBeenCalledOnce();
	});

	it.each([
		["no description", "![](split-order.svg)"],
		[
			"the description of a new line, by reference",
			"![Describe the picture][steps]\n\n[steps]: split-order.svg",
		],
	])("refuses a picture with %s", async (_case, page) => {
		const onPublish = await publish(page);

		screen.getByRole("heading", { name: "There is a problem" });
		expect(onPublish).not.toHaveBeenCalled();
	});
});

describe("EntryTextEditor", () => {
	it("gives two editors on one page their own ids", async () => {
		const editor = (
			<EntryTextEditor
				value={practiceText}
				onChange={vi.fn()}
				view="write"
				onViewChange={vi.fn()}
			/>
		);
		await act(async () => {
			render(
				<>
					{editor}
					{editor}
				</>,
			);
		});

		const ids = [...document.querySelectorAll("[id]")].map(({ id }) => id);
		expect(new Set(ids).size).toBe(ids.length);
		expect(screen.getAllByRole("textbox", { name: "Name" })).toHaveLength(2);
	});
});
