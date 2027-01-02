import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { useState } from "react";
import { describe, expect, it } from "vitest";

import {
	competencies,
	competenciesOfEveryone,
	forEveryone,
	packagingQuestions,
} from "./competency-examples";
import { CompetencyEvidenceList } from "./CompetencyEvidence";
import { EntryEvidence } from "./EntryEvidence";
import { storyLink } from "./learning-examples";
import type { Reader } from "./question-status";
import { QuestionList } from "./QuestionList";

const ada: Reader = { workspace: "acme", account: "ada" };
const QUESTION = /Does the pull request keep to one concern/u;

/** It keeps what it first got, as an open Check keeps what it loaded for one reader. */
function Held({ first }: { first: string }) {
	const [held] = useState(first);
	return <p>held: {held}</p>;
}

const list = () => screen.getByRole("list", { name: "Competencies" });

const own = (reader: Reader, first: string) => (
	<QuestionList
		scope="me"
		reader={reader}
		questions={packagingQuestions}
		renderChecks={() => <Held first={first} />}
	/>
);

const ofEveryone = (reader: Reader, first: string) => (
	<QuestionList
		scope="everyone"
		reader={reader}
		questions={forEveryone(packagingQuestions)}
		renderChecks={() => <Held first={first} />}
	/>
);

describe("a part with both views belongs to one scope, workspace and account", () => {
	it.each([
		["the view of everyone", ofEveryone(ada, "next")],
		["another account", own({ ...ada, account: "grace" }, "next")],
		["another workspace", own({ ...ada, workspace: "globex" }, "next")],
	])("closes an open question and drops its Checks for %s", async (_, next) => {
		const user = userEvent.setup();
		const { rerender } = render(own(ada, "ada"));
		await user.click(screen.getByRole("button", { name: QUESTION }));
		screen.getByText("held: ada");

		rerender(next);

		expect(screen.queryByText(/^held:/u)).toBeNull();
		await user.click(screen.getByRole("button", { name: QUESTION }));
		screen.getByText("held: next");
	});

	it("keeps an open question for the same reader when the data comes again", async () => {
		const user = userEvent.setup();
		const { rerender } = render(own(ada, "ada"));
		await user.click(screen.getByRole("button", { name: QUESTION }));

		rerender(own({ ...ada }, "again"));

		screen.getByText("held: ada");
	});

	it("gives the Findings of the level a new mount for the view of everyone", () => {
		const { rerender } = render(
			<EntryEvidence
				scope="me"
				reader={ada}
				questions={[]}
				renderChecks={() => null}
				findings={{ count: 1, list: <Held first="ada" /> }}
			/>,
		);
		screen.getByText("held: ada");

		rerender(
			<EntryEvidence
				scope="everyone"
				reader={ada}
				questions={[]}
				renderChecks={() => null}
				findings={{ count: 1, list: <Held first="everyone" /> }}
			/>,
		);

		screen.getByText("held: everyone");
	});

	it("mounts the list of competencies again for the view of everyone, and not for the same reader", () => {
		const shared = { entryLink: storyLink, state: { status: "ready" as const } };
		const { rerender } = render(
			<CompetencyEvidenceList scope="me" reader={ada} competencies={competencies} {...shared} />,
		);
		const first = list();

		rerender(
			<CompetencyEvidenceList
				scope="me"
				reader={{ ...ada }}
				competencies={competencies}
				{...shared}
			/>,
		);
		expect(list()).toBe(first);

		rerender(
			<CompetencyEvidenceList
				scope="everyone"
				reader={ada}
				competencies={competenciesOfEveryone}
				{...shared}
			/>,
		);
		expect(list()).not.toBe(first);
	});
});
