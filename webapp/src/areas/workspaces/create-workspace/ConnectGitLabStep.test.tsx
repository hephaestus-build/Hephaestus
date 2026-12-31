import { cleanup, render, screen } from "@testing-library/react";
import { userEvent } from "@testing-library/user-event";
import { afterEach, expect, it, vi } from "vitest";

import { pageBridge } from "@/lib/page-tools/bridge";

import { withWizardReducer } from "@/stories/workspace-wizard";
import { ConnectGitLabStep } from "./ConnectGitLabStep";

afterEach(cleanup);

it("never lets an agent read the access token or show it, also while the person shows it", async () => {
	const user = userEvent.setup();
	const Step = withWizardReducer({ step: 1, accessToken: "glpat-abc123" }).bind(undefined, () => (
		<ConnectGitLabStep onValidate={vi.fn()} />
	));
	render(<Step />);
	// The mark keeps the token secret if UI SDK ever stops treating this part as one (ADR 0170 decision 4).
	expect(screen.getByLabelText("Access token").closest("[data-agent-secret]")).not.toBeNull();
	const { agent } = await pageBridge();
	const token = () => agent.snapshot().find((entry) => entry.label === "Access token");
	expect(token()).toMatchObject({
		component: "password-input",
		value: "[redacted]",
		visible: false,
	});

	const result = await agent.act({
		steps: [{ ref: "Access token", action: "setVisible", args: [true] }],
	});
	expect(result.ok).toBe(false);
	expect(screen.getByLabelText("Access token").getAttribute("type")).toBe("password");

	await user.click(screen.getByRole("button", { name: "Show token" }));
	expect(screen.getByLabelText("Access token").getAttribute("type")).toBe("text");
	expect(token()).toMatchObject({ value: "[redacted]", visible: true });
	expect(JSON.stringify(agent.snapshot())).not.toContain("glpat-abc123");
});
