import { act, render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import {
	Accordion,
	AccordionHeader,
	AccordionItem,
	AccordionPanel,
	AccordionTrigger,
} from "@ui-sdk/react/accordion";
import { Collapsible, CollapsiblePanel, CollapsibleTrigger } from "@ui-sdk/react/collapsible";
import { Input } from "@ui-sdk/react/input";
import { Switch } from "@ui-sdk/react/switch";
import { afterEach, describe, expect, it } from "vitest";

import { pageBridge } from "./bridge";
import {
	applyPageProposal,
	type PagePlace,
	type PageProposal,
	pageSaved,
	revertPageTools,
} from "./page-proposal";

const HERE: PagePlace = { path: "/settings", workspaceSlug: "acme" };

afterEach(async () => {
	// The bridge and its history are one per page, so each test starts from a saved page.
	await pageSaved();
});

function Form() {
	return (
		<>
			<Input aria-label="Display name" defaultValue="Ada" />
			<Input aria-label="Pronouns" defaultValue="" />
			<Switch aria-label="Weekly digest" />
			<Collapsible>
				<CollapsibleTrigger>Advanced</CollapsibleTrigger>
				<CollapsiblePanel>
					<Input aria-label="Time zone" defaultValue="UTC" />
				</CollapsiblePanel>
			</Collapsible>
			<Accordion>
				<AccordionItem value="email">
					<AccordionHeader>
						<AccordionTrigger>Email</AccordionTrigger>
					</AccordionHeader>
					<AccordionPanel>Email settings</AccordionPanel>
				</AccordionItem>
			</Accordion>
		</>
	);
}

function textbox(name: string): HTMLInputElement {
	return screen.getByRole<HTMLInputElement>("textbox", { name });
}

/** The ref that the page tools give the control with this label, as a snapshot names it. */
async function refOf(label: string): Promise<string> {
	const { agent } = await pageBridge();
	const ref = agent.snapshot().find((entry) => entry.label === label)?.ref;
	if (ref === undefined) {
		throw new Error(`No control named ${label} on the page`);
	}
	return ref;
}

async function apply(proposal: PageProposal, here = HERE) {
	return act(async () => applyPageProposal(proposal, here));
}

async function revert() {
	return act(async () => revertPageTools());
}

describe("applyPageProposal", () => {
	it("stages each value on its real control and saves nothing", async () => {
		render(<Form />);
		const result = await apply({
			place: HERE,
			values: [
				{ ref: await refOf("Display name"), key: "value", value: "Ada Lovelace" },
				{ ref: await refOf("Weekly digest"), key: "checked", value: true },
			],
		});

		expect(result).toMatchObject({
			status: "applied",
			staged: [
				{ label: "Display name", key: "value", before: "Ada", value: "Ada Lovelace" },
				{ label: "Weekly digest", key: "checked", before: false, value: true },
			],
			skipped: [],
		});
		expect(textbox("Display name").value).toBe("Ada Lovelace");
		expect(screen.getByRole("switch", { name: "Weekly digest" })).toHaveProperty(
			"ariaChecked",
			"true",
		);
		const { history } = await pageBridge();
		expect(history.entries().map(({ source }) => source)).toStrictEqual(["agent", "agent"]);
	});

	it.each<[string, PagePlace]>([
		["another page", { path: "/w/acme/practice-profile", workspaceSlug: "acme" }],
		["another workspace", { path: "/settings", workspaceSlug: "globex" }],
	])("stages nothing on %s, and says the person moved on", async (_, there) => {
		render(<Form />);
		const result = await apply(
			{ place: there, values: [{ ref: await refOf("Display name"), key: "value", value: "Eve" }] },
			HERE,
		);

		expect(result).toStrictEqual({ status: "moved-on" });
		expect(textbox("Display name").value).toBe("Ada");
	});

	it("skips a label in place of a ref, a ref that is not on the page, and a key outside the list", async () => {
		render(<Form />);
		const name = await refOf("Display name");
		const result = await apply({
			place: HERE,
			values: [
				{ ref: "Display name", key: "value", value: "From a label" },
				{ ref: "c9999", key: "value", value: "Nowhere" },
				{ ref: name, key: "text", value: "Not a key" },
				{ ref: await refOf("Pronouns"), key: "value", value: "she/her" },
			],
		});

		expect(result).toMatchObject({
			status: "applied",
			staged: [{ label: "Pronouns", value: "she/her" }],
			skipped: [{ ref: "Display name" }, { ref: "c9999" }, { ref: name, key: "text" }],
		});
		expect(textbox("Display name").value).toBe("Ada");
	});
});

describe("Revert", () => {
	it("puts back what the page tools changed and keeps the person's own changes", async () => {
		const user = userEvent.setup();
		render(<Form />);
		await apply({
			place: HERE,
			values: [
				{ ref: await refOf("Display name"), key: "value", value: "Ada Lovelace" },
				{ ref: await refOf("Pronouns"), key: "value", value: "she/her" },
			],
		});
		// The person edits one staged field and another one after the proposal.
		await user.clear(textbox("Pronouns"));
		await user.type(textbox("Pronouns"), "they/them");
		await user.click(screen.getByRole("switch", { name: "Weekly digest" }));

		await revert();

		expect(textbox("Display name").value).toBe("Ada");
		expect(textbox("Pronouns").value).toBe("they/them");
		expect(screen.getByRole("switch", { name: "Weekly digest" })).toHaveProperty(
			"ariaChecked",
			"true",
		);
	});

	it("closes a collapsible and an accordion section that a proposal opened", async () => {
		render(<Form />);
		const advanced = screen.getByRole("button", { name: "Advanced" });
		const email = screen.getByRole("button", { name: "Email" });
		const { agent } = await pageBridge();
		const [accordion] = agent
			.snapshot()
			.filter((entry) => entry.component === "accordion")
			.map((entry) => entry.ref);
		expect(accordion).toBeDefined();
		// A collapsible records `open`; an accordion records the list of its open items as `value`.
		await apply({
			place: HERE,
			values: [
				{ ref: await refOf("Advanced"), key: "open", value: true },
				{ ref: String(accordion), key: "value", value: ["email"] },
			],
		});
		expect(advanced.getAttribute("aria-expanded")).toBe("true");
		expect(email.getAttribute("aria-expanded")).toBe("true");

		await revert();

		expect(advanced.getAttribute("aria-expanded")).toBe("false");
		expect(email.getAttribute("aria-expanded")).toBe("false");
	});

	it("keeps a value that the person saved, after a second proposal", async () => {
		render(<Form />);
		const name = await refOf("Display name");
		await apply({ place: HERE, values: [{ ref: name, key: "value", value: "Ada Lovelace" }] });
		// The person presses Save, and the save succeeds.
		await pageSaved();
		await apply({
			place: HERE,
			values: [{ ref: await refOf("Pronouns"), key: "value", value: "she/her" }],
		});

		await revert();

		expect(textbox("Display name").value).toBe("Ada Lovelace");
		expect(textbox("Pronouns").value).toBe("");
	});

	it("still puts the values back after a save that failed", async () => {
		render(<Form />);
		await apply({
			place: HERE,
			values: [{ ref: await refOf("Display name"), key: "value", value: "Ada Lovelace" }],
		});
		// The save failed: the page calls nothing, so the history and Revert stay.

		await revert();

		expect(textbox("Display name").value).toBe("Ada");
	});
});
