import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it } from "vitest";

import { LandingFaqSection } from "./LandingFaqSection";

describe("LandingFaqSection", () => {
	it("explains private feedback before a copy on the work", async () => {
		const user = userEvent.setup();
		render(<LandingFaqSection />);
		await user.click(screen.getByRole("button", { name: "Where does feedback appear?" }));
		const answer = await screen.findByText(/on your Practices page/u);
		expect(answer.textContent).toContain(
			"A copy on the work appears only while a workspace admin keeps Post on the work on",
		);
	});

	it("says what workspace admins see and that feedback carries no grade", async () => {
		const user = userEvent.setup();
		render(<LandingFaqSection />);
		await user.click(screen.getByRole("button", { name: "Who sees my feedback?" }));
		const answer = await screen.findByText(/without scores, grades or ranks/u);
		expect(answer.textContent).toContain(
			"Workspace admins see practice results, and the feedback about you with your name and your answers to it.",
		);
		expect(answer.textContent).toContain("Feedback on the work is visible to everyone");
		expect(answer.textContent).not.toContain("see who these records are about");
	});

	it("says what instance admins can see and export", async () => {
		const user = userEvent.setup();
		render(<LandingFaqSection />);
		await user.click(screen.getByRole("button", { name: "Who sees my feedback?" }));
		const answer = await screen.findByText(/without scores, grades or ranks/u);
		expect(answer.textContent).toContain(
			"Instance admins can export the security log of sign-ins and, if you allowed research use, a research dataset under a code instead of your name.",
		);
		expect(answer.textContent).not.toContain("cannot download your data");
		expect(answer.textContent).not.toContain("audited export");
	});

	it("names the member AI choice and Slack opt-out", async () => {
		const user = userEvent.setup();
		render(<LandingFaqSection />);
		await user.click(screen.getByRole("button", { name: "What project data can Hephaestus use?" }));
		const answer = await screen.findByText(
			/Each member chooses which AI may answer their questions to Hephaestus/u,
		);
		expect(answer.textContent).toContain(
			"Hephaestus does not review the work of a member who chose No AI.",
		);
		expect(answer.textContent).toContain("You can turn off use of your Slack channel messages.");
		expect(answer.textContent).toContain(
			"GitHub repositories, GitLab projects, Slack channels and Outline collections",
		);
		expect(answer.textContent).toContain(
			"For a FigJam review, the plugin sends a copy of what you select on the board.",
		);
		expect(answer.textContent).not.toContain("set per deployment");
	});

	it("separates shared-model caps from workspace-provider caps", async () => {
		const user = userEvent.setup();
		render(<LandingFaqSection />);
		await user.click(screen.getByRole("button", { name: "What does it cost?" }));
		const answer = await screen.findByText(/The organization admin can set a monthly budget/u);
		expect(answer.textContent).toContain("for shared models");
		expect(answer.textContent).toContain(
			"The workspace admin can set a cap for the workspace’s own provider",
		);
	});
});
