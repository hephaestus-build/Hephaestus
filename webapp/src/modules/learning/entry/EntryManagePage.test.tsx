import { Link } from "@tanstack/react-router";
import { act, fireEvent, render, screen, within } from "@testing-library/react";
import { useState } from "react";
import { describe, expect, it, vi } from "vitest";
import type { LearningContent } from "@/api/types.gen";

import { hoursBefore } from "@/stories/story-clock";
import { deferred } from "@/test/async";
import { renderWithRouter } from "@/test/router-harness";

import { EntryManagePage, type EntryManagePageProps } from "./EntryManagePage";
import { EntryTextEditor } from "./EntryTextEditor";
import { entryByKey, entryVersions, managedEntries, practiceText } from "./manage-examples";

type Props = EntryManagePageProps;

/** An ACTIVE practice with a draft at revision 3. */
const withDraft = entryByKey("keep-each-commit-to-one-logical-change");
const ready = (content: LearningContent, entry = withDraft) =>
	({ status: "ready", entry, content }) as const;
/** An ACTIVE practice with version 3 in use and no draft. */
const published = entryByKey("keep-the-change-reviewable");
/** The practice with the draft after another admin saved that draft. */
const savedAgain = {
	...withDraft,
	draft: { revision: 4, updatedAt: hoursBefore(1), updatedBy: null },
};
const savedFirst = { reason: "CHANGED", updatedBy: null, updatedAt: null } as const;

function pageProps(overrides: Partial<Props> = {}): Props {
	return {
		back: <Link to="/">Back to Learning</Link>,
		state: ready(practiceText),
		versions: { status: "ready", versions: [] },
		readingVersion: null,
		entries: [],
		kindText: { page: () => "NEEDED" },
		entryLink: () => <a href="/entry" />,
		pending: null,
		pendingVersion: null,
		conflict: null,
		refusal: null,
		releaseLink: <Link to="/" />,
		onSaveDraft: vi.fn(async () => true),
		onPublish: vi.fn(async () => "PUBLISHED" as const),
		onDiscardDraft: vi.fn(async () => true),
		onSaveOver: vi.fn(async () => true),
		onLoadLatest: vi.fn(async () => true),
		onSetLinks: vi.fn(async () => true),
		onSetState: vi.fn(),
		onDelete: vi.fn(),
		onUseVersion: vi.fn(),
		onReadVersion: vi.fn(),
		onCloseVersion: vi.fn(),
		...overrides,
	};
}

/** The route of the test: it holds the props, and `change` gives the page new ones. */
const route = { change: (_props: Partial<Props>): void => undefined };

function Route({ initial }: { initial: Props }) {
	const [props, setProps] = useState(initial);
	route.change = (next) => setProps((current) => ({ ...current, ...next }));
	return <EntryManagePage {...props} />;
}

async function renderPage(overrides: Partial<Props> = {}) {
	const props = pageProps(overrides);
	await renderWithRouter(<Route initial={props} />, "/learning/entry");
	return props;
}

const summaryField = () => screen.getByRole<HTMLTextAreaElement>("textbox", { name: "Summary" });
const pageField = () => screen.getByRole<HTMLTextAreaElement>("textbox", { name: "Page" });
const button = (name: string) => screen.getByRole<HTMLButtonElement>("button", { name });
const checkbox = (name: string) => screen.getByRole("checkbox", { name });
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

describe("EntryManagePage keeps the text of the admin", () => {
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
			conflict: savedFirst,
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

		expect(button("Save draft").getAttribute("aria-disabled")).toBe("true");
		expect(pageField().value).toBe("");
		expect(screen.queryByText("You have changes that are not saved.")).toBeNull();
	});

	it("sends the revision that the admin read, also after a refresh brought a newer draft", async () => {
		const props = await renderPage();
		await write(summaryField(), "My summary.");
		await act(async () =>
			route.change({ state: ready({ ...practiceText, summary: "Theirs." }, savedAgain) }),
		);
		expect(summaryField().value).toBe("My summary.");

		await press(button("Save draft"));

		expect(props.onSaveDraft).toHaveBeenCalledWith({
			content: { ...practiceText, summary: "My summary." },
			expectedRevision: 3,
			currentVersion: null,
		});
	});

	it("starts a draft from the version that the admin read, also after a refresh brought another one", async () => {
		const props = await renderPage({ state: ready(practiceText, published) });
		await write(summaryField(), "My summary.");
		await act(async () =>
			route.change({
				state: ready({ ...practiceText, summary: "Theirs." }, { ...published, currentVersion: 4 }),
			}),
		);

		await press(button("Save draft"));

		expect(props.onSaveDraft).toHaveBeenCalledWith({
			content: { ...practiceText, summary: "My summary." },
			expectedRevision: null,
			currentVersion: 3,
		});
	});

	it("uses a version for the entry that the page shows", async () => {
		const props = await renderPage({ versions: { status: "ready", versions: entryVersions } });

		// jsdom joins the number to the words of the button without the space that a browser keeps.
		await press(screen.getByRole("button", { name: /^Use this version ?2$/u }));

		expect(props.onUseVersion).toHaveBeenCalledExactlyOnceWith(entryVersions[1], withDraft);
	});

	it("discards the draft that the admin asked about, also after a refresh brought a newer one", async () => {
		const props = await renderPage();
		await press(button("Discard draft"));
		const question = within(await screen.findByRole("alertdialog"));
		await act(async () => route.change({ state: ready(practiceText, savedAgain) }));

		await press(question.getByRole("button", { name: "Discard draft" }));

		expect(props.onDiscardDraft).toHaveBeenCalledWith(3);
	});

	it("writes on from the draft that a refused publication saved", async () => {
		const mine = { ...practiceText, summary: "My summary." };
		const props = await renderPage({
			onPublish: vi.fn(async () => {
				route.change({
					state: ready(mine, savedAgain),
					refusal: { write: "PUBLISH", reason: "The page has HTML in line 12." },
				});
				return "SAVED" as const;
			}),
		});
		await write(summaryField(), mine.summary);
		await press(button("Publish"));
		expect(screen.queryByText("You have changes that are not saved.")).toBeNull();
		expect(summaryField().value).toBe(mine.summary);

		await write(summaryField(), "My second summary.");
		await press(button("Save draft"));

		expect(props.onSaveDraft).toHaveBeenCalledWith({
			content: { ...practiceText, summary: "My second summary." },
			expectedRevision: 4,
			currentVersion: null,
		});
	});

	it("keeps the text and asks before leaving when a later read fails", async () => {
		await renderPage();
		await write(summaryField(), "My summary.");

		await act(async () =>
			route.change({
				state: {
					...ready(practiceText),
					refreshFailure: { error: { status: 500 }, pending: false, onRetry: vi.fn() },
				},
			}),
		);

		screen.getByText("We could not refresh this text");
		expect(summaryField().value).toBe("My summary.");
		await leave();
		await expect(leaveQuestion()).resolves.toBeInstanceOf(HTMLElement);
	});

	it("takes no second answer to a conflict while it reads theirs", async () => {
		const read = deferred<boolean>();
		const props = await renderPage({
			conflict: savedFirst,
			onLoadLatest: vi.fn(async () => read.promise),
		});
		await write(summaryField(), "My summary.");
		await press(button("Load theirs"));

		await press(button("Load theirs"));
		await press(button("Save mine"));

		expect(props.onLoadLatest).toHaveBeenCalledOnce();
		expect(props.onSaveOver).not.toHaveBeenCalled();
		expect(summaryField().matches(":disabled")).toBe(true);

		await act(async () => read.resolve(false));
		expect(summaryField().value).toBe("My summary.");
		await press(button("Save mine"));

		expect(props.onSaveOver).toHaveBeenCalledExactlyOnceWith({
			...practiceText,
			summary: "My summary.",
		});
	});
});

describe("EntryManagePage changes the links", () => {
	it("keeps a link that another admin made while the dialog was open", async () => {
		const first = entryByKey("limiting-work-to-one-thing");
		const second = entryByKey("writing-maintainable-code");
		const third = entryByKey("testing-your-changes");
		const entry = { ...withDraft, helpsWith: [first] };
		const props = await renderPage({ entries: managedEntries, state: ready(practiceText, entry) });
		await press(screen.getByRole("button", { name: /^Change ?what it helps with$/u }));
		await press(checkbox(third.name));
		await act(async () =>
			route.change({ state: ready(practiceText, { ...entry, helpsWith: [first, second] }) }),
		);

		expect(checkbox(second.name).getAttribute("aria-checked")).toBe("true");
		await press(button("Save"));
		expect(props.onSetLinks).toHaveBeenCalledExactlyOnceWith(
			expect.objectContaining({ key: entry.key }),
			"helpsWith",
			{ from: [first.key, second.key], to: [first.key, second.key, third.key] },
		);
	});
});

async function publish(page: string) {
	const pictures = practiceText.pictures.filter(({ fileName }) => fileName === "split-order.svg");
	const props = await renderPage({ state: ready({ ...practiceText, page, pictures }) });
	await press(button("Publish"));
	return props.onPublish;
}

describe("EntryManagePage checks a publication", () => {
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
		[
			"the description of a new line in its second place",
			"![Three steps in order](split-order.svg)\n\n![Describe the picture](split-order.svg)",
		],
		[
			"no description in its second place",
			"![Three steps in order](split-order.svg)\n\n![](split-order.svg)",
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
