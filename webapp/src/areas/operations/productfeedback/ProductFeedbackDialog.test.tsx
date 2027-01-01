import { cleanup, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";

import { ProductFeedbackDialog, type ProductFeedbackSharingChoice } from "./ProductFeedbackDialog";

afterEach(cleanup);

const pagePath = "/w/$workspaceSlug/practices";

function renderDialog(overrides: Partial<React.ComponentProps<typeof ProductFeedbackDialog>> = {}) {
	const props = {
		view: "open" as const,
		onViewChange: vi.fn(),
		reportsLink: <a href="/product-feedback">Feedback you sent</a>,
		whoCanHelp: "Ask the maintainers of this workspace.",
		pagePath,
		sharing: { status: "off" } as const,
		pending: false,
		onSubmit: vi.fn(async () => true),
		...overrides,
	};
	const view = render(<ProductFeedbackDialog {...props} />);
	return { ...view, props };
}

const message = () => screen.getByRole("textbox", { name: "Your feedback" });
const send = () => screen.getByRole("button", { name: "Send" });
const publicBox = () => screen.getByRole("checkbox", { name: "Post as a public GitHub issue" });

/** Every state of the sharing choice, with what else the form says of the report's way. */
const DESTINATIONS = {
	off: [
		{ status: "off" },
		/They can later send it to GitHub as a private issue, without your name\./u,
	],
	private: [{ status: "private" }, /drafts a private GitHub issue/u],
	public: [
		{ status: "public", remembered: false },
		/It stays private unless you select the public option below\./u,
	],
	loading: [{ status: "loading" }, /It stays private\./u],
	error: [{ status: "error" }, /It stays private\./u],
} satisfies Record<ProductFeedbackSharingChoice["status"], [ProductFeedbackSharingChoice, RegExp]>;

describe("product feedback dialog", () => {
	it.each(Object.entries(DESTINATIONS))(
		"says before Send who reads the report, and one press away where else it goes: %s",
		async (_status, [sharing, destination]) => {
			renderDialog({ sharing });
			const admins = /The admins of this server read it, with your name and email address\./u;
			screen.getByRole("dialog", { name: "Send feedback", description: admins });
			await userEvent.click(screen.getByRole("button", { name: "What happens to it" }));
			expect(screen.getByText(destination)).not.toBeNull();
		},
	);

	it("minimizes a draft on Escape and on Minimize, and closes on Close", async () => {
		const user = userEvent.setup();
		const { props } = renderDialog();
		await user.type(message(), "An idea");
		await user.keyboard("{Escape}");
		expect(props.onViewChange).toHaveBeenLastCalledWith("minimized");
		await user.click(screen.getByRole("button", { name: "Minimize" }));
		expect(props.onViewChange).toHaveBeenLastCalledWith("minimized");
		await user.click(screen.getByRole("button", { name: "Close" }));
		expect(props.onViewChange).toHaveBeenLastCalledWith("closed");
	});

	it("leaves the page behind it reachable and does not close on a press there", async () => {
		const user = userEvent.setup();
		const onPageAction = vi.fn();
		const onViewChange = vi.fn();
		render(
			<>
				<button type="button" onClick={onPageAction}>
					Page action
				</button>
				<ProductFeedbackDialog
					view="open"
					onViewChange={onViewChange}
					sharing={{ status: "off" }}
					pending={false}
					onSubmit={vi.fn(async () => true)}
					reportsLink={null}
					whoCanHelp={null}
				/>
			</>,
		);
		// UI SDK moves focus into the panel a frame after it opens; a press before that would race it.
		await waitFor(() => expect(document.activeElement).toBe(message()));
		await user.click(screen.getByRole("button", { name: "Page action" }));
		expect(onPageAction).toHaveBeenCalledOnce();
		await user.keyboard("{Escape}");
		expect(onViewChange).not.toHaveBeenCalled();
	});

	it("closes an empty form instead of keeping nothing in the corner", async () => {
		const user = userEvent.setup();
		const { props } = renderDialog();
		await user.click(screen.getByRole("button", { name: "Minimize" }));
		expect(props.onViewChange).toHaveBeenLastCalledWith("closed");
	});

	it("keeps the draft while minimized and names it in the corner", async () => {
		const user = userEvent.setup();
		const { props, rerender } = renderDialog();
		await user.type(message(), "An idea");
		rerender(<ProductFeedbackDialog {...props} view="minimized" />);
		// UI SDK removes a closed popup's content after focus is back on its trigger: a microtask later.
		await waitFor(() =>
			expect(screen.queryByRole("textbox", { name: "Your feedback" })).toBeNull(),
		);
		await user.click(screen.getByRole("button", { name: "Feedback draft" }));
		expect(props.onViewChange).toHaveBeenLastCalledWith("open");
		rerender(<ProductFeedbackDialog {...props} view="open" />);
		expect(message()).toHaveProperty("value", "An idea");
	});

	it("keeps a refused draft across close and reopen", async () => {
		const user = userEvent.setup();
		const { props, rerender } = renderDialog({ onSubmit: vi.fn(async () => false) });
		await user.type(message(), "  An idea  ");
		await user.click(send());
		expect(props.onViewChange).not.toHaveBeenCalled();

		rerender(<ProductFeedbackDialog {...props} view="closed" />);
		rerender(<ProductFeedbackDialog {...props} view="open" />);
		expect(message()).toHaveProperty("value", "  An idea  ");
	});

	it("clears the message only after the send was accepted", async () => {
		const user = userEvent.setup();
		const { props, rerender } = renderDialog();
		await user.type(message(), "An idea");
		await user.click(send());
		await waitFor(() => expect(props.onSubmit).toHaveBeenCalledOnce());
		await waitFor(() => expect(message()).toHaveProperty("value", ""));
		rerender(<ProductFeedbackDialog {...props} view="closed" />);
		rerender(<ProductFeedbackDialog {...props} view="open" />);
		expect(message()).toHaveProperty("value", "");
	});

	it.each(["minimized", "closed"] as const)(
		"starts at the form again after a question left the panel %s",
		async (view) => {
			const user = userEvent.setup();
			const { props, rerender } = renderDialog();
			await user.click(screen.getByRole("radio", { name: "Question" }));
			expect(screen.queryByRole("textbox")).toBeNull();
			rerender(<ProductFeedbackDialog {...props} view={view} />);
			rerender(<ProductFeedbackDialog {...props} view="open" />);
			expect(message()).not.toBeNull();
		},
	);

	it("still refuses a blank report after a look at Question", async () => {
		const user = userEvent.setup();
		const { props } = renderDialog();
		await user.type(message(), "   ");
		await user.click(screen.getByRole("radio", { name: "Question" }));
		await user.click(screen.getByRole("radio", { name: "Bug" }));
		await user.click(send());
		await screen.findByText("Write your feedback before sending.");
		expect(props.onSubmit).not.toHaveBeenCalled();
	});

	it("explains an empty submission, focuses the message, and clears the error while writing", async () => {
		const user = userEvent.setup();
		renderDialog();
		const field = message();
		const error = /Write your feedback before sending\./u;
		await user.click(send());
		expect(field.getAttribute("aria-invalid")).toBe("true");
		expect(screen.getByRole("textbox", { name: "Your feedback", description: error })).toBe(field);
		expect(document.activeElement).toBe(field);
		await user.type(field, "Let me pin a practice.");
		expect(field.getAttribute("aria-invalid")).toBeNull();
		expect(screen.queryByRole("textbox", { name: "Your feedback", description: error })).toBeNull();
	});

	it("sends the page and a private report on a first report, with nothing else to do", async () => {
		const user = userEvent.setup();
		const { props } = renderDialog({ sharing: { status: "public", remembered: false } });
		await user.type(message(), "An idea");
		await user.click(send());
		expect(props.onSubmit).toHaveBeenCalledWith({
			kind: "FEEDBACK",
			message: "An idea",
			pagePath,
			share: false,
		});
	});

	it("makes a report public only when the box is ticked", async () => {
		const user = userEvent.setup();
		const { props } = renderDialog({ sharing: { status: "public", remembered: false } });
		await user.type(message(), "An idea");
		await user.click(publicBox());
		await user.click(send());
		expect(props.onSubmit).toHaveBeenCalledWith(expect.objectContaining({ share: true }));
	});

	it("starts from an earlier tick, and unticking applies to this report", async () => {
		const user = userEvent.setup();
		const { props } = renderDialog({ sharing: { status: "public", remembered: true } });
		expect(publicBox().getAttribute("aria-checked")).toBe("true");
		await user.type(message(), "An idea");
		await user.click(publicBox());
		await user.click(send());
		expect(props.onSubmit).toHaveBeenCalledWith(expect.objectContaining({ share: false }));
	});

	it.each([
		["loading", { status: "loading" }],
		["failed", { status: "error" }],
	] as const)(
		"keeps Send open and the report private while sharing is %s",
		async (_name, sharing) => {
			const user = userEvent.setup();
			const { props } = renderDialog({ sharing });
			await user.type(message(), "An idea");
			await user.click(send());
			expect(props.onSubmit).toHaveBeenCalledWith(expect.objectContaining({ share: false }));
		},
	);

	it("keeps the original page with a draft after the page changes", async () => {
		const user = userEvent.setup();
		const { props, rerender } = renderDialog();
		await user.type(message(), "This page jumps.");
		rerender(<ProductFeedbackDialog {...props} pagePath="/product-feedback" />);
		await user.click(send());
		expect(props.onSubmit).toHaveBeenCalledWith(expect.objectContaining({ pagePath }));
	});

	it("uses the current page for a new draft after the previous text was cleared", async () => {
		const user = userEvent.setup();
		const { props, rerender } = renderDialog();
		await user.type(message(), "An abandoned draft");
		await user.clear(message());
		rerender(<ProductFeedbackDialog {...props} pagePath="/product-feedback" />);
		await user.type(message(), "A new report");
		await user.click(send());
		expect(props.onSubmit).toHaveBeenCalledWith(
			expect.objectContaining({ pagePath: "/product-feedback" }),
		);
	});
});
