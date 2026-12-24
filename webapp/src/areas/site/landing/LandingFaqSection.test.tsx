import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it } from "vitest";

import { LandingFaqSection } from "./LandingFaqSection";

describe("LandingFaqSection", () => {
	it("explains private feedback before a copy on the work", async () => {
		const user = userEvent.setup();
		render(<LandingFaqSection />);
		await user.click(screen.getByRole("button", { name: "Where will I find your feedback?" }));
		const answer = await screen.findByText(/on your Practice profile/u);
		expect(answer.textContent).toContain(
			"If your workspace allows it, I can also comment on your pull or merge requests.",
		);
	});

	it("says what workspace admins see and that feedback carries no grade", async () => {
		const user = userEvent.setup();
		render(<LandingFaqSection />);
		await user.click(screen.getByRole("button", { name: "Who sees my feedback?" }));
		const answer = await screen.findByText(/without scores, grades or ranks/u);
		expect(answer.textContent).toContain("Workspace admins see practice results without names.");
		expect(answer.textContent).toContain(
			"Each result links to the work, and that link can identify you.",
		);
		expect(answer.textContent).not.toContain("names are hidden");
		expect(answer.textContent).toContain("Our conversation stays out of workspace admin pages");
		expect(answer.textContent).toContain(
			"A comment on the work is visible to everyone who can see that work",
		);
		expect(answer.textContent).not.toContain("see who these records are about");
	});

	it("says what instance admins can see and export", async () => {
		const user = userEvent.setup();
		render(<LandingFaqSection />);
		await user.click(screen.getByRole("button", { name: "Who sees my feedback?" }));
		const answer = await screen.findByText(/without scores, grades or ranks/u);
		expect(answer.textContent).toContain(
			"Instance admins cannot open your pages, your Practice profile or our conversation.",
		);
		expect(answer.textContent).toContain(
			"They see a question from our conversation only when you share it with support.",
		);
		expect(answer.textContent).toContain(
			"They can export the security log of sign-ins and, if you allowed research use, a research dataset under a code instead of your name.",
		);
		expect(answer.textContent).not.toContain("cannot download your data");
		expect(answer.textContent).not.toContain("audited export");
	});

	it("says how to share a question with support, and how it ends", async () => {
		const user = userEvent.setup();
		render(<LandingFaqSection />);
		await user.click(screen.getByRole("button", { name: "What can I share with support?" }));
		const answer = await screen.findByText(/with an instance admin for seven days/u);
		expect(answer.textContent).toContain("You can stop sharing sooner.");
	});

	it("names the AI choice and the Slack opt-out", async () => {
		const user = userEvent.setup();
		render(<LandingFaqSection />);
		await user.click(screen.getByRole("button", { name: "What project information can you use?" }));
		await screen.findByText(/You can turn off my use of your Slack channel messages\./u);
		await user.click(screen.getByRole("button", { name: "Can I turn AI off?" }));
		await screen.findByText(/Choose No AI to stop new answers, reviews of your work/u);
	});

	it("says what a self-hoster pays", async () => {
		const user = userEvent.setup();
		render(<LandingFaqSection />);
		await user.click(screen.getByRole("button", { name: "What does it cost?" }));
		await screen.findByText(/you pay for hosting and the AI you use/u);
	});
});
